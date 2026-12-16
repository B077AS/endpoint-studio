<script setup lang="ts">
// A modal dialog over the app (Reka Dialog): title bar with a close button, a body, an optional footer. 6px corners, hairline border.
import { mdiClose } from '@mdi/js';
import { DialogClose, DialogContent, DialogDescription, DialogOverlay, DialogPortal, DialogRoot, DialogTitle } from 'reka-ui';
import Icon from './Icon.vue';

// layer 'dialog' (confirm and prompt) always sits above any other modal, since those are asked from inside one
withDefaults(defineProps<{ open: boolean; title: string; width?: string; height?: string; description?: string; layer?: 'modal' | 'dialog' }>(), {
  layer: 'modal',
  width: '760px',
  height: 'auto',
  description: '',
});
const emit = defineEmits<{ 'update:open': [open: boolean] }>();

// toasts sit outside the dialog: dismissing one or selecting its text must not close it
function keepOpenForToasts(e: CustomEvent<{ originalEvent: Event }>) {
  if ((e.detail.originalEvent.target as Element | null)?.closest?.('[data-toasts]')) e.preventDefault();
}
</script>

<template>
  <DialogRoot :open="open" @update:open="(v) => emit('update:open', v)">
    <DialogPortal>
      <DialogOverlay class="overlay" :class="`on-${layer}-layer`" />
      <DialogContent class="modal" :class="`on-${layer}-layer`" :style="{ width, height }" @open-auto-focus.prevent @interact-outside="keepOpenForToasts">
        <header class="head">
          <DialogTitle class="title">{{ title }}</DialogTitle>
          <slot name="head" />
          <DialogClose class="btn ghost icon close" aria-label="Close"><Icon :path="mdiClose" /></DialogClose>
        </header>
        <DialogDescription class="sr-only">{{ description || title }}</DialogDescription>
        <div class="body"><slot /></div>
        <footer v-if="$slots.footer" class="foot"><slot name="footer" /></footer>
      </DialogContent>
    </DialogPortal>
  </DialogRoot>
</template>

<style scoped>
.overlay {
  position: fixed;
  inset: 0;
  background: var(--overlay);
  z-index: 40;
}
.modal {
  position: fixed;
  left: 50%;
  top: 50%;
  transform: translate(-50%, -50%);
  max-width: calc(100vw - 48px);
  max-height: calc(100vh - 64px);
  display: flex;
  flex-direction: column;
  background: var(--bg-raised);
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow);
  z-index: 41;
  outline: none;
}
.head {
  display: flex;
  align-items: center;
  gap: 12px;
  height: 46px;
  flex: none;
  padding: 0 8px 0 16px;
  border-bottom: 1px solid var(--border);
}
.title {
  margin: 0;
  font-size: calc(var(--fs) + 1px);
  font-weight: 600;
  margin-right: auto;
}
.close {
  color: var(--text-2);
}
.overlay.on-dialog-layer {
  z-index: 50;
}
.modal.on-dialog-layer {
  z-index: 51;
}
.body {
  flex: 1;
  min-height: 0;
  overflow: auto;
  display: flex;
  flex-direction: column;
}
.foot {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 16px;
  border-top: 1px solid var(--border);
  flex: none;
}
</style>
