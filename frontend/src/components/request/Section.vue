<script setup lang="ts">
// One section of the request page. Closed, it is one line: the title and a summary of what is inside ("4 | Content-Type, Accept").
// Callers join the parts of the summary with " · "; it is shown with a vertical divider between them, never as a dot.
// Its open/closed state is remembered per section name.
import { mdiChevronDown, mdiChevronRight } from '@mdi/js';
import { computed, ref, watch } from 'vue';
import Icon from '../ui/Icon.vue';

const props = withDefaults(defineProps<{ title: string; summary?: string; storageKey: string; defaultOpen?: boolean; warn?: boolean }>(), {
  summary: '',
  defaultOpen: false,
  warn: false,
});
const parts = computed(() => (props.summary ? props.summary.split(' · ') : []));

const KEY = 'endpoint-studio.sections';
function load(): Record<string, boolean> {
  try {
    return JSON.parse(localStorage.getItem(KEY) ?? '{}');
  } catch {
    return {};
  }
}
const open = ref<boolean>(load()[props.storageKey] ?? props.defaultOpen);
watch(open, (v) => {
  const all = load();
  all[props.storageKey] = v;
  localStorage.setItem(KEY, JSON.stringify(all));
});

defineExpose({ open: () => (open.value = true) });
</script>

<template>
  <section class="section" :class="{ open }">
    <div class="head">
      <button class="toggle" :aria-expanded="open" @click="open = !open">
        <Icon :path="open ? mdiChevronDown : mdiChevronRight" :size="14" class="faint" />
        <span class="title">{{ title }}</span>
        <span class="summary" :class="{ warn }"><template v-for="(part, i) in parts" :key="i"><span v-if="i" class="vsep" aria-hidden="true" />{{ part }}</template></span>
      </button>
      <div class="actions"><slot name="actions" :open="open" /></div>
    </div>
    <div v-if="open" class="content"><slot /></div>
  </section>
</template>

<style scoped>
.section {
  border-top: 1px solid var(--border);
  padding: 10px 0;
}
.head {
  display: flex;
  align-items: center;
  gap: 12px;
  min-height: 24px;
}
.toggle {
  display: flex;
  align-items: center;
  gap: 6px;
  flex: 1;
  min-width: 0;
  border: 0;
  background: none;
  padding: 2px 0;
  cursor: pointer;
  text-align: left;
  color: var(--text);
}
.title {
  font-weight: 600;
  white-space: nowrap;
}
.summary {
  color: var(--text-2);
  font-size: var(--fs-sm);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  margin-left: 4px;
}
.summary.warn {
  color: var(--warn);
}
.actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex: none;
}
.content {
  padding: 10px 0 2px 20px;
}
</style>
