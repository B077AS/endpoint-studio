<script setup lang="ts">
// The request as one scrolling page of sections (the layout chosen from the mockups: no tabs). Each section shows a one-line summary
// when closed; sections not used yet are offered as "+ …" links at the bottom. The response sits on the right or below.
import { mdiCodeTags, mdiPlus, mdiTableEdit, mdiTextBoxEditOutline } from '@mdi/js';
import { computed, onBeforeUnmount, onMounted, provide, ref, watch } from 'vue';
import { api, type Auth, type ContainerSpec, type VisibleVariable } from '../../api';
import { authLabel, bodyLabel, COMMON_HEADERS, looksLikeCurl, normalizeContainer, syncPathVars } from '../../model';
import { cancel, isDirty, save, send, type OpenDoc } from '../../stores/editor';
import { breadcrumb } from '../../stores/tree';
import { openModal } from '../../stores/ui';
import { ws } from '../../stores/workspace';
import { formatBytes, plural, relativeTime } from '../../util';
import ResponsePane from '../response/ResponsePane.vue';
import Icon from '../ui/Icon.vue';
import Splitter from '../shell/Splitter.vue';
import AuthEditor from './AuthEditor.vue';
import BodyEditor from './BodyEditor.vue';
import CapturesEditor from './CapturesEditor.vue';
import ChecksEditor from './ChecksEditor.vue';
import KeyValueTable from './KeyValueTable.vue';
import Section from './Section.vue';
import SettingsEditor from './SettingsEditor.vue';
import SoapPanel from './SoapPanel.vue';
import UrlBar from './UrlBar.vue';
import { VARIABLE_CONTEXT } from './varContext';

const props = defineProps<{ doc: OpenDoc }>();
const spec = computed(() => props.doc.spec);
const soap = computed(() => !!spec.value.soap);
const dirty = computed(() => isDirty(props.doc));
const urlBar = ref<InstanceType<typeof UrlBar> | null>(null);
const bulkQuery = ref(false);
const bulkHeaders = ref(false);

// ---- what the request inherits and which variables exist
const parents = ref<{ id: string; kind: string; name: string; spec: ContainerSpec }[]>([]);
const variables = ref<VisibleVariable[]>([]);

async function loadContext() {
  parents.value = [];
  if (props.doc.itemId) {
    try {
      const { items } = await api.ancestors(props.doc.itemId);
      parents.value = items.map((i) => ({ id: i.id, kind: i.kind, name: i.name, spec: normalizeContainer(i.draft ?? i.data) }));
    } catch {
      // the item may have just been deleted
    }
  }
  await loadVariables();
}

async function loadVariables() {
  if (!ws.current) return;
  try {
    const { variables: list } = await api.visibleVariables(ws.current.id, props.doc.itemId, ws.activeEnvId);
    variables.value = list.filter((v) => !v.shadowed);
  } catch {
    variables.value = [];
  }
}

watch(() => props.doc.key, loadContext, { immediate: true });
watch(() => ws.activeEnvId, loadVariables);
watch(() => ws.environments, loadVariables, { deep: true });
watch(() => ws.varsVersion, loadVariables);

const variableNames = computed(() => variables.value.map((v) => v.name));
const knownVariables = computed(() => new Map(variables.value.map((v) => [v.name, v])));
/** where a variable that is not defined yet can be saved: the active environment, the collection, the workspace globals */
const variableHomes = computed(() => {
  const out: { kind: 'environment' | 'collection' | 'globals'; id: string; label: string }[] = [];
  const env = ws.environments.find((e) => e.id === ws.activeEnvId);
  if (env) out.push({ kind: 'environment', id: env.id, label: env.name });
  const coll = parents.value[0];
  if (coll?.kind === 'collection') out.push({ kind: 'collection', id: coll.id, label: coll.name });
  if (ws.current) out.push({ kind: 'globals', id: ws.current.id, label: 'Globals' });
  return out;
});
provide(VARIABLE_CONTEXT, { known: knownVariables, homes: variableHomes });
const completionNames = computed(() => [...variableNames.value, '$guid', '$timestamp', '$isoTimestamp', '$randomInt', '$randomEmail', '$randomUUID', '$randomFullName']);

const inheritedAuth = computed<{ from: string; type: string } | null>(() => {
  for (let i = parents.value.length - 1; i >= 0; i--) {
    const a: Auth = parents.value[i].spec.auth;
    if (a.type !== 'inherit') return { from: parents.value[i].name, type: a.type };
  }
  return null;
});

const inheritedHeaders = computed(() => parents.value.flatMap((p) => p.spec.headers.filter((h) => h.enabled !== false && h.key)));

// ---- section summaries
const enabledParams = computed(() => spec.value.params.filter((p) => p.enabled !== false && (p.key || p.value)));
const queryLine = computed(() => {
  const off = spec.value.params.filter((p) => p.enabled === false).length;
  if (!spec.value.params.length) return 'none';
  return `${enabledParams.value.length}${off ? ` · ${off} off` : ''} · ${enabledParams.value.map((p) => p.key).slice(0, 5).join(', ')}`;
});
const headersLine = computed(() => {
  const own = spec.value.headers.filter((h) => h.enabled !== false && h.key);
  const parts = [own.length ? `${own.length}` : 'none'];
  if (own.length) parts.push(own.map((h) => h.key).slice(0, 5).join(', '));
  if (inheritedHeaders.value.length) parts.push(`+ ${inheritedHeaders.value.length} from ${parents.value[0]?.name ?? 'the collection'}`);
  return parts.join(' · ');
});
const authLine = computed(() => {
  const a = spec.value.auth;
  if (a.type === 'inherit') return inheritedAuth.value && inheritedAuth.value.type !== 'none' ? `${authLabel(inheritedAuth.value.type)}, inherited from ${inheritedAuth.value.from}` : 'None (nothing to inherit)';
  if (a.type === 'none') return 'None';
  if (a.type === 'oauth2') return `OAuth 2.0 · ${(a.fields.grantType ?? 'client_credentials').replace(/_/g, ' ')}`;
  return authLabel(a.type);
});
const bodyLine = computed(() => {
  const b = spec.value.body;
  if (b.mode === 'none') return 'none';
  if (['json', 'xml', 'text', 'html', 'javascript'].includes(b.mode)) return `${bodyLabel(b.mode)} · ${formatBytes(new TextEncoder().encode(b.text).length)}`;
  if (b.mode === 'form') return `${bodyLabel(b.mode)} · ${plural(b.form.filter((f) => f.enabled !== false && f.key).length, 'field')}`;
  if (b.mode === 'multipart') {
    const files = b.multipart.filter((p) => p.kind === 'file').reduce((n, p) => n + p.files.length, 0);
    return `${bodyLabel(b.mode)} · ${plural(b.multipart.length, 'part')}${files ? ` · ${plural(files, 'file')}` : ''}`;
  }
  if (b.mode === 'binary') return b.file?.path ? `File · ${b.file.path.split(/[\\/]/).pop()}` : 'File · none chosen';
  return bodyLabel(b.mode);
});
const checksLine = computed(() => {
  const n = spec.value.checks.length;
  if (!n) return 'none';
  const res = props.doc.response?.checks;
  if (!res?.length) return plural(n, 'check');
  const failed = res.filter((c) => !c.passed).length;
  return `${plural(n, 'check')} · ${failed ? `${failed} failed last run` : 'all passed last run'}`;
});
const settingsChanged = computed(() => Object.values(spec.value.settings).filter((v) => v != null && v !== '').length);

// optional sections appear once used or asked for
const extra = ref<Set<string>>(new Set());
const showCaptures = computed(() => spec.value.captures.length > 0 || extra.value.has('captures'));
const showSettings = computed(() => settingsChanged.value > 0 || extra.value.has('settings'));
const showDescription = computed(() => !!spec.value.description || extra.value.has('description'));
watch(() => props.doc.key, () => (extra.value = new Set()));

watch(() => spec.value.url, () => syncPathVars(spec.value));

// ---- layout: response right or below
const page = ref<HTMLDivElement | null>(null);
const pageWidth = ref(1200);
let observer: ResizeObserver | null = null;
onMounted(() => {
  observer = new ResizeObserver((entries) => (pageWidth.value = entries[0].contentRect.width));
  if (page.value) observer.observe(page.value);
});
onBeforeUnmount(() => observer?.disconnect());
const below = computed(() => {
  const pos = ws.settings?.responsePosition ?? 'auto';
  return pos === 'below' || (pos === 'auto' && pageWidth.value < 980);
});
const split = ref(ws.settings?.splitPercent ?? 50);
function onSplit(offset: number, size: number) {
  split.value = Math.min(78, Math.max(24, (offset / size) * 100));
}
function saveSplit() {
  if (ws.settings) api.setLayout(ws.settings.sidebarWidth, Math.round(split.value)).catch(() => {});
}

const wrap = computed(() => ws.settings?.wrap ?? true);
const crumbs = computed(() => (props.doc.itemId ? breadcrumb(props.doc.itemId) : []));

function onPaste(text: string, e: ClipboardEvent) {
  if (looksLikeCurl(text)) {
    e.preventDefault();
    openModal('import', { kind: 'curl', text, target: props.doc.key });
  }
}

defineExpose({ focusUrl: () => urlBar.value?.focus() });
</script>

<template>
  <div ref="page" class="page" :class="{ below }" data-request-page>
    <div class="editor" :style="below ? { height: `${split}%` } : { width: `${split}%` }">
      <div class="top">
        <div class="crumbs">
          <template v-if="crumbs.length">
            <span v-for="c in crumbs" :key="c.id">{{ c.name }} /</span>
          </template>
          <span v-else class="faint">Not in a collection</span>
          <span class="name">{{ doc.name }}</span>
          <span class="state">{{ doc.itemId ? (dirty ? 'Edited, not saved' : 'Saved') : 'Save to keep it in a collection' }}</span>
          <span v-if="doc.response" class="state"><span class="vsep" aria-hidden="true" />sent {{ relativeTime(doc.response.startedAt) }}</span>
          <button class="link code-link" title="This request as cURL, Python, JavaScript…" @click="openModal('code')"><Icon :path="mdiCodeTags" :size="14" />Code</button>
        </div>
        <UrlBar ref="urlBar" :spec="spec" :sending="doc.sending" :dirty="dirty || !doc.itemId" :known-variables="knownVariables" :variable-homes="variableHomes"
                @send="send(doc)" @cancel="cancel(doc)" @save="save(doc)" @paste="onPaste" />
      </div>

      <div class="sections">
        <Section v-if="soap" title="SOAP" storage-key="soap" :summary="spec.soap?.action ? `Action ${spec.soap.action}` : 'no action'" default-open>
          <SoapPanel :spec="spec" part="action" />
        </Section>

        <Section v-if="!soap" title="Query parameters" storage-key="query" :summary="queryLine" :default-open="spec.params.length > 0">
          <template #actions="{ open }"><button v-if="open" class="link" @click="bulkQuery = !bulkQuery"><Icon :path="bulkQuery ? mdiTableEdit : mdiTextBoxEditOutline" :size="14" />{{ bulkQuery ? 'Table' : 'Bulk edit' }}</button></template>
          <KeyValueTable v-model:rows="spec.params" v-model:bulk="bulkQuery" separator="=" key-placeholder="Parameter" />
        </Section>

        <Section v-if="spec.pathVars.length" title="Path" storage-key="path" default-open :summary="spec.pathVars.map((p) => `:${p.key} = ${p.value || '…'}`).join(' · ')">
          <KeyValueTable v-model:rows="spec.pathVars" fixed-keys no-toggle key-placeholder="Variable" />
        </Section>

        <Section title="Headers" storage-key="headers" :summary="headersLine">
          <template #actions="{ open }"><button v-if="open" class="link" @click="bulkHeaders = !bulkHeaders"><Icon :path="bulkHeaders ? mdiTableEdit : mdiTextBoxEditOutline" :size="14" />{{ bulkHeaders ? 'Table' : 'Bulk edit' }}</button></template>
          <KeyValueTable v-model:rows="spec.headers" v-model:bulk="bulkHeaders" key-placeholder="Header" :suggestions="COMMON_HEADERS" />
          <p v-if="inheritedHeaders.length" class="inherited">
            From {{ parents.map((p) => p.name).join(' / ') }}:
            <span v-for="h in inheritedHeaders" :key="h.key" class="mono">{{ h.key }}</span>
            <span class="faint">(a header here with the same name replaces it)</span>
          </p>
          <p class="inherited faint">Host, User-Agent, Accept, Accept-Encoding, Content-Type and Content-Length are added for you unless you set them or turn them off in Settings below.</p>
        </Section>

        <Section title="Authorization" storage-key="auth" :summary="authLine">
          <AuthEditor :auth="spec.auth" :inherited="inheritedAuth" :item-id="doc.itemId" />
        </Section>

        <Section v-if="soap" title="WS-Security" storage-key="wssec" :summary="spec.wsSecurity?.type === 'usernameToken' ? `UsernameToken${spec.wsSecurity.digest ? ' (digest)' : ''}` : 'none'">
          <SoapPanel :spec="spec" part="security" />
        </Section>

        <Section :title="soap ? 'Envelope' : 'Body'" storage-key="body" :summary="bodyLine" :default-open="soap || spec.body.mode !== 'none'">
          <BodyEditor :body="spec.body" :variables="completionNames" :wrap="wrap" :soap="soap" />
        </Section>

        <Section title="Checks" storage-key="checks" :summary="checksLine" :warn="!!doc.response?.checks.some((c) => !c.passed)">
          <ChecksEditor :checks="spec.checks" :results="doc.response?.checks ?? null" :soap="soap" />
        </Section>

        <Section v-if="showCaptures" title="Save values" storage-key="captures" default-open :summary="spec.captures.length ? spec.captures.map((c) => c.variable || '…').join(', ') : 'none'">
          <CapturesEditor :captures="spec.captures" :results="doc.response?.captures ?? null" />
        </Section>

        <Section v-if="showSettings" title="Settings" storage-key="settings" default-open :summary="settingsChanged ? `${settingsChanged} changed` : 'defaults'">
          <SettingsEditor :settings="spec.settings" />
        </Section>

        <Section v-if="showDescription" title="Description" storage-key="description" default-open :summary="spec.description.split('\n')[0]">
          <textarea v-model="spec.description" class="field description" rows="4" placeholder="What this request is for, notes for your team…" />
        </Section>

        <div class="more">
          <button v-if="!showCaptures" class="link" @click="extra.add('captures')"><Icon :path="mdiPlus" :size="14" />Save values</button>
          <button v-if="!showSettings" class="link" @click="extra.add('settings')"><Icon :path="mdiPlus" :size="14" />Request settings</button>
          <button v-if="!showDescription" class="link" @click="extra.add('description')"><Icon :path="mdiPlus" :size="14" />Description</button>
        </div>
      </div>
    </div>

    <Splitter :direction="below ? 'horizontal' : 'vertical'" @move="onSplit" @done="saveSplit" />

    <div class="result">
      <ResponsePane :doc="doc" :wrap="wrap" @cancel="cancel(doc)" />
    </div>
  </div>
</template>

<style scoped>
.page {
  display: flex;
  height: 100%;
  min-height: 0;
  min-width: 0;
}
.page.below {
  flex-direction: column;
}
.editor {
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  flex: none;
}
.top {
  padding: 12px 20px 12px;
  display: flex;
  flex-direction: column;
  gap: 10px;
  flex: none;
}
.crumbs {
  display: flex;
  align-items: baseline;
  gap: 6px;
  color: var(--text-3);
  font-size: var(--fs-sm);
  min-width: 0;
  white-space: nowrap;
  overflow: hidden;
}
.crumbs .name {
  color: var(--text);
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
}
.code-link {
  margin-left: auto;
}
.crumbs .state {
  margin-left: 4px;
}
.sections {
  flex: 1;
  overflow: auto;
  padding: 0 20px 24px;
}
.inherited {
  margin: 8px 0 0;
  font-size: var(--fs-sm);
  color: var(--text-2);
  display: flex;
  flex-wrap: wrap;
  gap: 4px 8px;
}
.description {
  width: 100%;
  max-width: 720px;
}
.more {
  display: flex;
  gap: 18px;
  border-top: 1px solid var(--border);
  padding-top: 12px;
}
.more .link {
  font-size: var(--fs);
}
.result {
  flex: 1;
  min-width: 0;
  min-height: 0;
}
</style>
