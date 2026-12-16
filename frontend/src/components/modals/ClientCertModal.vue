<script setup lang="ts">
// Adding or editing a client certificate, in a small dialog over Settings. Mounted only while open, so it starts from the given
// certificate (editing) or empty (adding).
import { mdiCheck, mdiPlus } from '@mdi/js';
import { computed, nextTick, onMounted, reactive, ref } from 'vue';
import { api } from '../../api';
import { toastError } from '../../stores/ui';
import { fileName } from '../../util';
import Icon from '../ui/Icon.vue';
import Modal from '../ui/Modal.vue';
import PasswordInput from '../ui/PasswordInput.vue';

const props = defineProps<{ cert?: { host: string; certFile: string; keyFile?: string | null }; hasPassphrase?: boolean }>();
const emit = defineEmits<{ close: []; save: [cert: { host: string; certFile: string; keyFile: string | null }, passphrase: string] }>();

const editing = !!props.cert;
const cert = reactive({ host: props.cert?.host ?? '', certFile: props.cert?.certFile ?? '', keyFile: props.cert?.keyFile ?? '', passphrase: '' });

const hostInput = ref<HTMLInputElement | null>(null);
const ready = computed(() => !!cert.host.trim() && !!cert.certFile);

onMounted(async () => {
  nextTick(() => hostInput.value?.focus());
  // editing: show the saved passphrase, so it only needs typing again when it changes
  if (editing && props.hasPassphrase) {
    try {
      cert.passphrase = (await api.getSecret(`cert/${props.cert!.host}`)).value;
    } catch (e) {
      toastError('Could not read the saved passphrase', e);
    }
  }
});

async function pick(which: 'certFile' | 'keyFile') {
  try {
    const { files } = await api.pickFiles(which === 'certFile' ? 'Choose the certificate (.p12, .pfx or PEM)' : 'Choose the private key (PEM)', false);
    if (files.length) cert[which] = files[0].path;
  } catch (e) {
    toastError('Could not choose the file', e);
  }
}

function submit() {
  if (ready.value) emit('save', { host: cert.host.trim(), certFile: cert.certFile, keyFile: cert.keyFile || null }, cert.passphrase);
}
</script>

<template>
  <Modal :open="true" :title="editing ? 'Edit client certificate' : 'Add client certificate'" width="460px" layer="dialog" @update:open="(o) => !o && emit('close')">
    <form class="form" @submit.prevent="submit">
      <label class="item">
        <span>Host</span>
        <input ref="hostInput" v-model="cert.host" class="field mono" placeholder="api.example.com or *.example.com" spellcheck="false" />
      </label>
      <div v-for="f in ([['certFile', 'Certificate', '.p12, .pfx or PEM'], ['keyFile', 'Private key', 'only for a PEM certificate']] as const)" :key="f[0]" class="item">
        <span>{{ f[1] }} <span class="faint">{{ f[2] }}</span></span>
        <div class="file">
          <span class="name mono" :class="{ faint: !cert[f[0]] }" :title="cert[f[0]] || undefined">{{ cert[f[0]] ? fileName(cert[f[0]]) : 'No file chosen' }}</span>
          <button v-if="f[0] === 'keyFile' && cert.keyFile" type="button" class="link" @click="cert.keyFile = ''">Clear</button>
          <button type="button" class="btn" :aria-label="`Choose the ${f[1].toLowerCase()}`" @click="pick(f[0])">Browse…</button>
        </div>
      </div>
      <div class="item">
        <span>Passphrase <span class="faint">if any, kept in the OS keystore</span></span>
        <PasswordInput v-model="cert.passphrase" class="field mono" aria-label="Passphrase" />
      </div>
      <div class="actions">
        <button type="button" class="btn" @click="emit('close')">Cancel</button>
        <button type="submit" class="btn primary" :disabled="!ready"><Icon :path="editing ? mdiCheck : mdiPlus" :size="14" />{{ editing ? 'Save changes' : 'Add certificate' }}</button>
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
.name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 4px;
}
</style>
