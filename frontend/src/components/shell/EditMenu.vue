<script setup lang="ts">
// The one right-click menu for text, in place of the web view's own: Cut, Copy, Paste and Select all in text fields and code editors,
// Copy and Select all in read-only editors and on selectable text. Elsewhere a right click does nothing (the sidebar has its own menus).
// The menu never takes the focus, so the field stays focused and its selection visible while it is open.
import { EditorView } from '@codemirror/view';
import { mdiContentCopy, mdiContentCut, mdiContentPaste, mdiSelectAll } from '@mdi/js';
import { nextTick, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue';
import { api } from '../../api';
import { toastError } from '../../stores/ui';
import Icon from '../ui/Icon.vue';

type Field = HTMLInputElement | HTMLTextAreaElement;
interface Item {
  label: string;
  icon: string;
  key: string;
  off: boolean;
  run: () => void | Promise<void>;
}

const TEXT_TYPES = new Set(['text', 'search', 'url', 'tel', 'email', 'password', 'number']);
const ZONES = 'input, textarea, .cm-editor, .selectable';

const open = ref(false);
const menu = ref<HTMLElement>();
const pos = ref({ x: 0, y: 0 });
const items = shallowRef<Item[]>([]);
const hot = ref(-1);

const item = (label: 'Cut' | 'Copy' | 'Paste' | 'Select all', off: boolean, run: Item['run']): Item => ({
  label,
  off,
  run,
  ...{ Cut: { icon: mdiContentCut, key: 'Ctrl X' }, Copy: { icon: mdiContentCopy, key: 'Ctrl C' }, Paste: { icon: mdiContentPaste, key: 'Ctrl V' }, 'Select all': { icon: mdiSelectAll, key: 'Ctrl A' } }[label],
});

async function write(text: string) {
  try {
    await api.writeClipboard(text);
    return true;
  } catch (e) {
    toastError('Could not copy', e);
    return false;
  }
}

/**
 * Hands the clipboard to the element as a paste event first, so whatever handles Ctrl V (a cURL command in the URL bar, the code
 * editor) does the same here. False when nothing took it. Java reads the clipboard: the web view does not let the page do it.
 */
async function pasteEvent(target: HTMLElement): Promise<string> {
  let text = '';
  try {
    text = (await api.readClipboard()).text;
  } catch (e) {
    toastError('Could not paste', e);
  }
  if (!text) return '';
  const data = new DataTransfer();
  data.setData('text/plain', text);
  return target.dispatchEvent(new ClipboardEvent('paste', { clipboardData: data, bubbles: true, cancelable: true })) ? text : '';
}

function fieldItems(field: Field): Item[] {
  // number and email inputs do not tell what is selected: Cut and Copy take the whole value there
  const whole = field.selectionStart === null;
  const selected = () => (whole ? field.value : field.value.slice(field.selectionStart ?? 0, field.selectionEnd ?? 0));
  const editable = !field.readOnly && !field.disabled;
  const secret = field.type === 'password';
  /** execCommand keeps the field's undo history and fires the input event that v-model listens to. */
  const insert = (text: string) => {
    if (document.execCommand(text ? 'insertText' : 'delete', false, text) || whole) return;
    field.setRangeText(text, field.selectionStart ?? 0, field.selectionEnd ?? 0, 'end');
    field.dispatchEvent(new Event('input', { bubbles: true }));
  };
  return [
    item('Cut', !editable || secret || !selected(), async () => {
      if (whole) field.select();
      if (await write(selected())) insert('');
    }),
    item('Copy', secret || !selected(), async () => void (await write(selected()))),
    item('Paste', !editable, async () => {
      const text = await pasteEvent(field);
      if (text) insert(text);
    }),
    item('Select all', !field.value, () => field.select()),
  ];
}

function editorItems(view: EditorView): Item[] {
  const selected = () => view.state.selection.ranges.filter((r) => !r.empty).map((r) => view.state.sliceDoc(r.from, r.to)).join(view.state.lineBreak);
  const copy = item('Copy', !selected(), async () => void (await write(selected())));
  const all = item('Select all', !view.state.doc.length, () => view.dispatch({ selection: { anchor: 0, head: view.state.doc.length } }));
  if (view.state.readOnly) return [copy, all];
  return [
    item('Cut', !selected(), async () => {
      if (await write(selected())) view.dispatch(view.state.replaceSelection(''), { userEvent: 'delete.cut' });
    }),
    copy,
    item('Paste', false, async () => void (await pasteEvent(view.contentDOM))), // the editor inserts it itself
    all,
  ];
}

function textItems(block: Element | null): Item[] {
  const selected = () => window.getSelection()?.toString() ?? '';
  return [
    item('Copy', !selected(), async () => void (await write(selected()))),
    item('Select all', !block, () => window.getSelection()?.selectAllChildren(block!)),
  ];
}

/** What the menu offers for a right click on `target`; null when it has nothing to do there. */
function itemsFor(target: Element): { items: Item[]; focus?: () => void } | null {
  const code = target.closest<HTMLElement>('.cm-editor');
  // the editor's own search panel has ordinary fields
  const field = target.closest<Field>('input, textarea');
  if (field) {
    if (field instanceof HTMLInputElement && !TEXT_TYPES.has(field.type)) return null;
    // a field that is not the one being edited gets focused and selected; one with the caret in it is left alone
    if (document.activeElement !== field && !field.disabled) {
      field.focus({ preventScroll: true });
      field.select();
    }
    return { items: fieldItems(field), focus: () => field.focus({ preventScroll: true }) };
  }
  const view = code && EditorView.findFromDOM(code);
  if (view) {
    view.focus();
    return { items: editorItems(view), focus: () => view.focus() };
  }
  const block = target.closest('.selectable');
  const selection = window.getSelection();
  const onSelection = !!selection && !selection.isCollapsed && selection.containsNode(target, true);
  return block || onSelection ? { items: textItems(block) } : null;
}

let focusBack: (() => void) | undefined;

function onContextMenu(event: MouseEvent) {
  // the sidebar's menus have already taken their rows
  if (event.defaultPrevented || !(event.target instanceof Element)) return;
  event.preventDefault();
  const found = itemsFor(event.target);
  if (!found) return close();
  items.value = found.items;
  focusBack = found.focus;
  hot.value = -1;
  pos.value = { x: event.clientX, y: event.clientY };
  open.value = true;
  // keep the menu inside the window
  void nextTick(() => {
    const box = menu.value?.getBoundingClientRect();
    if (box) pos.value = { x: Math.max(4, Math.min(event.clientX, innerWidth - box.width - 4)), y: Math.max(4, Math.min(event.clientY, innerHeight - box.height - 4)) };
  });
}

/** A right click must not move the caret or collapse the selection. */
function onMouseDown(event: MouseEvent) {
  if (event.button === 2 && event.target instanceof Element && event.target.closest(ZONES)) event.preventDefault();
}

function close() {
  open.value = false;
}

function outside(event: Event) {
  if (open.value && !menu.value?.contains(event.target as Node)) close();
}

function onKey(event: KeyboardEvent) {
  if (!open.value) return;
  const move = event.key === 'ArrowDown' ? 1 : event.key === 'ArrowUp' ? -1 : 0;
  const n = items.value.length;
  if (event.key === 'Escape') {
    event.preventDefault();
    event.stopPropagation(); // the dialog under the menu stays open
    close();
  } else if (move) {
    event.preventDefault();
    event.stopPropagation();
    for (let i = 1; i <= n; i++) {
      const next = (((hot.value < 0 && move < 0 ? 0 : hot.value) + move * i) % n + n) % n;
      if (!items.value[next].off) {
        hot.value = next;
        break;
      }
    }
  } else if (event.key === 'Enter' && hot.value >= 0) {
    event.preventDefault();
    event.stopPropagation();
    choose(hot.value);
  } else {
    close();
  }
}

function choose(i: number) {
  const chosen = items.value[i];
  if (chosen.off) return;
  close();
  focusBack?.();
  void chosen.run();
}

onMounted(() => {
  document.addEventListener('contextmenu', onContextMenu);
  document.addEventListener('mousedown', onMouseDown, true);
  document.addEventListener('pointerdown', outside, true);
  document.addEventListener('keydown', onKey, true);
  document.addEventListener('wheel', outside, true);
  addEventListener('blur', close);
  addEventListener('resize', close);
});
onBeforeUnmount(() => {
  document.removeEventListener('contextmenu', onContextMenu);
  document.removeEventListener('mousedown', onMouseDown, true);
  document.removeEventListener('pointerdown', outside, true);
  document.removeEventListener('keydown', onKey, true);
  document.removeEventListener('wheel', outside, true);
  removeEventListener('blur', close);
  removeEventListener('resize', close);
});
</script>

<template>
  <Teleport to="body">
    <!-- pointerdown is stopped so a dialog underneath does not take a click here for a click outside it; mousedown is prevented so
         the field keeps the focus; a modal dialog turns pointer events off outside itself, so they are turned back on -->
    <div v-if="open" ref="menu" class="menu edit-menu" role="menu" data-edit-menu :style="{ left: pos.x + 'px', top: pos.y + 'px' }"
         @pointerdown.stop @mousedown.prevent @contextmenu.prevent.stop>
      <div v-for="(it, i) in items" :key="it.label" class="menu-item" role="menuitem" :data-highlighted="hot === i && !it.off ? '' : undefined"
           :data-disabled="it.off ? '' : undefined" @mouseenter="hot = i" @mouseleave="hot = -1" @click="choose(i)">
        <Icon :path="it.icon" :size="14" class="i" />{{ it.label }}<span class="shortcut">{{ it.key }}</span>
      </div>
    </div>
  </Teleport>
</template>

<style scoped>
.edit-menu {
  position: fixed;
  z-index: 300;
  pointer-events: auto;
}
</style>
