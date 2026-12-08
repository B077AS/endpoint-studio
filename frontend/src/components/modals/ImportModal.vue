<script setup lang="ts">
// Import: paste or pick a file. The format is recognised (Endpoint Studio, Postman, Insomnia, OpenAPI/Swagger, HAR, WSDL, cURL).
// A cURL command pasted into the URL bar arrives here too and replaces that request.
import { onMounted, ref } from 'vue';
import { api } from '../../api';
import { normalizeRequest } from '../../model';
import { editor, newScratch, openItem } from '../../stores/editor';
import { reloadTree, toggle } from '../../stores/tree';
import { toast, toastError } from '../../stores/ui';
import { currentId, loadEnvironments } from '../../stores/workspace';
import Modal from '../ui/Modal.vue';

const props = defineProps<{ arg: unknown }>();
const emit = defineEmits<{ 'update:open': [open: boolean] }>();

const text = ref('');
const url = ref('');
const busy = ref(false);
const target = ref<string | null>(null);

onMounted(() => {
  const a = props.arg as { kind?: string; text?: string; target?: string } | null;
  if (a?.kind === 'curl' && a.text) {
    text.value = a.text;
    target.value = a.target ?? null;
    void run();
  }
});

async function run(fromUrl = false) {
  busy.value = true;
  try {
    const res = await api.importData({ workspaceId: currentId(), text: fromUrl ? null : text.value, url: fromUrl ? url.value.trim() : null, path: null });
    await finish(res);
  } catch (e) {
    toastError('Could not import', e);
  } finally {
    busy.value = false;
  }
}

async function pick() {
  const { files } = await api.pickFiles('Choose a file to import', false);
  if (!files.length) return;
  busy.value = true;
  try {
    await finish(await api.importData({ workspaceId: currentId(), text: null, url: null, path: files[0].path }));
  } catch (e) {
    toastError('Could not import', e);
  } finally {
    busy.value = false;
  }
}

async function finish(res: Awaited<ReturnType<typeof api.importData>>) {
  if (res.request) {
    // a single request (cURL): replace the request it was pasted into, or open a new one
    const doc = editor.open.find((d) => d.key === target.value);
    if (doc) {
      const keepName = doc.name;
      doc.spec = normalizeRequest(res.request);
      doc.name = keepName;
    } else {
      newScratch(normalizeRequest(res.request), res.name ?? 'Imported request');
    }
    toast('Imported', res.summary);
    emit('update:open', false);
    return;
  }
  await reloadTree();
  await loadEnvironments();
  if (res.collectionId) {
    toggle(res.collectionId, true);
    if (res.firstRequestId) await openItem(res.firstRequestId);
  }
  toast('Imported', res.summary);
  for (const w of res.warnings ?? []) toast('Note', w, true);
  emit('update:open', false);
}
</script>

<template>
  <Modal :open="true" title="Import" width="760px" @update:open="(o) => emit('update:open', o)">
    <div class="wrap">
      <p class="muted">
        Endpoint Studio export, Postman collection or environment (v2.0, v2.1), Insomnia export (JSON or YAML), OpenAPI 3 / Swagger 2 (JSON or YAML),
        WSDL, HAR, or a cURL command. The format is recognised automatically.
      </p>
      <div class="row">
        <button class="btn" :disabled="busy" @click="pick">Choose a file…</button>
        <span class="faint">or</span>
        <input v-model="url" class="field mono" placeholder="https://example.com/openapi.json or …?wsdl" aria-label="Import from URL" @keydown.enter="run(true)" />
        <button class="btn" :disabled="busy || !url.trim()" @click="run(true)">Fetch</button>
      </div>
      <textarea v-model="text" class="field mono paste" rows="12" placeholder="…or paste here: JSON, YAML, XML or curl …" spellcheck="false" />
    </div>
    <template #footer>
      <span v-if="busy" class="faint">Importing…</span>
      <div style="flex: 1" />
      <button class="btn" @click="emit('update:open', false)">Cancel</button>
      <button class="btn primary" :disabled="busy || !text.trim()" @click="run(false)">Import</button>
    </template>
  </Modal>
</template>

<style scoped>
.wrap {
  padding: 16px 20px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.wrap p {
  margin: 0;
  line-height: 1.5;
}
.row {
  display: flex;
  align-items: center;
  gap: 10px;
}
.row .field {
  flex: 1;
}
.paste {
  width: 100%;
  font-size: var(--fs-sm);
}
</style>
