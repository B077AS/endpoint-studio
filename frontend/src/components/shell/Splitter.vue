<script setup lang="ts">
// A draggable divider. Emits the pointer position relative to the parent so the owner can size its panes.
const props = defineProps<{ direction: 'vertical' | 'horizontal' }>();
const emit = defineEmits<{ move: [offset: number, size: number]; done: [] }>();

function start(e: PointerEvent) {
  const el = e.currentTarget as HTMLElement;
  const parent = el.parentElement!;
  el.setPointerCapture(e.pointerId);
  const rect = parent.getBoundingClientRect();
  const move = (ev: PointerEvent) => {
    if (props.direction === 'vertical') emit('move', ev.clientX - rect.left, rect.width);
    else emit('move', ev.clientY - rect.top, rect.height);
  };
  const up = () => {
    el.removeEventListener('pointermove', move);
    el.removeEventListener('pointerup', up);
    emit('done');
  };
  el.addEventListener('pointermove', move);
  el.addEventListener('pointerup', up);
  e.preventDefault();
}
</script>

<template>
  <div class="splitter" :class="direction" role="separator" :aria-orientation="direction" @pointerdown="start"></div>
</template>

<style scoped>
.splitter {
  flex: none;
  position: relative;
  z-index: 2;
}
.splitter.vertical {
  width: 1px;
  background: var(--border);
  cursor: col-resize;
}
.splitter.horizontal {
  height: 1px;
  background: var(--border);
  cursor: row-resize;
}
.splitter::after {
  content: '';
  position: absolute;
}
.splitter.vertical::after {
  inset: 0 -4px;
}
.splitter.horizontal::after {
  inset: -4px 0;
}
.splitter:hover,
.splitter:active {
  background: var(--border-strong);
}
</style>
