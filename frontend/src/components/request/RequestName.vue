<script setup lang="ts">
// The request's name at the end of the breadcrumbs, renamed in place: the pencil (shown on hover) or a double click opens a field.
// Enter, the tick or leaving the field saves; Esc or the cross cancels.
import { mdiCheck, mdiClose, mdiPencilOutline } from '@mdi/js';
import { nextTick, ref } from 'vue';
import { renameOpen, type OpenDoc } from '../../stores/editor';
import Icon from '../ui/Icon.vue';

const props = defineProps<{ doc: OpenDoc }>();

const editing = ref(false);
const draft = ref('');
const input = ref<HTMLInputElement | null>(null);

async function start() {
  draft.value = props.doc.name;
  editing.value = true;
  await nextTick();
  input.value?.focus();
  input.value?.select();
}

function finish(keep: boolean) {
  if (!editing.value) return;
  editing.value = false;
  const name = draft.value.trim();
  if (keep && name && name !== props.doc.name) void renameOpen(props.doc, name);
}

/** focus moving between the field and its two buttons is not leaving */
function onFocusOut(e: FocusEvent) {
  if (!(e.currentTarget as HTMLElement).contains(e.relatedTarget as Node | null)) finish(true);
}
</script>

<template>
  <span v-if="editing" class="rename" @focusout="onFocusOut" @keydown.esc.stop.prevent="finish(false)">
    <input ref="input" v-model="draft" class="field" aria-label="Request name" spellcheck="false" autocomplete="off" @keydown.enter.prevent="finish(true)" />
    <button type="button" class="btn sm icon" aria-label="Save name" title="Save (Enter)" @mousedown.prevent @click="finish(true)"><Icon :path="mdiCheck" :size="13" /></button>
    <button type="button" class="btn sm icon" aria-label="Cancel" title="Cancel (Esc)" @mousedown.prevent @click="finish(false)"><Icon :path="mdiClose" :size="13" /></button>
  </span>
  <span v-else class="shown">
    <span class="name" :title="doc.name" @dblclick="start">{{ doc.name }}</span>
    <button type="button" class="btn ghost sm icon pencil" aria-label="Rename" title="Rename" @click="start"><Icon :path="mdiPencilOutline" :size="12" /></button>
  </span>
</template>

<style scoped>
.shown,
.rename {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-width: 0;
}
.name {
  color: var(--text);
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
}
.pencil {
  flex: none;
  color: var(--text-2);
  opacity: 0;
}
.shown:hover .pencil,
.pencil:focus-visible {
  opacity: 1;
}
.rename .field {
  width: 220px;
  height: 24px;
  padding: 0 6px;
  font-size: var(--fs-sm);
  font-weight: 500;
}
</style>
