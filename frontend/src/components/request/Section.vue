<script setup lang="ts">
// One section of the request page. Closed, it is one line: icon, title and a summary of what is inside ("4 | Content-Type, Accept").
// Callers join the parts of the summary with " · "; it is shown with a vertical divider between them, never as a dot.
// Its open/closed state is remembered per section name.
// `flush` (the request page): the row and its dividers run edge to edge, the chevron sits at the right, an open section is a
// slightly darker panel, and the actions (Bulk edit) sit at the top right of that panel. `unused` dims a section that has nothing in
// it yet and is dimmed; clicking it just opens it (there is no separate "+" step). Without `flush` it keeps the old inset look (modals).
import { mdiChevronDown, mdiChevronRight } from '@mdi/js';
import { computed, ref, useSlots, watch } from 'vue';
import Icon from '../ui/Icon.vue';

const props = withDefaults(defineProps<{ title: string; summary?: string; storageKey: string; defaultOpen?: boolean; warn?: boolean; icon?: string; flush?: boolean; unused?: boolean }>(), {
  summary: '',
  defaultOpen: false,
  warn: false,
  icon: '',
  flush: false,
  unused: false,
});
const slots = useSlots();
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
  <section class="section" :class="{ open, flush, unused }">
    <div class="head">
      <button class="toggle" :aria-expanded="open" @click="open = !open">
        <template v-if="flush">
          <Icon v-if="icon" :path="icon" :size="16" class="ico" />
          <span class="title">{{ title }}</span>
          <span class="summary" :class="{ warn }"><template v-for="(part, i) in parts" :key="i"><span v-if="i" class="vsep" aria-hidden="true" />{{ part }}</template></span>
          <Icon :path="open ? mdiChevronDown : mdiChevronRight" :size="14" class="faint chev" />
        </template>
        <template v-else>
          <Icon :path="open ? mdiChevronDown : mdiChevronRight" :size="14" class="faint" />
          <span class="title">{{ title }}</span>
          <span class="summary" :class="{ warn }"><template v-for="(part, i) in parts" :key="i"><span v-if="i" class="vsep" aria-hidden="true" />{{ part }}</template></span>
        </template>
      </button>
      <div v-if="!flush" class="actions"><slot name="actions" :open="open" /></div>
    </div>
    <div v-if="open" class="content">
      <div v-if="flush && slots.actions" class="bar"><slot name="actions" :open="open" /></div>
      <slot />
    </div>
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

/* ---- flush: the request page */
.section.flush {
  border-top: 0;
  border-bottom: 1px solid var(--border);
  padding: 0;
}
.flush .head {
  gap: 0;
}
.flush .toggle {
  gap: 10px;
  height: 44px;
  padding: 0 20px;
}
.flush .toggle:hover {
  background: var(--bg-hover);
}
.flush .toggle:focus-visible {
  outline: 2px solid var(--focus);
  outline-offset: -2px;
}
.flush .ico {
  flex: none;
  color: var(--text);
}
.flush .title {
  flex: none;
  width: 132px;
}
.flush .summary {
  flex: 1;
  margin-left: 0;
  min-width: 0;
}
.flush .chev {
  flex: none;
}
.flush.unused .ico {
  color: var(--text-3);
}
.flush.unused .title {
  color: var(--text-2);
}
.flush .content {
  position: relative;
  background: var(--bg-subtle);
  border-top: 1px solid var(--border);
  padding: 14px 20px 16px;
}
.bar {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-bottom: 8px;
}
</style>
