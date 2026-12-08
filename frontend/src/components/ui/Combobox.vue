<script setup lang="ts">
// A text box with a list of suggestions you can still type past (header names, content types…). Our own, not a native <datalist>:
// WebView2 draws that with its own arrow and popup, unlike WebKitGTK and unlike the rest of the app.
// The list is teleported to <body> with fixed position, never narrower than the box (wider when the longest option needs it),
// and flips above the box when there is no room below. Arrow keys move, Enter or Tab takes the highlighted option, Escape closes.
import { computed, nextTick, onBeforeUnmount, ref } from 'vue';

const props = withDefaults(
  defineProps<{ modelValue: string; options: string[]; placeholder?: string; readonly?: boolean; inputClass?: string; ariaLabel?: string }>(),
  { placeholder: '', readonly: false, inputClass: '', ariaLabel: undefined },
);
const emit = defineEmits<{ 'update:modelValue': [value: string] }>();

const input = ref<HTMLInputElement>();
const list = ref<HTMLElement>();
const open = ref(false);
const index = ref(-1);
const pos = ref({ left: 0, top: 0, width: 0, maxHeight: 240, above: false });
const MAX = 50;

/** Options starting with what was typed first, then those containing it; nothing typed shows them all. */
const matches = computed(() => {
  const q = props.modelValue.trim().toLowerCase();
  if (!q) return props.options.slice(0, MAX);
  const starts = props.options.filter((o) => o.toLowerCase().startsWith(q));
  const contains = props.options.filter((o) => !o.toLowerCase().startsWith(q) && o.toLowerCase().includes(q));
  const all = [...starts, ...contains];
  // the value already is an option and nothing else matches: no list to show
  return all.length === 1 && all[0].toLowerCase() === q ? [] : all.slice(0, MAX);
});

let canvas: CanvasRenderingContext2D | null = null;
function widest(): number {
  canvas ??= document.createElement('canvas').getContext('2d');
  if (!canvas || !input.value) return 0;
  const cs = getComputedStyle(input.value);
  canvas.font = `12px ${cs.fontFamily}`;
  return Math.max(0, ...props.options.map((o) => canvas!.measureText(o).width));
}

function place(): void {
  const el = input.value;
  if (!el) return;
  // the cell, not the bare input, is the box the user sees
  const r = (el.closest('.grid-cell') ?? el).getBoundingClientRect();
  const width = Math.min(Math.max(r.width, Math.ceil(widest()) + 16 + 8 + 12), window.innerWidth - r.left - 8);
  const below = window.innerHeight - r.bottom - 8;
  const above = below < 160 && r.top > below;
  const maxHeight = Math.min(240, (above ? r.top : below) - 8);
  pos.value = { left: r.left, top: above ? r.top - 2 : r.bottom + 2, width, maxHeight, above };
}

function show(): void {
  if (props.readonly) return;
  place();
  index.value = -1;
  open.value = true;
}

function close(): void {
  open.value = false;
}

function pick(value: string): void {
  emit('update:modelValue', value);
  open.value = false;
  void nextTick(() => {
    const el = input.value;
    if (el) el.setSelectionRange(el.value.length, el.value.length);
  });
}

function onInput(e: Event): void {
  emit('update:modelValue', (e.target as HTMLInputElement).value);
  if (!open.value) show();
  index.value = -1;
}

function scrollToIndex(): void {
  void nextTick(() => list.value?.children[index.value]?.scrollIntoView({ block: 'nearest' }));
}

function key(e: KeyboardEvent): void {
  if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
    if (!open.value) show();
    const n = matches.value.length;
    if (!n) return;
    index.value = e.key === 'ArrowDown' ? (index.value + 1) % n : index.value <= 0 ? n - 1 : index.value - 1;
    scrollToIndex();
    e.preventDefault();
  } else if ((e.key === 'Enter' || e.key === 'Tab') && open.value && index.value >= 0 && matches.value[index.value]) {
    pick(matches.value[index.value]);
    if (e.key === 'Enter') e.preventDefault();
  } else if (e.key === 'Escape' && open.value) {
    close();
    e.stopPropagation();
    e.preventDefault();
  }
}

// a scroll anywhere else (the request page, a modal) would leave the fixed list behind: close it
function onScroll(e: Event): void {
  if (open.value && e.target !== list.value) close();
}
window.addEventListener('scroll', onScroll, true);
window.addEventListener('resize', close);
onBeforeUnmount(() => {
  window.removeEventListener('scroll', onScroll, true);
  window.removeEventListener('resize', close);
});

defineExpose({ focus: () => input.value?.focus() });
</script>

<template>
  <input
    ref="input"
    :class="inputClass"
    :value="modelValue"
    :placeholder="placeholder"
    :readonly="readonly"
    :aria-label="ariaLabel"
    role="combobox"
    :aria-expanded="open && matches.length > 0"
    aria-autocomplete="list"
    autocomplete="off"
    spellcheck="false"
    @input="onInput"
    @focus="show"
    @click="!open && show()"
    @blur="close"
    @keydown="key"
  />
  <Teleport to="body">
    <!-- mousedown.prevent keeps the focus in the box (so the scrollbar can be dragged); pointer events stay on inside a modal -->
    <div
      v-if="open && matches.length"
      ref="list"
      class="menu flat combo-list"
      role="listbox"
      :style="{
        left: pos.left + 'px',
        top: pos.top + 'px',
        width: pos.width + 'px',
        maxHeight: pos.maxHeight + 'px',
        transform: pos.above ? 'translateY(-100%)' : undefined,
      }"
      @mousedown.prevent
      @pointerdown.stop
      @wheel.stop
    >
      <div
        v-for="(m, i) in matches"
        :key="m"
        class="menu-item"
        role="option"
        :aria-selected="i === index"
        :data-highlighted="i === index ? '' : undefined"
        @mouseenter="index = i"
        @mousedown.prevent="pick(m)"
      >
        {{ m }}
      </div>
    </div>
  </Teleport>
</template>

<style scoped>
.combo-list {
  position: fixed;
  min-width: 0;
  z-index: 300;
  font-family: var(--mono);
  pointer-events: auto;
}
</style>
