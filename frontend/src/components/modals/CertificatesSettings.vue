<script setup lang="ts">
// Settings → Certificates: a table of trusted CA files and a table of client certificates.
import { mdiClose, mdiPencilOutline, mdiPlus } from '@mdi/js';
import { reactive, ref, watch } from 'vue';
import { api, type Settings } from '../../api';
import { toastError } from '../../stores/ui';
import { fileName } from '../../util';
import Icon from '../ui/Icon.vue';
import CaCertModal from './CaCertModal.vue';
import ClientCertModal from './ClientCertModal.vue';

const props = defineProps<{ certificates: Settings['certificates'] }>();
const adding = ref(false);
// index of the client certificate being edited, or null
const editing = ref<number | null>(null);
// the same two for the certificate authorities
const addingCa = ref(false);
const editingCa = ref<number | null>(null);
// which hosts have a passphrase in the keystore
const saved = reactive<Record<string, boolean>>({});

watch(
  () => props.certificates.clients.map((c) => c.host),
  async (hosts) => {
    for (const host of hosts) if (!(host in saved)) saved[host] = (await api.hasSecret(`cert/${host}`).catch(() => ({ has: false }))).has;
  },
  { immediate: true },
);

function saveCa({ name, file }: { name: string; file: string }) {
  const { caFiles, caNames } = props.certificates;
  if (editingCa.value === null) caFiles.push(file);
  else {
    delete caNames[caFiles[editingCa.value]];
    caFiles[editingCa.value] = file;
  }
  if (name) caNames[file] = name;
  addingCa.value = false;
  editingCa.value = null;
}

function removeCa(index: number) {
  const [removed] = props.certificates.caFiles.splice(index, 1);
  delete props.certificates.caNames[removed];
}

function folder(path: string): string {
  return path.slice(0, Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\')));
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
      <button class="btn" @click="addingCa = true"><Icon :path="mdiPlus" :size="14" />Add authority…</button>
    </header>
    <div class="table cas">
      <div class="tr head"><span>Name</span><span>File</span><span>Folder</span><span /></div>
      <div v-for="(f, i) in certificates.caFiles" :key="f" class="tr">
        <span class="cut" :class="{ faint: !certificates.caNames[f] }" :title="certificates.caNames[f] || undefined">{{ certificates.caNames[f] || '—' }}</span>
        <span class="mono cut" :title="f">{{ fileName(f) }}</span>
        <span class="mono cut faint" :title="f">{{ folder(f) }}</span>
        <span class="actions">
          <button class="btn ghost sm icon" :aria-label="`Edit ${certificates.caNames[f] || fileName(f)}`" title="Edit" @click="editingCa = i"><Icon :path="mdiPencilOutline" :size="12" /></button>
          <button class="btn ghost sm icon" :aria-label="`Remove ${certificates.caNames[f] || fileName(f)}`" title="Remove" @click="removeCa(i)"><Icon :path="mdiClose" :size="12" /></button>
        </span>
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
      <div class="tr head"><span>Name</span><span>Host</span><span>Certificate and key</span><span>Passphrase</span><span /></div>
      <div v-for="(c, i) in certificates.clients" :key="i" class="tr">
        <span class="cut" :class="{ faint: !c.name }" :title="c.name || undefined">{{ c.name || '—' }}</span>
        <span class="mono cut" :title="c.host">{{ c.host }}</span>
        <span class="mono cut muted" :title="c.keyFile ? `${c.certFile}\n${c.keyFile}` : c.certFile">{{ fileName(c.certFile) }}{{ c.keyFile ? ' + ' + fileName(c.keyFile) : '' }}</span>
        <span class="faint">{{ saved[c.host] ? 'Saved' : 'None' }}</span>
        <span class="actions">
          <button class="btn ghost sm icon" :aria-label="`Edit ${c.name || c.host}`" title="Edit" @click="editing = i"><Icon :path="mdiPencilOutline" :size="12" /></button>
          <button class="btn ghost sm icon" :aria-label="`Remove ${c.name || c.host}`" title="Remove" @click="removeClient(i)"><Icon :path="mdiClose" :size="12" /></button>
        </span>
      </div>
      <div v-if="!certificates.clients.length" class="none">No client certificates.</div>
    </div>
  </section>

  <CaCertModal v-if="addingCa" :taken="certificates.caFiles" @close="addingCa = false" @save="saveCa" />
  <CaCertModal
    v-else-if="editingCa !== null && certificates.caFiles[editingCa]"
    :ca="{ name: certificates.caNames[certificates.caFiles[editingCa]] ?? '', file: certificates.caFiles[editingCa] }"
    :taken="certificates.caFiles.filter((_, i) => i !== editingCa)"
    @close="editingCa = null"
    @save="saveCa"
  />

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
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr) minmax(0, 1.3fr) 52px;
}
.clients .tr {
  grid-template-columns: minmax(0, 1fr) minmax(0, 1.2fr) minmax(0, 1.2fr) 80px 52px;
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
/* the same height as one row, so adding the first row or removing the last does not move the table */
.none {
  display: flex;
  align-items: center;
  min-height: 36px;
  padding: 0 12px;
  color: var(--text-3);
  font-size: var(--fs-sm);
}
</style>
