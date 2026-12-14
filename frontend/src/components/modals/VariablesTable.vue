<script setup lang="ts">
// Variables of an environment, a collection or the globals. A secret variable is kept in the OS keystore and masked here until shown.
import { mdiClose, mdiEyeOffOutline, mdiEyeOutline } from '@mdi/js';
import { computed, reactive } from 'vue';
import type { Variable } from '../../api';
import Icon from '../ui/Icon.vue';

const props = defineProps<{ variables: Variable[] }>();
const emit = defineEmits<{ 'update:variables': [v: Variable[]] }>();
const shown = reactive<Record<number, boolean>>({});

const rows = computed(() => [...props.variables, { key: '', value: '', enabled: true, secret: false, description: '' }]);

function update(i: number, change: Partial<Variable>) {
  const list = props.variables.map((v) => ({ ...v }));
  if (i >= list.length) list.push({ key: '', value: '', enabled: true, secret: false, description: '' });
  Object.assign(list[i], change);
  emit('update:variables', list);
}
</script>

<template>
  <div class="grid-table vars">
    <div class="grid-row head">
      <span />
      <span class="grid-cell">Variable</span>
      <span class="grid-cell">Value</span>
      <span class="grid-cell">Type</span>
      <span class="grid-cell">Description</span>
      <span />
    </div>
    <div v-for="(v, i) in rows" :key="i" class="grid-row" :class="{ off: v.enabled === false }">
      <span class="center">
        <input v-if="i < variables.length" type="checkbox" class="check" :checked="v.enabled !== false" aria-label="Use this variable"
               @change="update(i, { enabled: ($event.target as HTMLInputElement).checked })" />
      </span>
      <span class="grid-cell">
        <input class="cell-input mono" :value="v.key" :placeholder="i >= variables.length ? 'Add variable' : ''" spellcheck="false" aria-label="Variable name"
               @input="update(i, { key: ($event.target as HTMLInputElement).value })" />
      </span>
      <span class="grid-cell">
        <input class="cell-input mono" :type="v.secret && !shown[i] ? 'password' : 'text'" :value="v.value" spellcheck="false" aria-label="Value"
               autocomplete="off" @input="update(i, { value: ($event.target as HTMLInputElement).value })" />
        <button v-if="v.secret" class="btn ghost sm icon" @mousedown.prevent :aria-label="shown[i] ? 'Hide' : 'Show'" @click="shown[i] = !shown[i]">
          <Icon :path="shown[i] ? mdiEyeOffOutline : mdiEyeOutline" :size="13" />
        </button>
      </span>
      <span class="grid-cell">
        <button v-if="i < variables.length" class="link" :title="v.secret ? 'Kept in the OS keystore, never exported' : 'Stored with the workspace'"
                @click="update(i, { secret: !v.secret })">{{ v.secret ? 'Secret' : 'Text' }}</button>
      </span>
      <span class="grid-cell">
        <input class="cell-input" :value="v.description ?? ''" spellcheck="false" aria-label="Description"
               @input="update(i, { description: ($event.target as HTMLInputElement).value })" />
      </span>
      <span class="center del-cell">
        <button v-if="i < variables.length" class="btn ghost sm icon del" aria-label="Remove" @click="emit('update:variables', variables.filter((_, j) => j !== i))">
          <Icon :path="mdiClose" :size="12" />
        </button>
      </span>
    </div>
  </div>
</template>

<style scoped>
.vars .grid-row {
  grid-template-columns: 28px minmax(0, 1fr) minmax(0, 1.5fr) 72px minmax(0, 1.1fr) 28px;
}
.del-cell {
  border-left: 1px solid var(--border);
}
.del {
  visibility: hidden;
  color: var(--text-3);
}
.grid-row:hover .del,
.grid-row:focus-within .del {
  visibility: visible;
}
.center {
  display: flex;
  align-items: center;
  justify-content: center;
}
.link {
  font-size: inherit;
}
</style>
