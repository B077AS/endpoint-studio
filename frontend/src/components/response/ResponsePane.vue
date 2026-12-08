<script setup lang="ts">
// The response: status, time and size on one line, then one view at a time (Body, Headers, Cookies, Timing, Checks, What was sent,
// Redirects, Certificate) picked from a menu, with a summary of the others at the bottom. Failures read as sentences with a hint.
import { mdiContentCopy, mdiDownload } from '@mdi/js';
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { api, type ExecutionResult } from '../../api';
import type { OpenDoc } from '../../stores/editor';
import { toast, toastError } from '../../stores/ui';
import { formatBytes, formatMs, formatTime, plural, REASONS, statusClass } from '../../util';
import CodeEditor from '../code/CodeEditor.vue';
import Icon from '../ui/Icon.vue';
import Picker from '../ui/Picker.vue';
import BodyView from './BodyView.vue';

const props = defineProps<{ doc: OpenDoc; wrap: boolean }>();
const emit = defineEmits<{ cancel: [] }>();

const r = computed<ExecutionResult | null>(() => props.doc.response);
const bodyView = ref<InstanceType<typeof BodyView> | null>(null);

// a live "sending… 1.2 s" while waiting
const elapsed = ref(0);
let timer: ReturnType<typeof setInterval> | null = null;
watch(() => props.doc.sending, (sending) => {
  if (timer) clearInterval(timer);
  timer = null;
  if (sending) timer = setInterval(() => (elapsed.value = performance.now() - props.doc.sendStarted), 100);
}, { immediate: true });
onBeforeUnmount(() => timer && clearInterval(timer));

const passed = computed(() => r.value?.checks.filter((c) => c.passed).length ?? 0);
const failed = computed(() => (r.value?.checks.length ?? 0) - passed.value);
const setCookies = computed(() => r.value?.cookies.filter((c) => c.action !== 'refused') ?? []);

const views = computed(() => {
  const res = r.value;
  if (!res || res.error) return [];
  const list = [
    { value: 'body', label: 'Body' },
    { value: 'headers', label: `Headers ${res.headers.length}` },
    { value: 'cookies', label: `Cookies ${res.cookies.length}` },
    { value: 'timing', label: 'Timing' },
  ];
  if (res.checks.length || res.captures.length) list.push({ value: 'checks', label: res.checks.length ? `Checks ${passed.value}/${res.checks.length}` : 'Saved values' });
  list.push({ value: 'sent', label: 'What was sent' });
  if (res.hops.length > 1) list.push({ value: 'hops', label: `Redirects ${res.hops.length - 1}` });
  if (res.tls) list.push({ value: 'tls', label: 'Certificate' });
  return list;
});

const view = computed({
  get: () => (views.value.some((v) => v.value === props.doc.view.response) ? props.doc.view.response : 'body'),
  set: (v) => (props.doc.view.response = v),
});

const reason = computed(() => (r.value ? r.value.reason || REASONS[r.value.status] || '' : ''));

/** A SOAP Fault in the body, read in plain words: code, subcode, reason and detail (SOAP 1.1 and 1.2). */
const fault = computed(() => {
  const body = r.value?.body;
  if (!body || body.format !== 'xml' || !body.text || !body.text.includes('Fault')) return null;
  const doc = new DOMParser().parseFromString(body.text, 'application/xml');
  if (doc.querySelector('parsererror')) return null;
  const env = doc.documentElement;
  if (env.localName !== 'Envelope') return null;
  const ns = env.namespaceURI ?? '';
  const f = Array.from(doc.getElementsByTagNameNS(ns, 'Fault'))[0];
  if (!f) return null;
  const text = (el: Element | undefined) => el?.textContent?.trim() ?? '';
  const byName = (name: string) => Array.from(f.getElementsByTagName('*')).find((e) => e.localName === name);
  if (ns.includes('2003/05')) {
    const values = Array.from(f.getElementsByTagNameNS(ns, 'Value')).map((v) => text(v));
    return { code: values[0] ?? '', subcode: values[1] ?? '', reason: text(byName('Text')), detail: text(byName('Detail')) };
  }
  return { code: text(byName('faultcode')), subcode: '', reason: text(byName('faultstring')), detail: text(byName('detail')) };
});

const timingParts = computed(() => {
  const t = r.value?.timing;
  if (!t) return [];
  const parts = [
    { label: 'DNS lookup', us: t.dns },
    { label: 'TCP connect', us: t.connect },
    { label: 'TLS handshake', us: t.tls },
    { label: 'Request sent', us: t.send },
    { label: 'Waiting (TTFB)', us: t.waiting },
    { label: 'Download', us: t.download },
  ];
  const total = Math.max(1, parts.reduce((s, p) => s + p.us, 0));
  let offset = 0;
  return parts.map((p) => {
    const item = { ...p, left: (offset / total) * 100, width: Math.max(p.us > 0 ? 0.6 : 0, (p.us / total) * 100) };
    offset += p.us;
    return item;
  });
});

async function copyBody() {
  const text = view.value === 'body' ? bodyView.value?.text() ?? '' : view.value === 'sent' ? sentText.value : headersText.value;
  try {
    await api.writeClipboard(text);
    toast('Copied');
  } catch (e) {
    toastError('Could not copy', e);
  }
}

async function saveBody() {
  if (!r.value) return;
  try {
    const res = await api.saveResponse(r.value.id);
    if (res.saved) toast('Saved', res.path);
  } catch (e) {
    toastError('Could not save', e);
  }
}

const headersText = computed(() => r.value?.headers.map((h) => `${h.name}: ${h.value}`).join('\n') ?? '');
const sentText = computed(() => {
  const s = r.value?.sent;
  if (!s) return '';
  return s.head + (s.body ?? '');
});

function phaseTitle(phase: string): string {
  return ({ dns: 'Could not find the server', connect: 'Could not connect', proxy: 'The proxy failed', tls: 'Secure connection failed',
    send: 'Sending failed', receive: 'The response failed', timeout: 'Timed out', cancelled: 'Cancelled', prepare: 'The request cannot be sent',
    auth: 'Authentication failed', app: 'Something went wrong' } as Record<string, string>)[phase] ?? 'The request failed';
}

function cert(ms: number) {
  return new Date(ms).toLocaleDateString(undefined, { year: 'numeric', month: 'short', day: 'numeric' });
}

function dn(name: string, key: string) {
  const m = new RegExp(`(?:^|,)\\s*${key}=([^,]+)`).exec(name);
  return m ? m[1] : name;
}

function key(e: KeyboardEvent) {
  if (e.key === 'Escape' && props.doc.sending) emit('cancel');
}
onMounted(() => window.addEventListener('keydown', key));
onBeforeUnmount(() => window.removeEventListener('keydown', key));
</script>

<template>
  <section class="response" aria-label="Response">
    <div v-if="doc.sending" class="state">
      <div class="spinner" />
      <p>Sending… <span class="mono">{{ formatMs(elapsed) }}</span></p>
      <button class="btn sm" @click="emit('cancel')">Cancel <kbd>Esc</kbd></button>
    </div>

    <div v-else-if="!r" class="state empty">
      <p>Send the request to see the response.</p>
      <p class="faint"><kbd>Ctrl</kbd> <kbd>Enter</kbd> sends, <kbd>Ctrl</kbd> <kbd>S</kbd> saves.</p>
    </div>

    <div v-else-if="r.error" class="failure">
      <h2>{{ phaseTitle(r.error.phase) }}</h2>
      <p class="message selectable">{{ r.error.message }}</p>
      <p v-if="r.error.hint" class="hint">{{ r.error.hint }}</p>
      <p v-if="r.unresolved.length" class="hint warn">Not defined in any scope: <span class="mono">{{ r.unresolved.map((n) => '{' + '{' + n + '}' + '}').join(', ') }}</span></p>
      <details v-if="r.sent" class="sent-details">
        <summary>What was sent</summary>
        <pre class="mono selectable">{{ r.sent.head }}{{ r.sent.body ?? '' }}</pre>
      </details>
    </div>

    <template v-else>
      <header class="status-line">
        <span class="code" :class="statusClass(r.status)">{{ r.status }}</span>
        <span class="reason" :class="statusClass(r.status)">{{ reason }}</span>
        <span class="metric" title="Total time, redirects included">{{ formatMs(r.totalMs) }}</span>
        <span class="metric" :title="`${formatBytes(r.sizes.bodyWire)} on the wire, ${formatBytes(r.sizes.bodyDecoded)} decoded`">{{ formatBytes(r.sizes.bodyDecoded) }}</span>
        <span class="metric faint">{{ r.version }}</span>
        <div class="grow" />
        <Picker v-model="view" :options="views" small align="end" aria-label="Response view" class="view-picker" />
        <button class="btn ghost sm icon" title="Copy" aria-label="Copy" @click="copyBody"><Icon :path="mdiContentCopy" :size="14" /></button>
        <button class="btn ghost sm icon" title="Save the body to a file" aria-label="Save body" @click="saveBody"><Icon :path="mdiDownload" :size="15" /></button>
      </header>

      <div v-if="fault" class="fault selectable">
        <span class="fault-title">SOAP Fault</span>
        <span class="mono">{{ fault.code }}{{ fault.subcode ? ' › ' + fault.subcode : '' }}</span>
        <span class="fault-reason">{{ fault.reason }}</span>
        <span v-if="fault.detail" class="mono faint">{{ fault.detail }}</span>
      </div>
      <div v-if="r.warnings.length || r.body?.note" class="warnings">
        <p v-if="r.body?.note" :class="r.body.complete ? 'faint' : 'warn'">{{ r.body.note }}</p>
        <p v-for="w in r.warnings" :key="w" class="warn">{{ w }}</p>
      </div>

      <div class="view">
        <template v-if="view === 'body'">
          <BodyView v-if="r.body && r.body.kind !== 'empty'" ref="bodyView" :result="r" :previous="doc.previous" :view="doc.view" :wrap="wrap" />
          <p v-else class="pad faint">The response has no body.</p>
        </template>

        <div v-else-if="view === 'headers'" class="scroll pad">
          <table class="kv-table selectable">
            <tr v-for="(h, i) in r.headers" :key="i"><th class="mono">{{ h.name }}</th><td class="mono">{{ h.value }}</td></tr>
          </table>
          <template v-if="r.trailers.length">
            <h3>Trailers</h3>
            <table class="kv-table selectable">
              <tr v-for="(h, i) in r.trailers" :key="i"><th class="mono">{{ h.name }}</th><td class="mono">{{ h.value }}</td></tr>
            </table>
          </template>
          <template v-if="r.interim.length">
            <h3>Interim responses</h3>
            <p v-for="(i, k) in r.interim" :key="k" class="mono small">{{ i.status }} {{ i.reason }}</p>
          </template>
        </div>

        <div v-else-if="view === 'cookies'" class="scroll pad">
          <p v-if="!r.cookies.length" class="faint">The response set no cookies.</p>
          <table v-else class="kv-table selectable">
            <tr><th>Name</th><td class="faint">Value</td><td class="faint">Domain / path</td><td class="faint">Result</td></tr>
            <tr v-for="(c, i) in r.cookies" :key="i">
              <th class="mono">{{ c.name }}</th>
              <td class="mono">{{ c.value }}</td>
              <td class="mono faint">{{ c.domain }}{{ c.path }}</td>
              <td :class="c.action === 'refused' ? 'danger' : 'muted'">{{ c.action === 'refused' ? `Refused: ${c.reason}` : c.action === 'deleted' ? 'Deleted' : 'Stored' }}</td>
            </tr>
          </table>
        </div>

        <div v-else-if="view === 'timing'" class="scroll pad timing">
          <div v-for="p in timingParts" :key="p.label" class="bar-row">
            <span class="bar-label">{{ p.label }}</span>
            <span class="bar-track"><span class="bar" :style="{ left: p.left + '%', width: p.width + '%' }" /></span>
            <span class="bar-value mono">{{ p.us ? formatMs(p.us / 1000) : '—' }}</span>
          </div>
          <div class="bar-row total">
            <span class="bar-label">Total (this exchange)</span><span /><span class="bar-value mono">{{ formatMs(r.timing.total / 1000) }}</span>
          </div>
          <p class="faint small">
            {{ r.timing.connect === 0 && r.timing.dns === 0 ? 'The connection was reused, so there was no DNS, connect or TLS time.' : '' }}
            Connected to <span class="mono">{{ r.remoteAddress }}</span><template v-if="r.proxy"> through {{ r.proxy }}</template>.
            Sent {{ formatBytes(r.sizes.requestHeaders + r.sizes.requestBody) }}, received {{ formatBytes(r.sizes.headers + r.sizes.bodyWire) }}.
          </p>
        </div>

        <div v-else-if="view === 'checks'" class="scroll pad">
          <table v-if="r.checks.length" class="kv-table">
            <tr v-for="(c, i) in r.checks" :key="c.id">
              <th :class="c.passed ? 'muted' : 'danger'">{{ c.passed ? 'Passed' : 'Failed' }}</th>
              <td>Check {{ i + 1 }}</td>
              <td class="mono selectable">{{ c.message ?? (c.actual != null ? `got ${c.actual}` : '') }}</td>
            </tr>
          </table>
          <template v-if="r.captures.length">
            <h3>Saved values</h3>
            <table class="kv-table">
              <tr v-for="c in r.captures" :key="c.id">
                <th class="mono">{{ c.variable }}</th>
                <td class="mono selectable" :class="{ danger: c.value == null }">{{ c.value ?? c.message }}</td>
                <td class="faint">{{ c.scope === 'local' ? 'this session' : c.scope }}</td>
              </tr>
            </table>
          </template>
        </div>

        <div v-else-if="view === 'sent'" class="sent">
          <p class="faint small pad-x">{{ r.sent?.method }} <span class="mono">{{ r.sent?.url }}</span> — exactly as written to the connection; secret values are shown as •••.</p>
          <CodeEditor :model-value="sentText" readonly :wrap="wrap" language="text" class="viewer" aria-label="What was sent" />
        </div>

        <div v-else-if="view === 'hops'" class="scroll pad">
          <table class="kv-table">
            <tr v-for="(h, i) in r.hops" :key="i">
              <th class="mono" :class="statusClass(h.status)">{{ h.status }}</th>
              <td class="mono">{{ h.method }}</td>
              <td class="mono selectable">{{ h.url }}</td>
              <td class="faint">{{ h.kind === 'auth' ? h.note : h.kind === 'redirect' ? 'redirect' : 'final' }}</td>
              <td class="mono faint">{{ formatMs(h.timing.total / 1000) }}</td>
            </tr>
          </table>
        </div>

        <div v-else-if="view === 'tls' && r.tls" class="scroll pad">
          <p class="small">{{ r.tls.protocol }}<span class="vsep" aria-hidden="true" /><span class="mono">{{ r.tls.cipher }}</span></p>
          <div v-for="(c, i) in r.tls.certificates" :key="i" class="cert">
            <h3>{{ i === 0 ? 'Server certificate' : `Issuer ${i}` }}: {{ dn(c.subject, 'CN') }}</h3>
            <table class="kv-table selectable">
              <tr><th>Subject</th><td class="mono">{{ c.subject }}</td></tr>
              <tr><th>Issuer</th><td class="mono">{{ c.issuer }}</td></tr>
              <tr><th>Valid</th><td :class="{ danger: c.notAfter < Date.now() }">{{ cert(c.notBefore) }} – {{ cert(c.notAfter) }}</td></tr>
              <tr v-if="c.names.length"><th>Names</th><td class="mono">{{ c.names.join(', ') }}</td></tr>
              <tr><th>Key / signature</th><td>{{ c.keyAlgorithm }} / {{ c.signatureAlgorithm }}</td></tr>
              <tr><th>SHA-256</th><td class="mono small">{{ c.sha256 }}</td></tr>
            </table>
          </div>
        </div>
      </div>

      <footer class="summary">
        <button @click="view = 'headers'"><span class="faint">Headers</span> {{ r.headers.length }}</button>
        <button @click="view = 'cookies'"><span class="faint">Cookies</span> {{ setCookies.length ? plural(setCookies.length, 'set', 'set') : 'none' }}</button>
        <button v-if="r.checks.length" @click="view = 'checks'">
          <span class="faint">Checks</span> <span :class="{ danger: failed }">{{ failed ? `${failed} failed` : `${passed} of ${r.checks.length} passed` }}</span>
        </button>
        <button v-if="r.hops.length > 1" @click="view = 'hops'"><span class="faint">Redirects</span> {{ r.hops.length - 1 }}</button>
        <span class="faint at">{{ formatTime(r.startedAt) }}</span>
      </footer>
    </template>
  </section>
</template>

<style scoped>
.response {
  display: flex;
  flex-direction: column;
  min-height: 0;
  min-width: 0;
  height: 100%;
  background: var(--bg);
}
.state {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  color: var(--text-2);
}
.state p {
  margin: 0;
}
.spinner {
  width: 18px;
  height: 18px;
  border: 2px solid var(--border-strong);
  border-top-color: var(--text);
  border-radius: 50%;
  animation: spin 0.8s linear infinite;
}
@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}
.failure {
  padding: 24px;
  overflow: auto;
}
.failure h2 {
  margin: 0 0 8px;
  font-size: calc(var(--fs) + 3px);
  font-weight: 600;
  color: var(--danger);
}
.message {
  margin: 0 0 8px;
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.hint {
  margin: 0 0 8px;
  color: var(--text-2);
  line-height: 1.5;
}
.sent-details summary {
  cursor: pointer;
  color: var(--text-2);
  margin: 12px 0 6px;
}
.sent-details pre {
  margin: 0;
  padding: 10px;
  border: 1px solid var(--border);
  border-radius: var(--radius);
  background: var(--bg-code);
  white-space: pre-wrap;
  font-size: calc(var(--fs) - 1px);
}
.status-line {
  display: flex;
  align-items: center;
  gap: 12px;
  height: 44px;
  flex: none;
  padding: 0 10px 0 16px;
  border-bottom: 1px solid var(--border);
}
.code {
  font-weight: 650;
  font-size: calc(var(--fs) + 2px);
  font-variant-numeric: tabular-nums;
}
.reason {
  color: var(--text-2);
  margin-left: -6px;
}
.code.err,
.reason.err {
  color: var(--danger);
}
.code.warn,
.reason.warn {
  color: var(--warn);
}
.metric {
  color: var(--text-2);
  font-variant-numeric: tabular-nums;
}
.grow {
  flex: 1;
}
/* Picker draws its button outside this component's scope */
:deep(.view-picker) {
  min-width: 140px;
}
.fault {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 12px;
  align-items: baseline;
  padding: 10px 16px;
  border-bottom: 1px solid var(--border);
  border-left: 2px solid var(--danger);
  font-size: var(--fs-sm);
}
.fault-title {
  color: var(--danger);
  font-weight: 600;
}
.fault-reason {
  color: var(--text);
}
.warnings {
  padding: 6px 16px;
  border-bottom: 1px solid var(--border);
  font-size: var(--fs-sm);
  background: var(--bg-subtle);
}
.warnings p {
  margin: 2px 0;
}
.view {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
}
.scroll {
  overflow: auto;
}
.pad {
  padding: 12px 16px;
}
.pad-x {
  padding: 8px 16px 0;
  margin: 0;
}
.small {
  font-size: var(--fs-sm);
}
h3 {
  font-size: var(--fs);
  font-weight: 600;
  margin: 16px 0 6px;
}
.kv-table {
  border-collapse: collapse;
  width: 100%;
  font-size: calc(var(--fs) - 0.5px);
}
.kv-table th,
.kv-table td {
  text-align: left;
  vertical-align: top;
  padding: 5px 10px 5px 0;
  border-bottom: 1px solid var(--border);
  overflow-wrap: anywhere;
}
.kv-table th {
  font-weight: 500;
  white-space: nowrap;
  width: 1%;
  padding-right: 20px;
}
.timing {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.bar-row {
  display: grid;
  grid-template-columns: 150px minmax(0, 1fr) 80px;
  align-items: center;
  gap: 12px;
  font-size: var(--fs-sm);
}
.bar-label {
  color: var(--text-2);
}
.bar-track {
  position: relative;
  height: 10px;
  background: var(--bg-subtle);
  border-radius: 2px;
}
.bar {
  position: absolute;
  top: 0;
  bottom: 0;
  background: var(--accent);
  opacity: 0.75;
  border-radius: 2px;
}
.bar-value {
  text-align: right;
}
.bar-row.total {
  border-top: 1px solid var(--border);
  padding-top: 6px;
  font-weight: 600;
}
.sent {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
}
.viewer {
  flex: 1;
  min-height: 0;
}
.cert {
  margin-top: 8px;
}
.summary {
  display: flex;
  align-items: center;
  gap: 4px;
  height: 32px;
  flex: none;
  padding: 0 8px;
  border-top: 1px solid var(--border);
  font-size: var(--fs-sm);
}
.summary button {
  border: 0;
  background: none;
  color: var(--text);
  padding: 3px 8px;
  border-radius: var(--radius);
  cursor: pointer;
}
.summary button:hover {
  background: var(--bg-hover);
}
.at {
  margin-left: auto;
  padding-right: 6px;
}
</style>
