<script setup lang="ts">
import Check from '../ui/Check.vue';
// The SOAP parts of a request: the action, and WS-Security (UsernameToken, Timestamp).
import type { RequestSpec } from '../../api';
import PasswordInput from '../ui/PasswordInput.vue';
import Picker from '../ui/Picker.vue';

const props = defineProps<{ spec: RequestSpec; part: 'action' | 'security' }>();

function ws() {
  if (!props.spec.wsSecurity) {
    props.spec.wsSecurity = { type: 'none', username: '', password: '', digest: true, nonce: true, created: true, timestampTtl: 0, mustUnderstand: true };
  }
  return props.spec.wsSecurity;
}
</script>

<template>
  <div v-if="part === 'action' && spec.soap" class="soap">
    <div class="row">
      <span class="label">{{ spec.soap.version === '1.2' ? 'Action' : 'SOAPAction' }}</span>
      <div class="col">
        <input v-model="spec.soap.action" class="field mono" placeholder="urn:example/Operation" spellcheck="false" aria-label="SOAP action" />
        <span class="hint">
          {{ spec.soap.version === '1.2' ? 'Sent as the action parameter of Content-Type: application/soap+xml.' : 'Sent as the SOAPAction header (quoted); Content-Type is text/xml.' }}
        </span>
      </div>
    </div>
    <div v-if="spec.soap.operation" class="row">
      <span class="label">Operation</span>
      <span class="muted">{{ spec.soap.service }} › {{ spec.soap.port }} › <b>{{ spec.soap.operation }}</b></span>
    </div>
  </div>
  <div v-else-if="part === 'security'" class="soap">
    <div class="row">
      <span class="label">Type</span>
      <Picker
        :model-value="ws().type"
        :options="[{ value: 'none', label: 'None' }, { value: 'usernameToken', label: 'UsernameToken' }]"
        @update:model-value="(v) => (ws().type = v as 'none' | 'usernameToken')"
      />
    </div>
    <template v-if="ws().type === 'usernameToken'">
      <div class="row"><span class="label">Username</span><input v-model="ws().username" class="field mono" spellcheck="false" aria-label="Username" /></div>
      <div class="row">
        <span class="label">Password</span>
        <PasswordInput v-model="ws().password" class="field mono" aria-label="Password" />
      </div>
      <div class="row">
        <span class="label">Password type</span>
        <Picker
          :model-value="ws().digest ? 'digest' : 'text'"
          :options="[{ value: 'digest', label: 'PasswordDigest (nonce + created)' }, { value: 'text', label: 'PasswordText' }]"
          @update:model-value="(v) => (ws().digest = v === 'digest')"
        />
      </div>
    </template>
    <div class="row">
      <span class="label">Timestamp</span>
      <div class="inline">
        <input class="field mono num" type="number" min="0" :value="ws().timestampTtl ?? 0" aria-label="Timestamp lifetime in seconds"
               @input="ws().timestampTtl = Number(($event.target as HTMLInputElement).value) || 0" />
        <span class="faint">seconds valid (0 = no Timestamp)</span>
      </div>
    </div>
    <div class="row">
      <span class="label">mustUnderstand</span>
      <label class="row-label"><Check v-model="ws().mustUnderstand" /> Mark the Security header as mustUnderstand</label>
    </div>
  </div>
</template>

<style scoped>
.soap {
  display: flex;
  flex-direction: column;
  gap: 8px;
  max-width: 720px;
}
.row {
  display: grid;
  grid-template-columns: 170px minmax(0, 1fr);
  gap: 12px;
  align-items: center;
}
.row :deep(.btn.picker) {
  width: 300px;
}
.label {
  color: var(--text-2);
}
.col {
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.hint {
  color: var(--text-3);
  font-size: var(--fs-sm);
}
.inline {
  display: flex;
  align-items: center;
  gap: 8px;
}
.num {
  width: 100px;
}
</style>
