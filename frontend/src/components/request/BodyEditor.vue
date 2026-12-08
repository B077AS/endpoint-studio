<script setup lang="ts">
// The body: pick a type, then a form (URL-encoded, multipart with files), a file, a GraphQL query, or an editor for raw text. Switching
// between form, URL-encoded and JSON converts the fields instead of dropping them.
import { mdiClose, mdiFileOutline, mdiFolderOpenOutline, mdiFormatIndentIncrease, mdiPaperclip, mdiTableEdit, mdiTextBoxEditOutline } from '@mdi/js';
import { computed, ref } from 'vue';
import { api, type Body, type KeyValue, type MultipartPart } from '../../api';
import { prettyJson, prettyXml } from '../../format';
import { BODY_MODES } from '../../model';
import { toast, toastError } from '../../stores/ui';
import { formatBytes } from '../../util';
import CodeEditor from '../code/CodeEditor.vue';
import Icon from '../ui/Icon.vue';
import Picker from '../ui/Picker.vue';
import KeyValueTable from './KeyValueTable.vue';

const props = withDefaults(defineProps<{ body: Body; variables: string[]; wrap: boolean; soap?: boolean }>(), { soap: false });

const JSON_PLACEHOLDER = '{ "name": "{{name}}" }';
const editor = ref<InstanceType<typeof CodeEditor> | null>(null);
const bulk = ref(false);

const modeOptions = BODY_MODES.map((m) => ({ value: m.mode, label: m.label }));
const isRaw = computed(() => ['json', 'xml', 'text', 'html', 'javascript'].includes(props.body.mode));
const defaultType = computed(
  () => ({ json: 'application/json', xml: 'application/xml', text: 'text/plain', html: 'text/html', javascript: 'application/javascript',
    form: 'application/x-www-form-urlencoded', multipart: 'multipart/form-data; boundary=…', binary: 'from the file', graphql: 'application/json', none: '' } as Record<string, string>)[props.body.mode],
);

function setMode(mode: string) {
  const from = props.body.mode;
  const to = mode as Body['mode'];
  // keep the fields when moving between the three field-based types
  if ((from === 'form' || from === 'multipart') && to === 'json' && !props.body.text.trim()) {
    const rows = from === 'form' ? props.body.form : props.body.multipart.filter((p) => p.kind === 'text');
    const obj: Record<string, string> = {};
    rows.filter((r) => r.enabled !== false && r.key).forEach((r) => (obj[r.key] = r.value));
    if (Object.keys(obj).length) props.body.text = JSON.stringify(obj, null, 2);
  } else if (from === 'json' && (to === 'form' || to === 'multipart')) {
    try {
      const obj = JSON.parse(props.body.text || '{}');
      if (obj && typeof obj === 'object' && !Array.isArray(obj)) {
        const rows: KeyValue[] = Object.entries(obj).map(([key, value]) => ({ key, value: typeof value === 'string' ? value : JSON.stringify(value), enabled: true, description: '' }));
        if (to === 'form' && !props.body.form.length) props.body.form = rows;
        if (to === 'multipart' && !props.body.multipart.length) props.body.multipart = rows.map((r) => ({ ...r, kind: 'text', files: [], contentType: null, fileName: null }));
      }
    } catch {
      // not an object: nothing to convert
    }
  } else if (from === 'form' && to === 'multipart' && !props.body.multipart.length) {
    props.body.multipart = props.body.form.map((r) => ({ ...r, kind: 'text', files: [], contentType: null, fileName: null }));
  } else if (from === 'multipart' && to === 'form' && !props.body.form.length) {
    props.body.form = props.body.multipart.filter((p) => p.kind === 'text').map((p) => ({ key: p.key, value: p.value, enabled: p.enabled, description: p.description }));
  }
  props.body.mode = to;
}

function beautify() {
  try {
    if (props.body.mode === 'json') editor.value?.replaceAll(prettyJson(props.body.text));
    else if (props.body.mode === 'xml') editor.value?.replaceAll(prettyXml(props.body.text));
  } catch (e) {
    toast('Cannot format', e instanceof Error ? e.message : String(e), true);
  }
}

// ---- multipart
const parts = computed({
  get: () => props.body.multipart,
  set: (v) => (props.body.multipart = v),
});

function updatePart(i: number, change: Partial<MultipartPart>) {
  const list = parts.value.map((p) => ({ ...p }));
  if (i >= list.length) list.push({ key: '', kind: 'text', value: '', files: [], contentType: null, fileName: null, enabled: true, description: '' });
  Object.assign(list[i], change);
  parts.value = list;
}

async function pickFiles(i: number) {
  try {
    const { files } = await api.pickFiles('Choose files for this part', true);
    if (files.length) updatePart(i, { kind: 'file', files: files.map((f) => ({ path: f.path, name: f.name })) });
  } catch (e) {
    toastError('Could not choose files', e);
  }
}

async function pickBinary() {
  try {
    const { files } = await api.pickFiles('Choose the file to send', false);
    if (files.length) props.body.file = { path: files[0].path, name: files[0].name };
  } catch (e) {
    toastError('Could not choose a file', e);
  }
}

const binaryInfo = ref<{ size?: number; exists: boolean } | null>(null);
async function refreshBinary() {
  if (!props.body.file?.path) {
    binaryInfo.value = null;
    return;
  }
  const { files } = await api.fileInfo([props.body.file.path]);
  binaryInfo.value = files[0] ?? null;
}
void refreshBinary();

const graphql = computed(() => props.body.graphql ?? (props.body.graphql = { query: '', variables: '', operationName: '' }));

defineExpose({ beautify, setMode });
</script>

<template>
  <div class="body-editor">
    <div class="toolbar">
      <span v-if="soap" class="faint small">The SOAP version sets Content-Type and the action for you.</span>
      <Picker v-if="!soap" :model-value="body.mode" :options="modeOptions" aria-label="Body type" class="mode" @update:model-value="setMode" />
      <template v-if="body.mode !== 'none' && !soap">
        <label class="ct">
          <span class="faint">Content-Type</span>
          <input
            class="field mono sm-field"
            :value="body.contentType ?? ''"
            :placeholder="defaultType"
            spellcheck="false"
            aria-label="Content-Type override"
            @input="body.contentType = ($event.target as HTMLInputElement).value || null"
          />
        </label>
      </template>
      <div class="grow" />
      <button v-if="body.mode === 'json' || body.mode === 'xml'" class="link" @click="beautify"><Icon :path="mdiFormatIndentIncrease" :size="14" />Beautify</button>
      <button v-if="body.mode === 'form'" class="link" @click="bulk = !bulk"><Icon :path="bulk ? mdiTableEdit : mdiTextBoxEditOutline" :size="14" />{{ bulk ? 'Table' : 'Bulk edit' }}</button>
      <label v-if="body.mode === 'form'" class="row-label faint small">
        <input type="checkbox" class="check" :checked="body.formSpaceAsPlus !== false" @change="body.formSpaceAsPlus = ($event.target as HTMLInputElement).checked" />
        spaces as +
      </label>
    </div>

    <p v-if="body.mode === 'none'" class="empty-note">This request has no body.</p>

    <div v-else-if="isRaw" class="raw">
      <CodeEditor
        ref="editor"
        v-model="body.text"
        :language="body.mode"
        :variables="variables"
        :wrap="wrap"
        min-height="140px"
        max-height="520px"
        :placeholder="body.mode === 'json' ? JSON_PLACEHOLDER : ''"
        aria-label="Request body"
      />
    </div>

    <KeyValueTable v-else-if="body.mode === 'form'" v-model:rows="body.form" v-model:bulk="bulk" separator="=" key-placeholder="Field" />

    <div v-else-if="body.mode === 'multipart'" class="grid-table parts">
      <div class="grid-row head">
        <span />
        <span class="grid-cell">Key</span>
        <span class="grid-cell">Kind</span>
        <span class="grid-cell">Value</span>
        <span class="grid-cell">Content-Type</span>
        <span />
      </div>
      <div v-for="(p, i) in [...parts, null]" :key="i" class="grid-row" :class="{ off: p && p.enabled === false }">
        <span class="center">
          <input v-if="p" type="checkbox" class="check" :checked="p.enabled !== false" aria-label="Send this part" @change="updatePart(i, { enabled: ($event.target as HTMLInputElement).checked })" />
        </span>
        <span class="grid-cell">
          <input class="cell-input mono" :value="p?.key ?? ''" :placeholder="p ? '' : 'Key'" aria-label="Part name" spellcheck="false" @input="updatePart(i, { key: ($event.target as HTMLInputElement).value })" />
        </span>
        <span class="grid-cell kind">
          <button class="link" @click="updatePart(i, { kind: p?.kind === 'file' ? 'text' : 'file' })">{{ p?.kind === 'file' ? 'File' : 'Text' }}</button>
        </span>
        <span class="grid-cell">
          <template v-if="p?.kind === 'file'">
            <span v-if="p.files.length" class="files">
              <Icon :path="mdiFileOutline" :size="14" class="faint" />
              <span class="fname">{{ p.files.map((f) => f.name || f.path.split(/[\\/]/).pop()).join(', ') }}</span>
            </span>
            <button class="link" @click="pickFiles(i)"><Icon :path="mdiFolderOpenOutline" :size="14" />{{ p.files.length ? 'Change' : 'Choose files' }}</button>
          </template>
          <input v-else class="cell-input mono" :value="p?.value ?? ''" :placeholder="p ? '' : 'Value'" aria-label="Part value" spellcheck="false" @input="updatePart(i, { value: ($event.target as HTMLInputElement).value })" />
        </span>
        <span class="grid-cell">
          <input class="cell-input mono" :value="p?.contentType ?? ''" placeholder="auto" aria-label="Part Content-Type" spellcheck="false" @input="updatePart(i, { contentType: ($event.target as HTMLInputElement).value || null })" />
        </span>
        <span class="center">
          <button v-if="p" class="btn ghost sm icon del" aria-label="Remove part" @click="parts = parts.filter((_, j) => j !== i)"><Icon :path="mdiClose" :size="12" /></button>
        </span>
      </div>
    </div>

    <div v-else-if="body.mode === 'binary'" class="binary">
      <button class="btn" @click="pickBinary().then(refreshBinary)"><Icon :path="mdiPaperclip" :size="15" />{{ body.file?.path ? 'Change file' : 'Choose file' }}</button>
      <span v-if="body.file?.path" class="muted mono">{{ body.file.path }}</span>
      <span v-if="binaryInfo" :class="binaryInfo.exists ? 'faint' : 'danger'">{{ binaryInfo.exists ? formatBytes(binaryInfo.size ?? 0) : 'the file no longer exists' }}</span>
      <span v-if="!body.file?.path" class="faint">The whole file is sent as the body. It is read only when you send.</span>
    </div>

    <div v-else-if="body.mode === 'graphql'" class="graphql">
      <div class="gq">
        <span class="sub">Query</span>
        <CodeEditor v-model="graphql.query" language="text" :variables="variables" :wrap="wrap" min-height="140px" max-height="420px" aria-label="GraphQL query" placeholder="query { … }" />
      </div>
      <div class="gq vars">
        <span class="sub">Variables (JSON)</span>
        <CodeEditor v-model="graphql.variables" language="json" :variables="variables" :wrap="wrap" min-height="140px" max-height="420px" aria-label="GraphQL variables" placeholder="{ }" />
      </div>
    </div>
  </div>
</template>

<style scoped>
.body-editor {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.toolbar {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
/* Picker draws its button outside this component's scope */
:deep(.mode) {
  min-width: 170px;
}
.ct {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: var(--fs-sm);
}
.sm-field {
  width: 260px;
}
.grow {
  flex: 1;
}
.small {
  font-size: var(--fs-sm);
}
.raw,
.gq :deep(.code) {
  border: 1px solid var(--border);
  border-radius: var(--radius);
  background: var(--bg-code);
}
.parts .grid-row {
  grid-template-columns: 28px minmax(0, 1fr) 56px minmax(0, 2fr) minmax(0, 1fr) 28px;
}
.center {
  display: flex;
  align-items: center;
  justify-content: center;
}
.kind .link {
  font-size: inherit;
}
.files {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  margin-right: 10px;
}
.fname {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.del {
  visibility: hidden;
  color: var(--text-3);
}
.grid-row:hover .del {
  visibility: visible;
}
.binary {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.graphql {
  display: grid;
  grid-template-columns: minmax(0, 1.4fr) minmax(0, 1fr);
  gap: 10px;
}
.gq {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.sub {
  color: var(--text-3);
  font-size: var(--fs-sm);
}
</style>
