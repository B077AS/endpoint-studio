<script setup lang="ts">
// The left column: the requests that are open (unless Settings put them in a tab strip), the collection tree or the history, and links to the rest.
import {
  mdiClose,
  mdiCloseBoxMultipleOutline,
  mdiCloseBoxOutline,
  mdiContentSaveOutline,
  mdiCookieOutline,
  mdiFileTreeOutline,
  mdiHistory,
  mdiTuneVariant,
  mdiFolderMultipleOutline,
  mdiImport,
  mdiPlus,
  mdiWeb,
  mdiXml,
} from '@mdi/js';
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
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from 'reka-ui';
import { computed } from 'vue';
import { newCollection, newRequestIn } from '../../actions';
import { activate, closeDoc, editor, isDirty, save } from '../../stores/editor';
import { childrenOf, tree } from '../../stores/tree';
import { openModal, ui } from '../../stores/ui';
import { ws } from '../../stores/workspace';
import Icon from '../ui/Icon.vue';
import HistoryList from './HistoryList.vue';
import TreeNode from './TreeNode.vue';

const collections = computed(() => childrenOf.value.get('') ?? []);

/** Closes the open requests one by one (each asks about unsaved changes), keeping `keep` if given. */
async function closeAll(keep?: string) {
  for (const key of editor.open.map((d) => d.key)) {
    if (key !== keep) await closeDoc(key);
  }
}

function label(method: string) {
  return method === 'DELETE' ? 'DEL' : method === 'OPTIONS' ? 'OPT' : method;
}
</script>

<template>
  <aside class="sidebar" data-sidebar>
    <section v-if="editor.open.length && ws.settings?.openRequests !== 'tabs'" class="open">
      <div class="heading"><span>Open</span><span class="count">{{ editor.open.length }}</span></div>
      <ContextMenuRoot v-for="doc in editor.open" :key="doc.key">
      <ContextMenuTrigger as-child>
      <div
        class="open-row"
        :class="{ active: doc.key === editor.activeKey }"
        role="button"
        tabindex="0"
        @click="activate(doc.key)"
        @keydown.enter="activate(doc.key)"
        @auxclick.middle="closeDoc(doc.key)"
      >
        <span class="method" :class="doc.protocol === 'soap' ? 'SOAP' : doc.spec.method.toUpperCase()">
          {{ doc.protocol === 'soap' ? 'SOAP' : label(doc.spec.method.toUpperCase()) }}
        </span>
        <span class="name">{{ doc.name }}</span>
        <span v-if="doc.sending" class="spinner" aria-label="Sending" />
        <span v-else-if="isDirty(doc)" class="dirty" title="Unsaved changes" />
        <button class="btn ghost sm icon close" aria-label="Close" title="Close (Ctrl W)" @click.stop="closeDoc(doc.key)"><Icon :path="mdiClose" :size="12" /></button>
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
    </section>

    <template v-if="ui.sidebarMode === 'collections'">
      <div class="heading main">
        <span>Collections</span>
        <DropdownMenuRoot :modal="false">
          <DropdownMenuTrigger class="btn ghost sm icon" aria-label="New"><Icon :path="mdiPlus" :size="15" /></DropdownMenuTrigger>
          <DropdownMenuPortal>
            <DropdownMenuContent class="menu" align="end" :side-offset="4" @close-auto-focus.prevent>
              <DropdownMenuItem class="menu-item" @select="newCollection"><Icon :path="mdiFolderMultipleOutline" :size="14" class="i" />New collection</DropdownMenuItem>
              <DropdownMenuItem class="menu-item" @select="newRequestIn(null, 'http')"><Icon :path="mdiWeb" :size="14" class="i" />New request <span class="shortcut">Ctrl N</span></DropdownMenuItem>
              <DropdownMenuItem class="menu-item" @select="newRequestIn(null, 'soap')"><Icon :path="mdiXml" :size="14" class="i" />New SOAP request</DropdownMenuItem>
              <DropdownMenuSeparator class="menu-sep" />
              <DropdownMenuItem class="menu-item" @select="openModal('import')"><Icon :path="mdiImport" :size="14" class="i" />Import…</DropdownMenuItem>
            </DropdownMenuContent>
          </DropdownMenuPortal>
        </DropdownMenuRoot>
      </div>
      <div class="tree" role="tree" aria-label="Collections">
        <TreeNode v-for="c in collections" :key="c.id" :item="c" :depth="0" />
        <div v-if="tree.loaded && !collections.length" class="empty">
          <p>No collections yet.</p>
          <p class="faint">Collections hold your requests, with shared auth, headers and variables.</p>
          <div class="empty-actions">
            <button class="btn sm" @click="newCollection"><Icon :path="mdiPlus" :size="14" />New collection</button>
            <button class="btn sm" @click="openModal('import')"><Icon :path="mdiImport" :size="14" />Import</button>
          </div>
        </div>
      </div>
    </template>
    <template v-else>
      <div class="heading main"><span>History</span></div>
      <HistoryList />
    </template>

    <nav class="links">
      <button :class="{ on: ui.sidebarMode === 'history' }" @click="ui.sidebarMode = ui.sidebarMode === 'history' ? 'collections' : 'history'">
        <Icon :path="ui.sidebarMode === 'history' ? mdiFileTreeOutline : mdiHistory" :size="14" />{{ ui.sidebarMode === 'history' ? 'Collections' : 'History' }}
      </button>
      <button @click="openModal('environments')"><Icon :path="mdiTuneVariant" :size="14" />Environments</button>
      <button @click="openModal('cookies')"><Icon :path="mdiCookieOutline" :size="14" />Cookies</button>
    </nav>
  </aside>
</template>

<style scoped>
.sidebar {
  display: flex;
  flex-direction: column;
  min-height: 0;
  height: 100%;
  background: var(--bg-side);
}
.heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 10px 12px 4px;
  color: var(--text-3);
  font-size: 11.5px;
  height: 32px;
}
.heading.main {
  padding-top: 8px;
}
.open {
  flex: none;
  max-height: 34%;
  overflow: auto;
  padding-bottom: 6px;
  border-bottom: 1px solid var(--border);
}
.open-row {
  display: flex;
  align-items: center;
  gap: 8px;
  height: var(--row);
  padding: 0 6px 0 12px;
  cursor: pointer;
  border-left: 2px solid transparent;
}
/* a row stays marked while its menu is open */
.open-row:hover,
.open-row[data-state='open'] {
  background: var(--bg-hover);
}
.open-row.active {
  background: var(--bg-selected);
  border-left-color: var(--accent);
}
.method {
  width: 34px;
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
  border-radius: 50%;
  background: var(--text-2);
}
.spinner {
  width: 10px;
  height: 10px;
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
.close {
  visibility: hidden;
  color: var(--text-2);
}
.open-row:hover .close,
.open-row[data-state='open'] .close,
.open-row.active .close {
  visibility: visible;
}
.tree {
  flex: 1;
  overflow: auto;
  padding-bottom: 8px;
}
.empty {
  padding: 8px 14px;
  font-size: var(--fs-sm);
}
.empty p {
  margin: 0 0 6px;
  line-height: 1.5;
}
.empty-actions {
  display: flex;
  gap: 6px;
  margin-top: 8px;
}
.links {
  display: flex;
  gap: 2px;
  padding: 6px 6px;
  border-top: 1px solid var(--border);
  flex: none;
}
.links button {
  flex: none;
  white-space: nowrap;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  border: 0;
  background: none;
  color: var(--text-2);
  font-size: var(--fs-sm);
  padding: 4px 8px;
  border-radius: var(--radius);
  cursor: pointer;
}
.links button:hover,
.links button.on {
  color: var(--text);
  background: var(--bg-hover);
}
</style>
