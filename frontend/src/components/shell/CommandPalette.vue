<script setup lang="ts">
// Ctrl K: jump to any request, switch environment or workspace, or run an action. Type to filter; arrows and Enter.
import { DialogContent, DialogDescription, DialogOverlay, DialogPortal, DialogRoot, DialogTitle } from 'reka-ui';
import { computed, nextTick, ref, watch } from 'vue';
import { newCollection, newRequestIn, switchTo } from '../../actions';
import { openItem } from '../../stores/editor';
import { breadcrumb, tree } from '../../stores/tree';
import { openModal, ui } from '../../stores/ui';
import { setActiveEnvironment, ws } from '../../stores/workspace';
import { appearance } from '../../theme';

interface Entry {
  id: string;
  group: string;
  label: string;
  detail?: string;
  method?: string;
  run: () => void;
}

const query = ref('');
const index = ref(0);
const input = ref<HTMLInputElement | null>(null);

const entries = computed<Entry[]>(() => {
  const list: Entry[] = [];
  for (const item of tree.items) {
    if (item.kind !== 'request') continue;
    list.push({
      id: `r:${item.id}`, group: 'Requests', label: item.name, method: item.method ?? '',
      detail: breadcrumb(item.id).map((b) => b.name).join(' / '), run: () => void openItem(item.id),
    });
  }
  list.push({ id: 'a:new', group: 'Actions', label: 'New request', detail: 'Ctrl N', run: () => void newRequestIn(null, 'http') });
  list.push({ id: 'a:newsoap', group: 'Actions', label: 'New SOAP request', run: () => void newRequestIn(null, 'soap') });
  list.push({ id: 'a:coll', group: 'Actions', label: 'New collection', run: () => void newCollection() });
  list.push({ id: 'a:import', group: 'Actions', label: 'Import…', detail: 'Postman, Insomnia, OpenAPI, WSDL, HAR, cURL', run: () => openModal('import') });
  list.push({ id: 'a:envs', group: 'Actions', label: 'Manage environments', detail: 'Ctrl E', run: () => openModal('environments') });
  list.push({ id: 'a:cookies', group: 'Actions', label: 'Cookies', run: () => openModal('cookies') });
  list.push({ id: 'a:history', group: 'Actions', label: 'Show history', run: () => (ui.sidebarMode = 'history') });
  list.push({ id: 'a:settings', group: 'Actions', label: 'Settings', detail: 'Ctrl ,', run: () => openModal('settings') });
  list.push({
    id: 'a:theme', group: 'Actions', label: 'Switch theme (system / light / dark)',
    run: () => (appearance.preference = appearance.preference === 'system' ? 'light' : appearance.preference === 'light' ? 'dark' : 'system'),
  });
  list.push({ id: 'e:none', group: 'Environment', label: 'No environment', run: () => void setActiveEnvironment(null) });
  for (const e of ws.environments) {
    list.push({ id: `e:${e.id}`, group: 'Environment', label: `Use ${e.name}`, run: () => void setActiveEnvironment(e.id) });
  }
  for (const w of ws.list) {
    if (w.id !== ws.current?.id) list.push({ id: `w:${w.id}`, group: 'Workspace', label: `Switch to ${w.name}`, run: () => void switchTo(w.id) });
  }
  return list;
});

/** Each word of the query must appear in the label or detail; requests whose name starts with the query come first. */
const filtered = computed(() => {
  const q = query.value.trim().toLowerCase();
  if (!q) return entries.value.slice(0, 60);
  const words = q.split(/\s+/);
  return entries.value
    .filter((e) => {
      const hay = `${e.label} ${e.detail ?? ''} ${e.method ?? ''}`.toLowerCase();
      return words.every((w) => hay.includes(w));
    })
    .sort((a, b) => Number(b.label.toLowerCase().startsWith(q)) - Number(a.label.toLowerCase().startsWith(q)))
    .slice(0, 60);
});

watch(() => ui.palette, async (open) => {
  if (open) {
    query.value = '';
    index.value = 0;
    await nextTick();
    input.value?.focus();
  }
});
watch(query, () => (index.value = 0));

function run(e: Entry | undefined) {
  if (!e) return;
  ui.palette = false;
  e.run();
}

function key(ev: KeyboardEvent) {
  if (ev.key === 'ArrowDown') {
    index.value = Math.min(index.value + 1, filtered.value.length - 1);
    ev.preventDefault();
    scrollIntoView();
  } else if (ev.key === 'ArrowUp') {
    index.value = Math.max(index.value - 1, 0);
    ev.preventDefault();
    scrollIntoView();
  } else if (ev.key === 'Enter') {
    run(filtered.value[index.value]);
    ev.preventDefault();
  }
}

function scrollIntoView() {
  void nextTick(() => document.querySelector('.palette .entry.on')?.scrollIntoView({ block: 'nearest' }));
}
</script>

<template>
  <DialogRoot v-model:open="ui.palette">
    <DialogPortal>
      <DialogOverlay class="overlay" />
      <DialogContent class="palette" @open-auto-focus.prevent>
        <DialogTitle class="sr-only">Search</DialogTitle>
        <DialogDescription class="sr-only">Jump to a request or run an action</DialogDescription>
        <input ref="input" v-model="query" class="q" placeholder="Search requests, environments, actions" @keydown="key" />
        <div class="results">
          <template v-for="(e, i) in filtered" :key="e.id">
            <div v-if="i === 0 || filtered[i - 1].group !== e.group" class="group">{{ e.group }}</div>
            <div class="entry" :class="{ on: i === index }" @mousemove="index = i" @click="run(e)">
              <span v-if="e.method" class="method" :class="e.method">{{ e.method === 'DELETE' ? 'DEL' : e.method }}</span>
              <span class="label">{{ e.label }}</span>
              <span v-if="e.detail" class="detail">{{ e.detail }}</span>
            </div>
          </template>
          <div v-if="!filtered.length" class="none">Nothing matches "{{ query }}"</div>
        </div>
      </DialogContent>
    </DialogPortal>
  </DialogRoot>
</template>

<style scoped>
.overlay {
  position: fixed;
  inset: 0;
  background: var(--overlay);
  z-index: 50;
}
.palette {
  position: fixed;
  top: 12vh;
  left: 50%;
  transform: translateX(-50%);
  width: min(640px, calc(100vw - 48px));
  background: var(--bg-raised);
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow);
  z-index: 51;
  display: flex;
  flex-direction: column;
  max-height: 62vh;
  outline: none;
}
.q {
  flex: none; /* a long result list must not squeeze the field */
  height: 46px;
  border: 0;
  border-bottom: 1px solid var(--border);
  background: none;
  color: var(--text);
  font: inherit;
  font-size: calc(var(--fs) + 1px);
  padding: 0 16px;
  outline: none;
}
.results {
  flex: 1 1 auto;
  min-height: 0;
  overflow: auto;
  padding: 4px;
}
.group {
  padding: 8px 10px 4px;
  color: var(--text-3);
  font-size: 11.5px;
}
.entry {
  display: flex;
  align-items: center;
  gap: 10px;
  height: 32px;
  padding: 0 10px;
  border-radius: 3px;
  cursor: pointer;
}
.entry.on {
  background: var(--bg-selected);
}
.method {
  width: 34px;
  flex: none;
}
.label {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.detail {
  margin-left: auto;
  color: var(--text-3);
  font-size: var(--fs-sm);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  padding-left: 16px;
}
.none {
  padding: 16px;
  color: var(--text-3);
}
</style>
