<script setup lang="ts">
// Adding or editing a client certificate, in a small dialog over Settings. Mounted only while open, so it starts from the given
// certificate (editing) or empty (adding).
import { mdiAlertCircleOutline, mdiCheck, mdiPlus } from '@mdi/js';
import { computed, onMounted, reactive, ref, watch } from 'vue';
import { api } from '../../api';
import { toast, toastError } from '../../stores/ui';
import { fileName } from '../../util';
import Icon from '../ui/Icon.vue';
import Modal from '../ui/Modal.vue';
import PasswordInput from '../ui/PasswordInput.vue';

const props = defineProps<{ cert?: { host: string; certFile: string; keyFile?: string | null; name?: string | null }; taken: string[] }>();
const emit = defineEmits<{ close: []; save: [cert: { host: string; certFile: string; keyFile: string | null; name: string | null }, passphrase: string] }>();

const editing = !!props.cert;
const cert = reactive({ name: props.cert?.name ?? '', host: props.cert?.host ?? '', certFile: props.cert?.certFile ?? '', keyFile: props.cert?.keyFile ?? '', passphrase: '' });

// until the saved passphrase is read, saving would take the empty field for a removed passphrase
const loading = ref(editing);
// passphrases are kept by host, so two certificates cannot share one
const duplicate = computed(() => props.taken.includes(cert.host.trim()));
const ready = computed(() => !!cert.host.trim() && !!cert.certFile && !duplicate.value && !loading.value);

const testing = ref(false);
// shown on the button itself, and the reason for a failure in a toast, so the dialog keeps its size
const result = ref<boolean | null>(null);
// a result only holds for what was tested
watch(
  () => [cert.certFile, cert.keyFile, cert.passphrase],
  () => (result.value = null),
);

async function test() {
  const tested = [cert.certFile, cert.keyFile, cert.passphrase] as const;
  testing.value = true;
  try {
    const r = await api.testCert(tested[0], tested[1] || null, tested[2]);
    if (tested[0] === cert.certFile && tested[1] === cert.keyFile && tested[2] === cert.passphrase) {
      result.value = r.ok;
      if (!r.ok) toast('The certificate could not be opened', r.message, true);
    }
  } catch (e) {
    toastError('Could not test the certificate', e);
  } finally {
    testing.value = false;
  }
}

onMounted(async () => {
  // editing: show the saved passphrase, so it only needs typing again when it changes
  if (editing) {
    try {
      cert.passphrase = (await api.getSecret(`cert/${props.cert!.host}`)).value;
      loading.value = false;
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
  if (ready.value) emit('save', { host: cert.host.trim(), certFile: cert.certFile, keyFile: cert.keyFile || null, name: cert.name.trim() || null }, cert.passphrase);
}
</script>

<template>
  <Modal :open="true" :title="editing ? 'Edit client certificate' : 'Add client certificate'" width="460px" layer="dialog" @update:open="(o) => !o && emit('close')">
    <form class="form" @submit.prevent="submit">
      <label class="item">
        <span>Name <span class="faint">optional</span></span>
        <input v-model="cert.name" class="field" placeholder="Staging gateway" spellcheck="false" />
      </label>
      <label class="item">
        <span>Host <span v-if="duplicate" class="bad" role="alert">already has a certificate</span></span>
        <input v-model="cert.host" class="field mono" placeholder="api.example.com or *.example.com" spellcheck="false" />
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
        <div class="file">
          <PasswordInput v-model="cert.passphrase" class="field mono" aria-label="Passphrase" />
          <button type="button" class="btn" :class="{ good: result === true, bad: result === false }" :disabled="!cert.certFile || testing" title="Try to open the certificate with this passphrase" @click="test">
            <Icon v-if="result !== null" :path="result ? mdiCheck : mdiAlertCircleOutline" :size="14" />{{ testing ? 'Testing…' : result === null ? 'Test' : result ? 'Works' : 'Failed' }}
          </button>
        </div>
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
/* PasswordInput's own wrapper: class on the component goes to its input */
.file :deep(.pw) {
  flex: 1;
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
.good {
  color: var(--ok);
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
