<script setup lang="ts">
// Every send of the workspace, newest first, grouped by day. A click opens the request with its response.
import { mdiClose, mdiMagnify } from '@mdi/js';
import { computed, onMounted, ref, watch } from 'vue';
import { api, type HistorySummary } from '../../api';
import { normalizeRequest } from '../../model';
import { newScratch } from '../../stores/editor';
import { confirmDialog, toastError } from '../../stores/ui';
import { currentId, ws } from '../../stores/workspace';
import { debounce, formatMs, statusClass } from '../../util';
import Icon from '../ui/Icon.vue';

const entries = ref<HistorySummary[]>([]);
const search = ref('');

async function load() {
  try {
    entries.value = (await api.history(currentId(), null, search.value || null, 300)).entries;
  } catch (e) {
    toastError('Could not load the history', e);
  }
}
const reload = debounce(load, 200);
watch(search, reload);
watch(() => ws.current?.id, load);
onMounted(load);
defineExpose({ load });

const groups = computed(() => {
  const out: { day: string; items: HistorySummary[] }[] = [];
  for (const e of entries.value) {
    const d = new Date(e.at);
    const today = new Date();
    const yesterday = new Date(Date.now() - 86_400_000);
    const day = d.toDateString() === today.toDateString() ? 'Today' : d.toDateString() === yesterday.toDateString() ? 'Yesterday'
      : d.toLocaleDateString(undefined, { weekday: 'short', month: 'short', day: 'numeric' });
    const last = out[out.length - 1];
    if (last && last.day === day) last.items.push(e);
    else out.push({ day, items: [e] });
  }
  return out;
});

function shortUrl(url: string): string {
  return url.replace(/^https?:\/\//, '');
}

async function open(e: HistorySummary) {
  try {
    const entry = await api.historyEntry(e.id);
    const doc = newScratch(normalizeRequest(entry.request), `${e.method} ${shortUrl(e.url).replace(/\?.*$/, '').split('/').slice(-1)[0] || shortUrl(e.url)}`);
    doc.response = entry.response;
  } catch (err) {
    toastError('Could not open the history entry', err);
  }
}

async function removeEntry(e: HistorySummary) {
  await api.deleteHistory(e.id);
  entries.value = entries.value.filter((x) => x.id !== e.id);
}

async function clearAll() {
  if (!(await confirmDialog('Clear history?', 'Every send of this workspace will be removed from the history.', 'Clear', true))) return;
  await api.clearHistory(currentId());
  entries.value = [];
}
</script>

<template>
  <div class="history">
    <label class="filter">
      <Icon :path="mdiMagnify" :size="14" class="faint" />
      <input v-model="search" placeholder="Filter by URL, method or status" aria-label="Filter history" />
    </label>
    <div class="list">
      <div v-if="!entries.length" class="empty-note pad">{{ search ? 'Nothing matches.' : 'Requests you send appear here.' }}</div>
      <template v-for="g in groups" :key="g.day">
        <div class="day">{{ g.day }}</div>
        <div v-for="e in g.items" :key="e.id" class="entry" role="button" tabindex="0" @click="open(e)" @keydown.enter="open(e)">
          <span class="method" :class="e.method">{{ e.method === 'DELETE' ? 'DEL' : e.method }}</span>
          <span class="url" :title="e.url">{{ shortUrl(e.url) }}</span>
          <span class="status mono" :class="statusClass(e.status)">{{ e.error ? 'ERR' : e.status }}</span>
          <span class="time faint">{{ formatMs(e.timeMs) }}</span>
          <button class="btn ghost sm icon x" aria-label="Remove from history" @click.stop="removeEntry(e)"><Icon :path="mdiClose" :size="12" /></button>
        </div>
      </template>
    </div>
    <div v-if="entries.length" class="foot"><button class="link" @click="clearAll">Clear history</button></div>
  </div>
</template>

<style scoped>
.history {
  display: flex;
  flex-direction: column;
  min-height: 0;
  flex: 1;
}
.filter {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 8px 10px;
  height: 28px;
  padding: 0 8px;
  border: 1px solid var(--border-strong);
  border-radius: var(--radius);
  background: var(--bg-field);
}
.filter input {
  flex: 1;
  border: 0;
  outline: 0;
  background: none;
  color: var(--text);
  font: inherit;
  min-width: 0;
}
.list {
  flex: 1;
  overflow: auto;
}
.pad {
  padding: 8px 12px;
}
.day {
  padding: 10px 12px 4px;
  color: var(--text-3);
  font-size: 11.5px;
}
.entry {
  display: flex;
  align-items: center;
  gap: 8px;
  height: var(--row);
  padding: 0 6px 0 12px;
  cursor: pointer;
}
.entry:hover {
  background: var(--bg-hover);
}
.method {
  width: 34px;
  flex: none;
}
.url {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-sm);
}
.status {
  font-size: 11px;
}
.status.err {
  color: var(--danger);
}
.status.warn {
  color: var(--warn);
}
.time {
  font-size: 11px;
  width: 48px;
  text-align: right;
}
.x {
  visibility: hidden;
}
.entry:hover .x {
  visibility: visible;
}
.foot {
  padding: 8px 12px;
  border-top: 1px solid var(--border);
}
</style>
