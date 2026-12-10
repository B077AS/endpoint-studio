<script setup lang="ts">
// The confirm and prompt dialogs (never the browser's alert/confirm, which WebView2 and WebKitGTK draw differently).
import { nextTick, ref, watch } from 'vue';
import { ui } from '../../stores/ui';
import Modal from '../ui/Modal.vue';

const value = ref('');
const input = ref<HTMLInputElement | null>(null);
const confirmButton = ref<HTMLButtonElement | null>(null);

watch(
  () => ui.dialog,
  async (d) => {
    if (d?.kind === 'prompt') {
      value.value = d.value ?? '';
      await nextTick();
      input.value?.focus();
      input.value?.select();
    } else if (d) {
      // a question: Enter answers it, Escape cancels
      await nextTick();
      confirmButton.value?.focus();
    }
  },
);

function finish(result: string | boolean | null) {
  const d = ui.dialog;
  ui.dialog = null;
  d?.resolve(result);
}

function submit() {
  if (!ui.dialog) return;
  if (ui.dialog.kind === 'prompt') {
    if (value.value.trim()) finish(value.value.trim());
  } else {
    finish(true);
  }
}
</script>

<template>
  <Modal :open="!!ui.dialog" :title="ui.dialog?.title ?? ''" width="440px" layer="dialog" @update:open="(o) => !o && finish(null)">
    <form class="dialog" @submit.prevent="submit">
      <p v-if="ui.dialog?.text" class="text">{{ ui.dialog.text }}</p>
      <input v-if="ui.dialog?.kind === 'prompt'" ref="input" v-model="value" class="field" :placeholder="ui.dialog.placeholder" />
      <div class="actions">
        <button type="button" class="btn" @click="finish(null)">Cancel</button>
        <button ref="confirmButton" type="submit" class="btn primary" :class="{ danger: ui.dialog?.danger }">{{ ui.dialog?.confirm }}</button>
      </div>
    </form>
  </Modal>
</template>

<style scoped>
.dialog {
  padding: 16px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.text {
  margin: 0;
  color: var(--text-2);
  line-height: 1.5;
}
.actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}
.btn.primary.danger {
  background: var(--danger-solid);
  border-color: var(--danger-solid);
  color: #fff;
}
.btn.primary.danger:hover {
  background: color-mix(in srgb, var(--danger-solid) 86%, #000);
}
</style>
