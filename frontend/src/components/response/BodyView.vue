<script setup lang="ts">
// The response body: Pretty (formatted, foldable), Raw, Hex, Preview (images, PDF, audio, video, HTML in a frame without scripts), Table
// (JSON arrays of objects) and Diff (against the previous run). A JSONPath or XPath filter narrows what is shown.
import { diffLines } from 'diff';
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import { api, type BodyInfo, type ExecutionResult } from '../../api';
import { base64ToBytes, embeddedXml, hexDump, pretty, prettyJson } from '../../format';
import { toastError } from '../../stores/ui';
import { debounce, formatBytes } from '../../util';
import CodeEditor from '../code/CodeEditor.vue';
import Segmented from '../ui/Segmented.vue';

const props = defineProps<{ result: ExecutionResult; previous: ExecutionResult | null; view: { bodyMode: string; filter: string }; wrap: boolean }>();

const body = computed<BodyInfo>(() => props.result.body!);
const text = ref(body.value.text ?? '');
const fullLoaded = ref(!body.value.truncated);
const loadingAll = ref(false);

watch(() => props.result.id, () => {
  text.value = body.value.text ?? '';
  fullLoaded.value = !body.value.truncated;
  releasePreview();
});

/** XML inside a text field of the response (a SOAP `<response>` that carries a document), unescaped. */
const embedded = computed(() => (body.value.kind === 'text' && body.value.format === 'xml' ? embeddedXml(text.value) : []));
const embeddedText = computed(() => {
  const many = embedded.value.length > 1;
  return embedded.value.map((e) => (many ? `<!-- ${e.name} -->\n` : '') + pretty(e.xml, 'xml').text).join('\n\n');
});

const modes = computed(() => {
  const list: { value: string; label: string }[] = [];
  if (body.value.kind === 'text') list.push({ value: 'pretty', label: 'Pretty' }, { value: 'raw', label: 'Raw' });
  if (embedded.value.length) list.push({ value: 'embedded', label: 'Embedded XML' });
  if (body.value.preview) list.push({ value: 'preview', label: 'Preview' });
  if (isTable.value) list.push({ value: 'table', label: 'Table' });
  list.push({ value: 'hex', label: 'Hex' });
  if (props.previous?.body?.kind === 'text' && body.value.kind === 'text') list.push({ value: 'diff', label: 'Diff' });
  return list;
});

const mode = computed({
  get: () => (modes.value.some((m) => m.value === props.view.bodyMode) ? props.view.bodyMode : modes.value[0].value),
  set: (v) => (props.view.bodyMode = v),
});

watch(() => props.result.id, () => {
  // a binary body opens in Preview when it can, else Hex
  if (body.value.kind === 'binary') props.view.bodyMode = body.value.preview ? 'preview' : 'hex';
  else if (props.view.bodyMode === 'hex' || props.view.bodyMode === 'preview') props.view.bodyMode = 'pretty';
}, { immediate: true });

const formatted = computed(() => pretty(text.value, body.value.format));
const language = computed(() => (['json', 'xml', 'html', 'javascript'].includes(body.value.format) ? body.value.format : 'text'));

// ---- filter
const filterResult = ref<{ results: string[]; count: number } | null>(null);
const filterError = ref('');
const filterKind = computed<'jsonpath' | 'xpath' | null>(() => (body.value.format === 'json' ? 'jsonpath' : body.value.format === 'xml' || body.value.format === 'html' ? 'xpath' : null));
const runFilter = debounce(async () => {
  const expr = props.view.filter.trim();
  filterError.value = '';
  if (!expr || !filterKind.value) {
    filterResult.value = null;
    return;
  }
  try {
    filterResult.value = await api.filter({ text: text.value, kind: filterKind.value, expression: expr });
  } catch (e) {
    filterResult.value = null;
    filterError.value = e instanceof Error ? e.message : String(e);
  }
}, 250);
watch(() => [props.view.filter, text.value], runFilter, { immediate: true });

const shownText = computed(() => {
  if (mode.value === 'embedded') return embeddedText.value;
  if (filterResult.value) return filterResult.value.results.join('\n');
  return mode.value === 'raw' ? text.value : formatted.value.text;
});

// ---- table
const tableRows = computed<Record<string, unknown>[] | null>(() => {
  if (body.value.format !== 'json') return null;
  try {
    const data = JSON.parse(filterResult.value ? `[${filterResult.value.results.join(',')}]` : text.value);
    const arr = Array.isArray(data) ? data : Array.isArray(data?.data) ? data.data : Array.isArray(data?.items) ? data.items : Array.isArray(data?.results) ? data.results : null;
    if (!arr || !arr.length || typeof arr[0] !== 'object' || arr[0] === null) return null;
    return arr.slice(0, 1000) as Record<string, unknown>[];
  } catch {
    return null;
  }
});
const isTable = computed(() => !!tableRows.value);
const columns = computed(() => {
  const cols = new Set<string>();
  for (const row of tableRows.value?.slice(0, 50) ?? []) Object.keys(row).forEach((k) => cols.add(k));
  return [...cols].slice(0, 30);
});
function cell(v: unknown): string {
  if (v == null) return v === null ? 'null' : '';
  return typeof v === 'object' ? JSON.stringify(v) : String(v);
}

// ---- hex and preview
const hex = ref('');
const previewUrl = ref<string | null>(null);
const previewHtml = ref('');
const loadingBinary = ref(false);

async function fetchBytes(max: number): Promise<Uint8Array> {
  const chunks: Uint8Array[] = [];
  let offset = 0;
  const total = Math.min(body.value.size, max);
  while (offset < total) {
    const r = await api.responseBody(props.result.id, offset, Math.min(2 * 1024 * 1024, total - offset), 'base64');
    const bytes = base64ToBytes(r.data);
    if (!bytes.length) break;
    chunks.push(bytes);
    offset += bytes.length;
  }
  const out = new Uint8Array(offset);
  let at = 0;
  for (const c of chunks) {
    out.set(c, at);
    at += c.length;
  }
  return out;
}

watch([mode, () => props.result.id], async ([m]) => {
  try {
    if (m === 'hex' && !hex.value) {
      loadingBinary.value = true;
      hex.value = hexDump(await fetchBytes(64 * 1024));
    } else if (m === 'preview' && !previewUrl.value && !previewHtml.value) {
      loadingBinary.value = true;
      if (body.value.preview === 'html') {
        previewHtml.value = text.value;
      } else {
        const bytes = await fetchBytes(100 * 1024 * 1024);
        const type = body.value.mediaType ?? 'application/octet-stream';
        previewUrl.value = URL.createObjectURL(new Blob([bytes.buffer as ArrayBuffer], { type }));
      }
    }
  } catch (e) {
    toastError('Could not load the body', e);
  } finally {
    loadingBinary.value = false;
  }
}, { immediate: true });

function releasePreview() {
  if (previewUrl.value) URL.revokeObjectURL(previewUrl.value);
  previewUrl.value = null;
  previewHtml.value = '';
  hex.value = '';
}
onBeforeUnmount(releasePreview);

async function loadAll() {
  loadingAll.value = true;
  try {
    const bytes = await fetchBytes(body.value.size);
    text.value = new TextDecoder(body.value.charset ?? 'utf-8').decode(bytes);
    fullLoaded.value = true;
  } catch (e) {
    toastError('Could not load the whole body', e);
  } finally {
    loadingAll.value = false;
  }
}

// ---- diff
const diff = computed(() => {
  if (mode.value !== 'diff' || !props.previous?.body?.text) return [];
  const norm = (t: string, format: string) => {
    if (format === 'json') {
      try {
        return prettyJson(JSON.stringify(sortKeys(JSON.parse(t))));
      } catch {
        return t;
      }
    }
    return pretty(t, format).text;
  };
  return diffLines(norm(props.previous.body.text, props.previous.body.format), norm(text.value, body.value.format));
});
/** The diff as display lines: added and removed chunks are marked, the trailing newline of each chunk dropped. */
const diffView = computed(() =>
  diff.value.map((d) => {
    const mark = d.added ? '+ ' : d.removed ? '- ' : '  ';
    const chunk = d.value.endsWith('\n') ? d.value.slice(0, -1) : d.value;
    return { cls: d.added ? 'add-line' : d.removed ? 'del-line' : 'same', text: chunk.split('\n').map((l) => mark + l).join('\n') };
  }),
);

const diffStats = computed(() => {
  let added = 0;
  let removed = 0;
  for (const d of diff.value) {
    if (d.added) added += d.count ?? 0;
    if (d.removed) removed += d.count ?? 0;
  }
  return { added, removed };
});

function sortKeys(v: unknown): unknown {
  if (Array.isArray(v)) return v.map(sortKeys);
  if (v && typeof v === 'object') {
    return Object.fromEntries(Object.keys(v as object).sort().map((k) => [k, sortKeys((v as Record<string, unknown>)[k])]));
  }
  return v;
}

defineExpose({ text: () => shownText.value });
</script>

<template>
  <div class="body-view">
    <div class="toolbar">
      <Segmented v-model="mode" :options="modes" small aria-label="Body view" />
      <input
        v-if="filterKind && (mode === 'pretty' || mode === 'raw' || mode === 'table')"
        v-model="view.filter"
        class="field mono filter"
        :class="{ bad: filterError }"
        :placeholder="filterKind === 'jsonpath' ? 'Filter: $.data[*].id' : 'Filter: //item/name'"
        spellcheck="false"
        :title="filterError"
        aria-label="Filter"
      />
      <span v-if="filterResult" class="faint small">{{ filterResult.count }} match{{ filterResult.count === 1 ? '' : 'es' }}</span>
      <span v-if="filterError" class="danger small ellipsis" :title="filterError">{{ filterError }}</span>
      <span v-if="mode === 'diff'" class="small"><span class="add">+{{ diffStats.added }}</span> <span class="del">−{{ diffStats.removed }}</span> lines vs the previous run</span>
      <span v-if="formatted.error && mode === 'pretty'" class="warn small ellipsis" :title="formatted.error">Not valid {{ body.format.toUpperCase() }}; shown as received</span>
    </div>

    <div v-if="body.truncated && !fullLoaded" class="banner">
      Showing the first {{ formatBytes(text.length) }} of {{ formatBytes(body.size) }}.
      <button class="link" :disabled="loadingAll" @click="loadAll">{{ loadingAll ? 'Loading…' : 'Load everything' }}</button>
    </div>

    <div class="content">
      <template v-if="mode === 'pretty' || mode === 'raw' || mode === 'embedded'">
        <CodeEditor :model-value="shownText" :language="mode === 'embedded' ? 'xml' : filterResult ? (filterKind === 'jsonpath' ? 'json' : 'xml') : language" readonly :wrap="wrap" class="viewer" aria-label="Response body" />
      </template>
      <template v-else-if="mode === 'hex'">
        <p v-if="loadingBinary" class="pad faint">Loading…</p>
        <pre v-else class="hex selectable">{{ hex }}<template v-if="body.size > 65536">
… (first 64 KB of {{ formatBytes(body.size) }}; save the body to see all of it)</template></pre>
      </template>
      <template v-else-if="mode === 'preview'">
        <p v-if="loadingBinary" class="pad faint">Loading…</p>
        <iframe v-else-if="body.preview === 'html'" class="frame" sandbox="" :srcdoc="previewHtml" title="HTML preview (scripts are not run)" />
        <div v-else-if="previewUrl" class="media">
          <img v-if="body.preview === 'image' || body.preview === 'svg'" :src="previewUrl" alt="Response image" />
          <iframe v-else-if="body.preview === 'pdf'" class="frame" :src="previewUrl" title="PDF preview" />
          <audio v-else-if="body.preview === 'audio'" :src="previewUrl" controls />
          <video v-else-if="body.preview === 'video'" :src="previewUrl" controls />
        </div>
      </template>
      <template v-else-if="mode === 'table' && tableRows">
        <div class="table-wrap">
          <table class="tbl selectable">
            <thead><tr><th>#</th><th v-for="c in columns" :key="c">{{ c }}</th></tr></thead>
            <tbody>
              <tr v-for="(row, i) in tableRows" :key="i">
                <td class="faint">{{ i }}</td>
                <td v-for="c in columns" :key="c" class="mono">{{ cell(row[c]) }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </template>
      <template v-else-if="mode === 'diff'">
        <pre class="diff selectable"><span v-for="(d, k) in diffView" :key="k" :class="d.cls">{{ d.text }}</span></pre>
      </template>
    </div>
  </div>
</template>

<style scoped>
.body-view {
  display: flex;
  flex-direction: column;
  min-height: 0;
  flex: 1;
}
.toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 14px;
  border-bottom: 1px solid var(--border);
  flex: none;
  min-width: 0;
}
.filter {
  height: 24px;
  flex: 1;
  max-width: 320px;
  font-size: var(--fs-sm);
}
.filter.bad {
  border-color: var(--danger);
}
.small {
  font-size: var(--fs-sm);
}
.ellipsis {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  min-width: 0;
}
.banner {
  padding: 6px 14px;
  font-size: var(--fs-sm);
  color: var(--text-2);
  border-bottom: 1px solid var(--border);
  background: var(--bg-subtle);
}
.content {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}
.viewer {
  flex: 1;
  min-height: 0;
}
.pad {
  padding: 14px;
}
.hex,
.diff {
  margin: 0;
  padding: 10px 14px;
  overflow: auto;
  flex: 1;
  font-family: var(--mono);
  font-size: calc(var(--fs) - 1px);
  line-height: 1.55;
}
.frame {
  flex: 1;
  border: 0;
  background: #fff;
  width: 100%;
}
.media {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px;
  overflow: auto;
  background-color: var(--bg-subtle);
}
.media img {
  max-width: 100%;
  max-height: 100%;
  background-image: linear-gradient(45deg, var(--bg-hover) 25%, transparent 25%, transparent 75%, var(--bg-hover) 75%),
    linear-gradient(45deg, var(--bg-hover) 25%, transparent 25%, transparent 75%, var(--bg-hover) 75%);
  background-size: 16px 16px;
  background-position: 0 0, 8px 8px;
}
.media video {
  max-width: 100%;
  max-height: 100%;
}
.table-wrap {
  flex: 1;
  overflow: auto;
}
.tbl {
  border-collapse: collapse;
  font-size: var(--fs-sm);
  min-width: 100%;
}
.tbl th,
.tbl td {
  border-bottom: 1px solid var(--border);
  border-right: 1px solid var(--border);
  padding: 4px 8px;
  text-align: left;
  white-space: nowrap;
  max-width: 320px;
  overflow: hidden;
  text-overflow: ellipsis;
}
.tbl th {
  position: sticky;
  top: 0;
  background: var(--bg-subtle);
  color: var(--text-2);
  font-weight: 500;
}
.add-line {
  color: var(--ok);
  background: var(--ok-bg);
  display: block;
}
.del-line {
  color: var(--danger);
  background: var(--danger-bg);
  display: block;
}
.same {
  color: var(--text-2);
  display: block;
}
.add {
  color: var(--ok);
}
.del {
  color: var(--danger);
}
</style>
