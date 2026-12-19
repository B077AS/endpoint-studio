<script setup lang="ts">
// The open requests as a tab strip above the request (Settings → Appearance → Open requests → As tabs). The same open requests as the
// sidebar's Open group: same close, save and unsaved-changes behaviour, same Ctrl W. A scrolling row of tabs, "+" for a new request,
// and an arrow that lists every open request (for when they do not all fit).
import { mdiChevronDown, mdiClose, mdiCloseBoxMultipleOutline, mdiCloseBoxOutline, mdiContentSaveOutline, mdiPlus } from '@mdi/js';
import {
  ContextMenuContent,
  ContextMenuItem,
  ContextMenuPortal,
  ContextMenuRoot,
  ContextMenuSeparator,
  ContextMenuTrigger,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuPortal,
  DropdownMenuRoot,
  DropdownMenuTrigger,
} from 'reka-ui';
import { nextTick, ref, watch } from 'vue';
import { newRequestIn } from '../../actions';
import { activate, closeDoc, editor, isDirty, save, type OpenDoc } from '../../stores/editor';
import Icon from '../ui/Icon.vue';

const strip = ref<HTMLDivElement | null>(null);

function label(doc: OpenDoc) {
  const m = doc.protocol === 'soap' ? 'SOAP' : doc.spec.method.toUpperCase();
  return m === 'DELETE' ? 'DEL' : m === 'OPTIONS' ? 'OPT' : m;
}
function cls(doc: OpenDoc) {
  return doc.protocol === 'soap' ? 'SOAP' : doc.spec.method.toUpperCase();
}

async function closeAll(keep?: string) {
  for (const key of editor.open.map((d) => d.key)) {
    if (key !== keep) await closeDoc(key);
  }
}

/** the wheel scrolls the strip sideways */
function onWheel(e: WheelEvent) {
  if (!strip.value || Math.abs(e.deltaY) <= Math.abs(e.deltaX)) return;
  strip.value.scrollLeft += e.deltaY;
  e.preventDefault();
}

// keep the active tab in view
watch(
  () => [editor.activeKey, editor.open.length],
  async () => {
    await nextTick();
    strip.value?.querySelector<HTMLElement>('.tab.active')?.scrollIntoView({ block: 'nearest', inline: 'nearest' });
  },
  { immediate: true, flush: 'post' },
);
</script>

<template>
  <div class="tabs" data-tabstrip>
    <div ref="strip" class="strip" role="tablist" aria-label="Open requests" @wheel="onWheel">
      <ContextMenuRoot v-for="doc in editor.open" :key="doc.key">
        <ContextMenuTrigger as-child>
          <div
            class="tab"
            :class="{ active: doc.key === editor.activeKey }"
            role="tab"
            tabindex="0"
            :aria-selected="doc.key === editor.activeKey"
            :title="doc.name"
            @click="activate(doc.key)"
            @keydown.enter="activate(doc.key)"
            @auxclick.middle.prevent="closeDoc(doc.key)"
          >
            <span class="method" :class="cls(doc)">{{ label(doc) }}</span>
            <span class="name">{{ doc.name }}</span>
            <span v-if="doc.sending" class="spinner" aria-label="Sending" />
            <span v-else-if="isDirty(doc)" class="dirty" title="Unsaved changes" />
            <button class="x" aria-label="Close" title="Close (Ctrl W)" tabindex="-1" @click.stop="closeDoc(doc.key)"><Icon :path="mdiClose" :size="12" /></button>
          </div>
        </ContextMenuTrigger>
        <ContextMenuPortal>
          <ContextMenuContent class="menu">
            <ContextMenuItem class="menu-item" :disabled="!isDirty(doc)" @select="save(doc)"><Icon :path="mdiContentSaveOutline" :size="14" class="i" />Save<span class="shortcut">Ctrl S</span></ContextMenuItem>
            <ContextMenuSeparator class="menu-sep" />
            <ContextMenuItem class="menu-item" @select="closeDoc(doc.key)"><Icon :path="mdiClose" :size="14" class="i" />Close<span class="shortcut">Ctrl W</span></ContextMenuItem>
            <ContextMenuItem class="menu-item" :disabled="editor.open.length < 2" @select="closeAll(doc.key)"><Icon :path="mdiCloseBoxOutline" :size="14" class="i" />Close others</ContextMenuItem>
            <ContextMenuItem class="menu-item" @select="closeAll()"><Icon :path="mdiCloseBoxMultipleOutline" :size="14" class="i" />Close all</ContextMenuItem>
          </ContextMenuContent>
        </ContextMenuPortal>
      </ContextMenuRoot>
    </div>
    <button class="tb" aria-label="New request" title="New request (Ctrl N)" @click="newRequestIn(null, 'http')"><Icon :path="mdiPlus" :size="15" /></button>
    <span class="grow" />
    <DropdownMenuRoot :modal="false">
      <DropdownMenuTrigger class="tb list" aria-label="All open requests" title="All open requests"><Icon :path="mdiChevronDown" :size="15" /></DropdownMenuTrigger>
      <DropdownMenuPortal>
        <DropdownMenuContent class="menu" align="end" :side-offset="2" @close-auto-focus.prevent>
          <DropdownMenuItem v-for="doc in editor.open" :key="doc.key" class="menu-item" @select="activate(doc.key)">
            <span class="method" :class="cls(doc)">{{ label(doc) }}</span>{{ doc.name }}<span v-if="isDirty(doc)" class="dirty" title="Unsaved changes" />
          </DropdownMenuItem>
        </DropdownMenuContent>
      </DropdownMenuPortal>
    </DropdownMenuRoot>
  </div>
</template>

<style scoped>
.tabs {
  display: flex;
  align-items: stretch;
  height: 36px;
  flex: none;
  background: var(--bg-side);
}
.strip {
  display: flex;
  align-items: stretch;
  min-width: 0;
  overflow-x: auto;
  overflow-y: hidden;
  scrollbar-width: none;
}
.strip::-webkit-scrollbar {
  display: none;
}
.tab {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: none;
  width: 176px;
  padding: 0 6px 0 12px;
  border-right: 1px solid var(--border);
  border-bottom: 1px solid var(--border);
  color: var(--text-2);
  cursor: pointer;
  outline: none;
}
.tab:hover,
.tab[data-state='open'] {
  background: var(--bg-hover);
  color: var(--text);
}
/* the active tab is the page itself: its bottom line is the page colour (every tab has the same size, so nothing moves) */
.tab.active {
  background: var(--bg);
  color: var(--text);
  border-bottom-color: var(--bg);
}
.tab:focus-visible {
  outline: 2px solid var(--focus);
  outline-offset: -2px;
}
.method {
  flex: none;
}
.name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.dirty {
  width: 6px;
  height: 6px;
  flex: none;
  border-radius: 50%;
  background: var(--text-2);
}
.spinner {
  width: 10px;
  height: 10px;
  flex: none;
  border: 1.5px solid var(--border-strong);
  border-top-color: var(--text);
  border-radius: 50%;
  animation: spin 0.8s linear infinite;
}
@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}
.x {
  display: grid;
  place-items: center;
  flex: none;
  width: 20px;
  height: 20px;
  padding: 0;
  border: 0;
  border-radius: 3px;
  background: none;
  color: var(--text-3);
  cursor: pointer;
  opacity: 0;
}
.tab:hover .x,
.tab.active .x,
.tab:focus-visible .x {
  opacity: 1;
}
.x:hover {
  background: var(--bg-selected);
  color: var(--text);
}
.tb {
  display: grid;
  place-items: center;
  flex: none;
  width: 36px;
  border: 0;
  border-bottom: 1px solid var(--border);
  background: none;
  color: var(--text-2);
  cursor: pointer;
}
.tb:hover,
.tb[data-state='open'] {
  background: var(--bg-hover);
  color: var(--text);
}
.tb:focus-visible {
  outline: 2px solid var(--focus);
  outline-offset: -2px;
}
.tb.list {
  border-left: 1px solid var(--border);
}
.grow {
  flex: 1;
  border-bottom: 1px solid var(--border);
}
</style>
