<script setup lang="ts">
// Settings → Certificates: a table of trusted CA files and a table of client certificates.
import { mdiClose, mdiFileCertificateOutline, mdiPencilOutline, mdiPlus } from '@mdi/js';
import { reactive, ref, watch } from 'vue';
import { api, type Settings } from '../../api';
import { toastError } from '../../stores/ui';
import { fileName } from '../../util';
import Icon from '../ui/Icon.vue';
import ClientCertModal from './ClientCertModal.vue';

const props = defineProps<{ certificates: Settings['certificates'] }>();
const adding = ref(false);
// index of the client certificate being edited, or null
const editing = ref<number | null>(null);
// which hosts have a passphrase in the keystore
const saved = reactive<Record<string, boolean>>({});

watch(
  () => props.certificates.clients.map((c) => c.host),
  async (hosts) => {
    for (const host of hosts) if (!(host in saved)) saved[host] = (await api.hasSecret(`cert/${host}`).catch(() => ({ has: false }))).has;
  },
  { immediate: true },
);

function folder(path: string): string {
  return path.slice(0, Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\')));
}

async function addCaFiles() {
  try {
    const { files } = await api.pickFiles('Choose CA certificates (PEM)', true);
    for (const f of files) if (!props.certificates.caFiles.includes(f.path)) props.certificates.caFiles.push(f.path);
  } catch (e) {
    toastError('Could not choose the files', e);
  }
}

// forgets the passphrase of a host that no certificate uses any more, so it is not picked up again later
async function forget(host: string) {
  if (props.certificates.clients.some((c) => c.host === host)) return;
  await api.setSecret(`cert/${host}`, '');
  delete saved[host];
}

async function removeClient(index: number) {
  const [removed] = props.certificates.clients.splice(index, 1);
  try {
    await forget(removed.host);
  } catch (e) {
    toastError('Could not remove the passphrase', e);
  }
}

async function saveClient(cert: Settings['certificates']['clients'][number], passphrase: string) {
  const previous = editing.value === null ? null : props.certificates.clients[editing.value].host;
  try {
    // an empty passphrase removes the saved one
    await api.setSecret(`cert/${cert.host}`, passphrase);
    saved[cert.host] = !!passphrase;
    if (editing.value === null) props.certificates.clients.push(cert);
    else props.certificates.clients[editing.value] = cert;
    adding.value = false;
    editing.value = null;
    if (previous !== null && previous !== cert.host) await forget(previous);
  } catch (e) {
    toastError('Could not save the passphrase', e);
  }
}
</script>

<template>
  <section>
    <header>
      <div><h3>Trusted certificate authorities</h3><p>Trusted on top of Java's own list, for company or self-signed servers.</p></div>
      <button class="btn" @click="addCaFiles"><Icon :path="mdiFileCertificateOutline" :size="14" />Add PEM files…</button>
    </header>
    <div class="table cas">
      <div class="tr head"><span>File</span><span>Folder</span><span /></div>
      <div v-for="(f, i) in certificates.caFiles" :key="f" class="tr">
        <span class="mono cut" :title="f">{{ fileName(f) }}</span>
        <span class="mono cut faint" :title="f">{{ folder(f) }}</span>
        <button class="btn ghost sm icon" :aria-label="`Remove ${fileName(f)}`" @click="certificates.caFiles.splice(i, 1)"><Icon :path="mdiClose" :size="12" /></button>
      </div>
      <div v-if="!certificates.caFiles.length" class="none">No extra authorities.</div>
    </div>
  </section>

  <section>
    <header>
      <div><h3>Client certificates</h3><p>Sent to hosts that ask for one (mutual TLS).</p></div>
      <button class="btn" @click="adding = true"><Icon :path="mdiPlus" :size="14" />Add certificate…</button>
    </header>
    <div class="table clients">
      <div class="tr head"><span>Host</span><span>Certificate and key</span><span>Passphrase</span><span /></div>
      <div v-for="(c, i) in certificates.clients" :key="i" class="tr">
        <span class="mono cut" :title="c.host">{{ c.host }}</span>
        <span class="mono cut muted" :title="c.keyFile ? `${c.certFile}\n${c.keyFile}` : c.certFile">{{ fileName(c.certFile) }}{{ c.keyFile ? ' + ' + fileName(c.keyFile) : '' }}</span>
        <span class="faint">{{ saved[c.host] ? 'Saved' : 'None' }}</span>
        <span class="actions">
          <button class="btn ghost sm icon" :aria-label="`Edit ${c.host}`" title="Edit" @click="editing = i"><Icon :path="mdiPencilOutline" :size="12" /></button>
          <button class="btn ghost sm icon" :aria-label="`Remove ${c.host}`" title="Remove" @click="removeClient(i)"><Icon :path="mdiClose" :size="12" /></button>
        </span>
      </div>
      <div v-if="!certificates.clients.length" class="none">No client certificates.</div>
    </div>
  </section>

  <ClientCertModal v-if="adding" :taken="certificates.clients.map((c) => c.host)" @close="adding = false" @save="saveClient" />
  <ClientCertModal
    v-else-if="editing !== null && certificates.clients[editing]"
    :cert="certificates.clients[editing]"
    :taken="certificates.clients.filter((_, i) => i !== editing).map((c) => c.host)"
    @close="editing = null"
    @save="saveClient"
  />
</template>

<style scoped>
section {
  padding-top: 16px;
}
section + section {
  padding-top: 24px;
}
header {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 8px;
}
h3 {
  margin: 0 0 3px;
  font-size: var(--fs);
  font-weight: 600;
}
p {
  margin: 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
}
.table {
  border: 1px solid var(--border);
  border-radius: var(--radius);
}
.tr {
  display: grid;
  gap: 10px;
  align-items: center;
  min-height: 36px;
  padding: 0 6px 0 12px;
}
.tr + .tr,
.tr + .none {
  border-top: 1px solid var(--border);
}
.cas .tr {
  grid-template-columns: minmax(0, 1fr) minmax(0, 1.6fr) 24px;
}
.clients .tr {
  grid-template-columns: minmax(0, 1.3fr) minmax(0, 1.4fr) 80px 52px;
}
.tr.head {
  min-height: 28px;
  background: var(--bg-subtle);
  color: var(--text-3);
  font-size: var(--fs-sm);
}
.actions {
  display: flex;
  gap: 2px;
}
.cut {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.none {
  padding: 10px 12px;
  color: var(--text-3);
  font-size: var(--fs-sm);
}
</style>
