<script setup lang="ts">
// Rows of key, value and description with an on/off checkbox (query parameters, headers, form fields, variables). A blank row at the
// end takes new entries. "Bulk edit" switches to one "key: value" per line (lines starting with // are disabled rows).
import { mdiClose } from '@mdi/js';
import { computed, ref, watch } from 'vue';
import type { KeyValue } from '../../api';
import Combobox from '../ui/Combobox.vue';
import Icon from '../ui/Icon.vue';

const props = withDefaults(
  defineProps<{
    rows: KeyValue[];
    keyPlaceholder?: string;
    valuePlaceholder?: string;
    fixedKeys?: boolean;
    noToggle?: boolean;
    separator?: ':' | '=';
    suggestions?: string[];
    bulk?: boolean;
  }>(),
  { keyPlaceholder: 'Key', valuePlaceholder: 'Value', fixedKeys: false, noToggle: false, separator: ':', suggestions: () => [], bulk: false },
);
const emit = defineEmits<{ 'update:rows': [rows: KeyValue[]]; 'update:bulk': [bulk: boolean] }>();

const display = computed(() => (props.fixedKeys ? props.rows : [...props.rows, { key: '', value: '', enabled: true, description: '' }]));

function update(index: number, field: keyof KeyValue, value: string | boolean) {
  const rows = props.rows.map((r) => ({ ...r }));
  if (index >= rows.length) rows.push({ key: '', value: '', enabled: true, description: '' });
  (rows[index] as Record<string, unknown>)[field] = value;
  emit('update:rows', rows);
}

function remove(index: number) {
  emit('update:rows', props.rows.filter((_, i) => i !== index));
}

// ---- bulk edit
const bulkText = ref('');
watch(
  () => props.bulk,
  (on) => {
    if (on) bulkText.value = toBulk(props.rows);
  },
  { immediate: true },
);

function toBulk(rows: KeyValue[]): string {
  return rows.map((r) => `${r.enabled === false ? '//' : ''}${r.key}${props.separator}${props.separator === ':' ? ' ' : ''}${r.value}`).join('\n');
}

function fromBulk(text: string) {
  const rows: KeyValue[] = [];
  for (const raw of text.split('\n')) {
    if (!raw.trim()) continue;
    const disabled = raw.trimStart().startsWith('//');
    const line = disabled ? raw.trimStart().slice(2) : raw;
    const at = line.indexOf(props.separator);
    const key = (at < 0 ? line : line.slice(0, at)).trim();
    const value = at < 0 ? '' : line.slice(at + 1).replace(/^ /, '');
    const old = props.rows.find((r) => r.key === key);
    rows.push({ key, value, enabled: !disabled, description: old?.description ?? '' });
  }
  emit('update:rows', rows);
}
</script>

<template>
  <div v-if="bulk" class="bulk">
    <textarea
      v-model="bulkText"
      class="field mono"
      rows="6"
      spellcheck="false"
      :placeholder="`key${separator}${separator === ':' ? ' ' : ''}value — one per line, // turns a line off`"
      @input="fromBulk(bulkText)"
    />
  </div>
  <div v-else class="grid-table kv" :class="{ 'no-toggle': noToggle }">
    <div class="grid-row head">
      <span v-if="!noToggle" />
      <span class="grid-cell">{{ keyPlaceholder }}</span>
      <span class="grid-cell">{{ valuePlaceholder }}</span>
      <span class="grid-cell">Description</span>
      <span />
    </div>
    <div v-for="(row, i) in display" :key="i" class="grid-row" :class="{ off: row.enabled === false, blank: i >= rows.length }">
      <span v-if="!noToggle" class="toggle-cell">
        <input
          v-if="i < rows.length"
          type="checkbox"
          class="check"
          :checked="row.enabled !== false"
          :aria-label="`Send ${row.key || 'this row'}`"
          @change="update(i, 'enabled', ($event.target as HTMLInputElement).checked)"
        />
      </span>
      <span class="grid-cell">
        <Combobox
          v-if="suggestions.length && !fixedKeys"
          :model-value="row.key"
          :options="suggestions"
          input-class="cell-input mono"
          :placeholder="i >= rows.length ? keyPlaceholder : ''"
          :aria-label="keyPlaceholder"
          @update:model-value="(v) => update(i, 'key', v)"
        />
        <input
          v-else
          class="cell-input mono"
          :value="row.key"
          :placeholder="i >= rows.length ? keyPlaceholder : ''"
          :readonly="fixedKeys"
          spellcheck="false"
          :aria-label="keyPlaceholder"
          @input="update(i, 'key', ($event.target as HTMLInputElement).value)"
        />
      </span>
      <span class="grid-cell">
        <input
          class="cell-input mono"
          :value="row.value"
          :placeholder="i >= rows.length ? valuePlaceholder : ''"
          spellcheck="false"
          :aria-label="valuePlaceholder"
          @input="update(i, 'value', ($event.target as HTMLInputElement).value)"
        />
      </span>
      <span class="grid-cell">
        <input
          class="cell-input"
          :value="row.description ?? ''"
          spellcheck="false"
          aria-label="Description"
          @input="update(i, 'description', ($event.target as HTMLInputElement).value)"
        />
      </span>
      <span class="del-cell">
        <button v-if="i < rows.length && !fixedKeys" class="btn ghost sm icon del" aria-label="Remove row" @click="remove(i)">
          <Icon :path="mdiClose" :size="12" />
        </button>
      </span>
    </div>
  </div>
</template>

<style scoped>
.kv .grid-row {
  grid-template-columns: 28px minmax(0, 1fr) minmax(0, 1.4fr) minmax(0, 1.1fr) 28px;
}
.kv.no-toggle .grid-row {
  grid-template-columns: minmax(0, 1fr) minmax(0, 1.4fr) minmax(0, 1.1fr) 28px;
}
.toggle-cell,
.del-cell {
  display: flex;
  align-items: center;
  justify-content: center;
}
.del {
  visibility: hidden;
  color: var(--text-3);
}
.grid-row:hover .del,
.grid-row:focus-within .del {
  visibility: visible;
}
.grid-row.off .cell-input {
  color: var(--text-3);
}
.bulk textarea {
  width: 100%;
  font-size: calc(var(--fs) - 0.5px);
}
</style>
