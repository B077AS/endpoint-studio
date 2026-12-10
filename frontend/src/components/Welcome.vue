<script setup lang="ts">
// What the main area shows when no request is open: type a URL and press Enter, pick what to start, or reopen a recent send.
import { mdiFolderMultipleOutline, mdiImport, mdiWeb, mdiXml } from '@mdi/js';
import { onMounted, ref, watch } from 'vue';
import { newCollection, newRequestIn } from '../actions';
import { api, type HistorySummary } from '../api';
import { applyTypedUrl, newRequest, normalizeRequest } from '../model';
import { newScratch, send } from '../stores/editor';
import { openModal } from '../stores/ui';
import { currentId, ws } from '../stores/workspace';
import { statusClass } from '../util';
import Icon from './ui/Icon.vue';
import LogoMark from './ui/LogoMark.vue';

const url = ref('');
const recent = ref<HistorySummary[]>([]);

function go() {
  const spec = newRequest('GET');
  applyTypedUrl(spec, url.value.trim());
  const doc = newScratch(spec);
  if (url.value.trim()) void send(doc);
}

async function loadRecent() {
  try {
    recent.value = (await api.history(currentId(), null, null, 3)).entries;
  } catch {
    recent.value = []; // the start screen works without it
  }
}
onMounted(loadRecent);
watch(() => ws.current?.id, loadRecent);

function shortUrl(u: string): string {
  return u.replace(/^https?:\/\//, '');
}

function ago(at: number): string {
  const min = Math.round((Date.now() - at) / 60_000);
  if (min < 1) return 'just now';
  if (min < 60) return `${min} min ago`;
  const h = Math.round(min / 60);
  if (h < 24) return `${h} h ago`;
  const d = Math.round(h / 24);
  return d === 1 ? 'yesterday' : `${d} days ago`;
}

async function open(e: HistorySummary) {
  const entry = await api.historyEntry(e.id);
  const doc = newScratch(normalizeRequest(entry.request), `${e.method} ${shortUrl(e.url).replace(/\?.*$/, '').split('/').slice(-1)[0] || shortUrl(e.url)}`);
  doc.response = entry.response;
}

const CARDS = [
  { icon: mdiWeb, title: 'New request', text: 'Build an HTTP request from scratch', keys: 'Ctrl N', run: () => newRequestIn(null, 'http') },
  { icon: mdiXml, title: 'New SOAP request', text: 'Start from a WSDL or an envelope', keys: '', run: () => newRequestIn(null, 'soap') },
  { icon: mdiFolderMultipleOutline, title: 'New collection', text: 'Group requests, share variables and auth', keys: '', run: () => newCollection() },
  { icon: mdiImport, title: 'Import', text: 'Postman, Insomnia, OpenAPI, WSDL, HAR or cURL', keys: '', run: () => openModal('import') },
];
</script>

<template>
  <div class="welcome">
    <div class="box">
      <header class="hero">
        <LogoMark :size="40" />
        <h1>What do you want to do?</h1>
      </header>
      <form class="quick" @submit.prevent="go">
        <input v-model="url" class="field mono" placeholder="https://api.example.com/v1/users" aria-label="URL" spellcheck="false" autofocus />
        <button class="btn primary" type="submit">Send</button>
      </form>
      <div class="cards">
        <button v-for="c in CARDS" :key="c.title" class="card" @click="c.run()">
          <span class="ic"><Icon :path="c.icon" :size="16" /></span>
          <span class="txt"><b>{{ c.title }}<kbd v-if="c.keys">{{ c.keys }}</kbd></b><span class="faint">{{ c.text }}</span></span>
        </button>
      </div>
      <section v-if="recent.length">
        <div class="sec">Recent</div>
        <div class="recent">
          <button v-for="e in recent" :key="e.id" class="rr" @click="open(e)">
            <span class="m mono">{{ e.method === 'DELETE' ? 'DEL' : e.method }}</span>
            <span class="u mono" :title="e.url">{{ shortUrl(e.url) }}</span>
            <span class="s mono" :class="statusClass(e.status)">{{ e.error ? 'ERR' : e.status }}</span>
            <span class="w faint">{{ ago(e.at) }}</span>
          </button>
        </div>
      </section>
      <p class="faint tip">
        <span><kbd>Ctrl K</kbd> finds anything</span>
        <span><kbd>Ctrl E</kbd> environments</span>
        <span class="end">Everything stays on this computer. No account, no sync.</span>
      </p>
    </div>
  </div>
</template>

<style scoped>
.welcome {
  height: 100%;
  overflow: auto;
  display: flex;
  padding: 24px;
}
.box {
  width: min(760px, 100%);
  margin: auto;
  display: flex;
  flex-direction: column;
  gap: 20px;
}
.hero {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
}
h1 {
  margin: 0;
  font-size: 20px;
  font-weight: 600;
}
.quick {
  display: flex;
  gap: 8px;
}
.quick .field {
  flex: 1;
  height: 36px;
}
.quick .btn {
  height: 36px;
  min-width: 84px;
}
.cards {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
}
.card {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  padding: 14px;
  text-align: left;
  color: var(--text);
  background: var(--bg-raised);
  border: 1px solid var(--border);
  border-radius: var(--radius-lg);
  cursor: pointer;
  font: inherit;
}
.card:hover {
  background: var(--bg-hover);
}
.ic {
  display: grid;
  place-items: center;
  flex: none;
  width: 32px;
  height: 32px;
  border: 1px solid var(--border-strong);
  border-radius: var(--radius);
  color: var(--text-2);
}
.txt {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.txt b {
  display: flex;
  align-items: center;
  gap: 8px;
  font-weight: 600;
}
.txt .faint {
  font-size: var(--fs-sm);
}
.sec {
  margin-bottom: 8px;
  color: var(--text-3);
  font-size: 11px;
  font-weight: 500;
  text-transform: uppercase;
  letter-spacing: 0.04em;
}
.recent {
  padding: 4px;
  border: 1px solid var(--border);
  border-radius: var(--radius-lg);
  background: var(--bg-raised);
}
.rr {
  display: flex;
  align-items: center;
  gap: 12px;
  width: 100%;
  height: 36px;
  padding: 0 10px;
  border: 0;
  border-radius: var(--radius);
  background: none;
  color: var(--text);
  text-align: left;
  cursor: pointer;
}
.rr:hover {
  background: var(--bg-hover);
}
.rr .m {
  width: 40px;
  font-weight: 600;
  color: var(--text-2);
}
.rr .u {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.rr .s {
  width: 36px;
}
.rr .s.err {
  color: var(--danger);
}
.rr .s.warn {
  color: var(--warn);
}
.rr .w {
  width: 76px;
  text-align: right;
  font-size: var(--fs-sm);
}
.tip {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 18px;
  margin: 0;
  font-size: var(--fs-sm);
}
.tip .end {
  margin-left: auto;
}
</style>
