<script setup lang="ts">
// One row of the collection tree, and its children when expanded. Right click opens the item's menu; rows can be dragged onto folders
// (to move inside) or onto requests (to move before them).
import {
  mdiChevronDown,
  mdiChevronRight,
  mdiCogOutline,
  mdiContentDuplicate,
  mdiDeleteOutline,
  mdiDotsHorizontal,
  mdiExport,
  mdiExportVariant,
  mdiFolderOutline,
  mdiFolderPlusOutline,
  mdiOpenInApp,
  mdiRefresh,
  mdiPencilOutline,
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
import { computed, ref } from 'vue';
import type { TreeItem } from '../../api';
import { containerSettings, duplicate, exportCollection, newFolder, newRequestIn, refreshFromWsdl, remove, rename } from '../../actions';
import { editor, openItem } from '../../stores/editor';
import { byId, childrenOf, descendants, moveItem, toggle, tree } from '../../stores/tree';
import { toastError } from '../../stores/ui';
import Icon from '../ui/Icon.vue';

const props = defineProps<{ item: TreeItem; depth: number }>();

const isContainer = computed(() => props.item.kind !== 'request');
/** A collection with SOAP requests in it may come from a WSDL; the server says if it does not. */
const isWsdl = computed(() => props.item.kind === 'collection' && descendants(props.item.id).some((id) => byId.value.get(id)?.protocol === 'soap'));

interface MenuEntry {
  label: string;
  icon: string;
  action: () => void;
  shortcut?: string;
  danger?: boolean;
  separatorBefore?: boolean;
}

/** The item's menu: the same entries for the right click and the "…" button, so the two cannot drift apart. */
const menu = computed<MenuEntry[]>(() => {
  const item = props.item;
  const entries: MenuEntry[] = [];
  if (isContainer.value) {
    entries.push(
      { label: 'New request', icon: mdiWeb, action: () => newRequestIn(item.id, 'http') },
      { label: 'New SOAP request', icon: mdiXml, action: () => newRequestIn(item.id, 'soap') },
      { label: 'New folder', icon: mdiFolderPlusOutline, action: () => newFolder(item.id) },
      { label: 'Settings…', icon: mdiCogOutline, action: () => containerSettings(item), separatorBefore: true },
    );
    if (item.kind === 'collection') {
      if (isWsdl.value) {
        entries.push({ label: 'Refresh from WSDL', icon: mdiRefresh, action: () => refreshFromWsdl(item) });
      }
      entries.push(
        { label: 'Export…', icon: mdiExport, action: () => exportCollection(item, 'native') },
        { label: 'Export as Postman v2.1…', icon: mdiExportVariant, action: () => exportCollection(item, 'postman') },
      );
    }
  } else {
    entries.push({ label: 'Open', icon: mdiOpenInApp, action: () => openItem(item.id) });
  }
  entries.push(
    { label: 'Rename…', icon: mdiPencilOutline, shortcut: 'F2', action: () => rename(item), separatorBefore: true },
    { label: 'Duplicate', icon: mdiContentDuplicate, action: () => duplicate(item) },
    { label: 'Delete…', icon: mdiDeleteOutline, shortcut: 'Del', danger: true, action: () => remove(item) },
  );
  return entries;
});
const open = computed(() => tree.expanded.has(props.item.id));
const children = computed(() => childrenOf.value.get(props.item.id) ?? []);
const active = computed(() => editor.activeKey === props.item.id);
const dropState = ref<'' | 'inside' | 'before'>('');

function click() {
  if (isContainer.value) toggle(props.item.id);
  else void openItem(props.item.id);
}

function dragStart(e: DragEvent) {
  e.dataTransfer?.setData('application/x-endpoint-item', props.item.id);
  if (e.dataTransfer) e.dataTransfer.effectAllowed = 'move';
}

function dragOver(e: DragEvent) {
  if (!e.dataTransfer?.types.includes('application/x-endpoint-item')) return;
  e.preventDefault();
  dropState.value = isContainer.value ? 'inside' : 'before';
}

async function drop(e: DragEvent) {
  const id = e.dataTransfer?.getData('application/x-endpoint-item');
  dropState.value = '';
  if (!id || id === props.item.id) return;
  const moving = byId.value.get(id);
  if (!moving) return;
  try {
    if (moving.kind === 'collection') {
      // collections reorder among themselves only
      if (props.item.kind === 'collection') await moveItem(id, null, props.item.id);
      return;
    }
    if (isContainer.value) await moveItem(id, props.item.id, null);
    else await moveItem(id, props.item.parentId ?? null, props.item.id);
  } catch (err) {
    toastError('Could not move', err);
  }
}
</script>

<template>
  <ContextMenuRoot :modal="false">
    <ContextMenuTrigger as-child>
      <div
        class="row"
        :class="{ active, container: isContainer, [dropState]: !!dropState }"
        :style="{ paddingLeft: `${8 + depth * 14}px` }"
        draggable="true"
        role="treeitem"
        :aria-expanded="isContainer ? open : undefined"
        :aria-selected="active"
        tabindex="0"
        @click="click"
        @keydown.enter="click"
        @dragstart="dragStart"
        @dragover="dragOver"
        @dragleave="dropState = ''"
        @drop="drop"
      >
        <template v-if="isContainer">
          <Icon :path="open ? mdiChevronDown : mdiChevronRight" :size="14" class="faint chev" />
          <Icon v-if="item.kind === 'folder'" :path="mdiFolderOutline" :size="14" class="faint" />
        </template>
        <span v-else class="method" :class="item.method">{{ item.method === 'DELETE' ? 'DEL' : item.method === 'OPTIONS' ? 'OPT' : item.method }}</span>
        <span class="name" :class="{ strong: item.kind === 'collection' }">{{ item.name }}</span>
        <span v-if="item.dirty" class="dirty" title="Unsaved changes" />
        <DropdownMenuRoot :modal="false">
          <DropdownMenuTrigger class="btn ghost sm icon more" aria-label="More" @click.stop><Icon :path="mdiDotsHorizontal" :size="14" /></DropdownMenuTrigger>
          <DropdownMenuPortal>
            <DropdownMenuContent class="menu" align="start" :side-offset="2" @close-auto-focus.prevent>
              <template v-for="m in menu" :key="m.label">
                <DropdownMenuSeparator v-if="m.separatorBefore" class="menu-sep" />
                <DropdownMenuItem class="menu-item" :class="{ danger: m.danger }" @select="m.action">
                  <Icon :path="m.icon" :size="14" class="i" />{{ m.label }}<span v-if="m.shortcut" class="shortcut">{{ m.shortcut }}</span>
                </DropdownMenuItem>
              </template>
            </DropdownMenuContent>
          </DropdownMenuPortal>
        </DropdownMenuRoot>
      </div>
    </ContextMenuTrigger>
    <ContextMenuPortal>
      <ContextMenuContent class="menu">
        <template v-for="m in menu" :key="m.label">
          <ContextMenuSeparator v-if="m.separatorBefore" class="menu-sep" />
          <ContextMenuItem class="menu-item" :class="{ danger: m.danger }" @select="m.action">
            <Icon :path="m.icon" :size="14" class="i" />{{ m.label }}<span v-if="m.shortcut" class="shortcut">{{ m.shortcut }}</span>
          </ContextMenuItem>
        </template>
      </ContextMenuContent>
    </ContextMenuPortal>
  </ContextMenuRoot>
  <template v-if="isContainer && open">
    <TreeNode v-for="child in children" :key="child.id" :item="child" :depth="depth + 1" />
    <div v-if="!children.length" class="empty" :style="{ paddingLeft: `${30 + depth * 14}px` }">Empty</div>
  </template>
</template>

<style scoped>
.row {
  display: flex;
  align-items: center;
  gap: 8px;
  height: var(--row);
  padding-right: 6px;
  cursor: pointer;
  color: var(--text);
  outline: none;
  border-left: 2px solid transparent;
}
/* a row stays marked while its menu (right click or "...") is open */
.row:hover,
.row[data-state='open'],
.row:has(.more[data-state='open']) {
  background: var(--bg-hover);
}
.row:focus-visible {
  box-shadow: inset 0 0 0 1px var(--focus);
}
.row.active {
  background: var(--bg-selected);
  border-left-color: var(--accent);
}
.row.inside {
  box-shadow: inset 0 0 0 1px var(--text-2);
}
.row.before {
  box-shadow: inset 0 1px 0 var(--text-2);
}
.chev {
  margin-left: -2px;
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
.container .name {
  color: var(--text-2);
}
.name.strong {
  color: var(--text);
  font-weight: 500;
}
.dirty {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--text-2);
  flex: none;
}
.more {
  visibility: hidden;
  color: var(--text-2);
}
.row:hover .more,
.row:focus-within .more,
.row[data-state='open'] .more,
.more[data-state='open'] {
  visibility: visible;
}
.empty {
  height: 24px;
  display: flex;
  align-items: center;
  color: var(--text-3);
  font-size: var(--fs-sm);
}
</style>
