<script setup lang="ts">
import { mdiAlertCircleOutline, mdiClose, mdiInformationOutline } from '@mdi/js';
import { dismissToast, ui } from '../../stores/ui';
import Icon from '../ui/Icon.vue';
</script>

<template>
  <div class="host" data-toasts aria-live="polite">
    <TransitionGroup name="slide">
      <div v-for="t in ui.toasts" :key="t.id" class="note" :class="{ warn: t.warning }" :role="t.warning ? 'alert' : 'status'">
        <Icon :path="t.warning ? mdiAlertCircleOutline : mdiInformationOutline" :size="18" class="mark" />
        <div class="msg">
          <b>{{ t.title }}</b>
          <span v-if="t.text">{{ t.text }}</span>
          <div v-if="t.progress !== undefined" class="bar"><i :class="{ idle: t.progress === null }" :style="t.progress !== null ? { width: Math.round(t.progress * 100) + '%' } : undefined" /></div>
          <div v-if="t.actions" class="acts"><button v-for="a in t.actions" :key="a.label" class="btn sm" :class="{ primary: a.primary }" @click="a.run()">{{ a.label }}</button></div>
        </div>
        <button class="btn ghost sm icon" aria-label="Dismiss" @click="dismissToast(t.id)"><Icon :path="mdiClose" :size="14" /></button>
      </div>
    </TransitionGroup>
  </div>
</template>

<style scoped>
.host {
  position: fixed;
  right: 12px;
  bottom: 12px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  z-index: 70;
  pointer-events: none;
}
.note {
  pointer-events: auto;
  width: 340px;
  display: flex;
  gap: 10px;
  align-items: flex-start;
  padding: 10px 8px 10px 12px;
  background: var(--bg-raised);
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow);
}
.mark {
  margin-top: 1px;
  color: var(--text-2);
}
.warn .mark {
  color: var(--danger);
}
.msg {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
  user-select: text;
}
.msg b {
  font-weight: 600;
}
.msg span {
  color: var(--text-2);
  font-size: var(--fs-sm);
  overflow-wrap: anywhere;
}
.bar {
  height: 4px;
  margin-top: 6px;
  background: var(--bg-selected);
  border-radius: 2px;
  overflow: hidden;
}
.bar i {
  display: block;
  height: 100%;
  background: var(--accent);
  transition: width 0.2s;
}
.bar i.idle {
  width: 35%;
  animation: slide 1.1s ease-in-out infinite alternate;
}
@keyframes slide {
  to {
    transform: translateX(185%);
  }
}
.acts {
  display: flex;
  gap: 6px;
  margin-top: 8px;
}
.slide-enter-active,
.slide-leave-active {
  transition: opacity 0.15s, transform 0.15s;
}
.slide-enter-from,
.slide-leave-to {
  opacity: 0;
  transform: translateY(6px);
}
</style>
