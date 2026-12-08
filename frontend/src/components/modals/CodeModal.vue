<script setup lang="ts">
// The open request as code for other tools and languages, generated in Java from exactly what would be sent.
import { onMounted, ref, watch } from 'vue';
import { api } from '../../api';
import { active } from '../../stores/editor';
import { toast, toastError } from '../../stores/ui';
import { currentId, ws } from '../../stores/workspace';
import { clone } from '../../util';
import CodeEditor from '../code/CodeEditor.vue';
import Modal from '../ui/Modal.vue';
import Picker from '../ui/Picker.vue';

const emit = defineEmits<{ 'update:open': [open: boolean] }>();
const KEY = 'endpoint-studio.codegen';
const language = ref(localStorage.getItem(KEY) ?? 'curl');
const languages = ref<{ value: string; label: string }[]>([{ value: 'curl', label: 'cURL (bash)' }]);
const code = ref('');
const error = ref('');

async function load() {
  const doc = active.value;
  if (!doc) return;
  try {
    const res = await api.codegen({ workspaceId: currentId(), itemId: doc.itemId, request: clone(doc.spec), environmentId: ws.activeEnvId, language: language.value });
    code.value = res.code;
    languages.value = res.languages.map((l) => ({ value: l.id, label: l.label }));
    error.value = '';
  } catch (e) {
    error.value = e instanceof Error ? e.message : String(e);
  }
}

watch(language, (l) => {
  localStorage.setItem(KEY, l);
  void load();
});
onMounted(load);

async function copy() {
  try {
    await api.writeClipboard(code.value);
    toast('Copied');
  } catch (e) {
    toastError('Could not copy', e);
  }
}
</script>

<template>
  <Modal :open="true" title="Code" width="860px" height="560px" @update:open="(o) => emit('update:open', o)">
    <template #head><Picker v-model="language" :options="languages" small align="end" aria-label="Language" /></template>
    <p v-if="error" class="err danger">{{ error }}</p>
    <CodeEditor v-else :model-value="code" readonly class="code" aria-label="Generated code" />
    <template #footer>
      <span class="faint small">Variables are filled in with the active environment; secret values appear as they are, so share with care.</span>
      <div style="flex: 1" />
      <button class="btn primary" @click="copy">Copy</button>
    </template>
  </Modal>
</template>

<style scoped>
.code {
  flex: 1;
  min-height: 0;
  background: var(--bg-code);
}
.err {
  padding: 16px;
}
.small {
  font-size: var(--fs-sm);
}
</style>
