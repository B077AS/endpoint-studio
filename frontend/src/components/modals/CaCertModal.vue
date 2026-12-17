<script setup lang="ts">
// Adding or editing a trusted certificate authority, in the same kind of dialog as a client certificate. Mounted only while open.
import { mdiCheck, mdiPlus } from '@mdi/js';
import { computed, reactive } from 'vue';
import { api } from '../../api';
import { toastError } from '../../stores/ui';
import { fileName } from '../../util';
import Icon from '../ui/Icon.vue';
import Modal from '../ui/Modal.vue';

const props = defineProps<{ ca?: { name: string; file: string }; taken: string[] }>();
const emit = defineEmits<{ close: []; save: [ca: { name: string; file: string }] }>();

const editing = !!props.ca;
const ca = reactive({ name: props.ca?.name ?? '', file: props.ca?.file ?? '' });

const duplicate = computed(() => props.taken.includes(ca.file));
const ready = computed(() => !!ca.file && !duplicate.value);

async function pick() {
  try {
    const { files } = await api.pickFiles('Choose a CA certificate (PEM)', false);
    if (files.length) ca.file = files[0].path;
  } catch (e) {
    toastError('Could not choose the file', e);
  }
}

function submit() {
  if (ready.value) emit('save', { name: ca.name.trim(), file: ca.file });
}
</script>

<template>
  <Modal :open="true" :title="editing ? 'Edit certificate authority' : 'Add certificate authority'" width="460px" layer="dialog" @update:open="(o) => !o && emit('close')">
    <form class="form" @submit.prevent="submit">
      <label class="item">
        <span>Name <span class="faint">optional</span></span>
        <input v-model="ca.name" class="field" placeholder="Company root" spellcheck="false" />
      </label>
      <div class="item">
        <span>Certificate <span class="faint">PEM</span> <span v-if="duplicate" class="bad" role="alert">already added</span></span>
        <div class="file">
          <span class="name mono" :class="{ faint: !ca.file }" :title="ca.file || undefined">{{ ca.file ? fileName(ca.file) : 'No file chosen' }}</span>
          <button type="button" class="btn" aria-label="Choose the certificate" @click="pick">Browse…</button>
        </div>
      </div>
      <div class="actions">
        <button type="button" class="btn" @click="emit('close')">Cancel</button>
        <button type="submit" class="btn primary" :disabled="!ready"><Icon :path="editing ? mdiCheck : mdiPlus" :size="14" />{{ editing ? 'Save changes' : 'Add authority' }}</button>
      </div>
    </form>
  </Modal>
</template>

<style scoped>
.form {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 14px 16px 16px;
}
.item {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.item > span {
  font-size: var(--fs-sm);
  color: var(--text-2);
}
.file {
  display: flex;
  align-items: center;
  gap: 8px;
}
.file > .btn {
  flex: none;
  justify-content: center;
  width: 92px;
}
.name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.bad {
  color: var(--danger);
}
.actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  /* a footer like the other dialogs: it stays inside the form, so the divider reaches over its padding */
  margin: 4px -16px -16px;
  padding: 10px 16px;
  border-top: 1px solid var(--border);
}
</style>
