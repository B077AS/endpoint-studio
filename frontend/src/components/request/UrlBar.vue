<script setup lang="ts">
// Method (or SOAP version), the URL with its variables in grey boxes, Send/Cancel and Save. What is typed after "?" becomes rows of the
// query table and the table writes back into the URL, so both always agree.
import { mdiContentSaveOutline, mdiSend, mdiStop } from '@mdi/js';
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import type { RequestSpec, VisibleVariable } from '../../api';
import { applyTypedUrl, displayUrl, METHODS } from '../../model';
import Icon from '../ui/Icon.vue';
import Picker from '../ui/Picker.vue';
import { promptDialog } from '../../stores/ui';
import VariableCard from './VariableCard.vue';
import type { Home } from './varContext';

const props = defineProps<{ spec: RequestSpec; sending: boolean; dirty: boolean; knownVariables: Map<string, VisibleVariable>; variableHomes: Home[] }>();
const emit = defineEmits<{ send: []; cancel: []; save: []; paste: [text: string, event: ClipboardEvent] }>();

const input = ref<HTMLInputElement | null>(null);
const mirror = ref<HTMLDivElement | null>(null);
const text = ref(displayUrl(props.spec));
let typing = false;

watch(
  () => displayUrl(props.spec),
  (value) => {
    if (!typing && value !== text.value) text.value = value;
  },
);

function onInput(e: Event) {
  typing = true;
  text.value = (e.target as HTMLInputElement).value;
  applyTypedUrl(props.spec, text.value);
  typing = false;
  syncScroll();
}

function syncScroll() {
  if (mirror.value && input.value) mirror.value.scrollLeft = input.value.scrollLeft;
  if (card.value && !pinned.value) closeCard();
}

// ---- the hover card: rest the pointer on a {{variable}} (or press Ctrl Space with the caret in one) to see, set or change its value
const varSpans = new Map<number, HTMLElement>();
const card = ref<{ index: number; name: string; left: number; top: number } | null>(null);
const cardEl = ref<HTMLElement | null>(null);
/** once the card is clicked into it stays until Esc, a click elsewhere, or a save */
const pinned = ref(false);
let openTimer = 0;
let closeTimer = 0;

function varAt(clientX: number): number | null {
  for (const [i, el] of varSpans) {
    const r = el.getBoundingClientRect();
    if (clientX >= r.left && clientX <= r.right) return i;
  }
  return null;
}

function showCard(index: number, focus: boolean) {
  const el = varSpans.get(index);
  const wrap = el?.closest('.url-wrap');
  const part = parts.value[index];
  if (!el || !wrap || !part?.variable) return;
  const r = el.getBoundingClientRect();
  const w = wrap.getBoundingClientRect();
  const left = Math.max(8, Math.min(Math.max(r.left, w.left), window.innerWidth - 328));
  card.value = { index, name: part.variable, left, top: w.bottom + 4 };
  pinned.value = focus;
}

function onPointerMove(e: MouseEvent) {
  if (pinned.value) return;
  const i = varAt(e.clientX);
  clearTimeout(openTimer);
  if (i === null) {
    scheduleClose();
    return;
  }
  clearTimeout(closeTimer);
  if (card.value?.index === i) return;
  // switching between variables while a card is up is instant; the first one waits a moment so passing over does not flash it
  if (card.value) showCard(i, false);
  else openTimer = window.setTimeout(() => showCard(i, false), 350);
}

function scheduleClose() {
  clearTimeout(openTimer);
  if (!card.value || pinned.value) return;
  clearTimeout(closeTimer);
  closeTimer = window.setTimeout(closeCard, 250);
}

function keepCard() {
  clearTimeout(closeTimer);
}

function closeCard() {
  clearTimeout(openTimer);
  clearTimeout(closeTimer);
  const wasPinned = pinned.value;
  card.value = null;
  pinned.value = false;
  if (wasPinned) input.value?.focus();
}

function onOutside(e: PointerEvent) {
  if (card.value && cardEl.value && !cardEl.value.contains(e.target as Node) && !(e.target as Element).closest('[data-edit-menu]')) {
    pinned.value = false;
    card.value = null;
  }
}
document.addEventListener('pointerdown', onOutside, true);
onBeforeUnmount(() => {
  document.removeEventListener('pointerdown', onOutside, true);
  clearTimeout(openTimer);
  clearTimeout(closeTimer);
});

/** Ctrl Space with the caret inside a {{variable}} opens its card from the keyboard. */
function onCtrlSpace() {
  const caret = input.value?.selectionStart ?? -1;
  let at = 0;
  for (let i = 0; i < parts.value.length; i++) {
    const p = parts.value[i];
    if (p.variable && caret > at && caret < at + p.text.length) {
      showCard(i, true);
      return;
    }
    at += p.text.length;
  }
}

function setSpan(i: number, el: unknown) {
  if (el instanceof HTMLElement) varSpans.set(i, el);
  else varSpans.delete(i);
}

/** The URL split into plain text and {{variables}}, for the highlight layer under the input. */
const parts = computed(() => {
  const out: { text: string; variable?: string }[] = [];
  const re = /\{\{([^{}]+)\}\}/g;
  let last = 0;
  let m: RegExpExecArray | null;
  while ((m = re.exec(text.value)) !== null) {
    if (m.index > last) out.push({ text: text.value.slice(last, m.index) });
    out.push({ text: m[0], variable: m[1].trim() });
    last = m.index + m[0].length;
  }
  if (last < text.value.length) out.push({ text: text.value.slice(last) });
  return out;
});

const methodOptions = computed(() => {
  const list = METHODS.map((m) => ({ value: m, label: m }));
  if (!METHODS.includes(props.spec.method.toUpperCase())) list.push({ value: props.spec.method, label: props.spec.method });
  return list;
});

async function customMethod() {
  const m = await promptDialog('Custom method', '', 'Use', 'PROPFIND, PURGE, QUERY…');
  if (m) props.spec.method = m.trim().toUpperCase();
}

defineExpose({ focus: () => input.value?.focus() });
</script>

<template>
  <div class="urlbar">
    <template v-if="spec.soap">
      <Picker
        :model-value="spec.soap.version"
        :options="[{ value: '1.1', label: 'SOAP 1.1' }, { value: '1.2', label: 'SOAP 1.2' }]"
        mono
        aria-label="SOAP version"
        class="method-picker"
        @update:model-value="(v) => (spec.soap!.version = v as '1.1' | '1.2')"
      />
    </template>
    <template v-else>
      <Picker
        :model-value="spec.method.toUpperCase()"
        :options="[...methodOptions, { value: '__custom', label: 'Custom…', separatorBefore: true }]"
        mono
        aria-label="Method"
        class="method-picker"
        @update:model-value="(v) => (v === '__custom' ? customMethod() : (spec.method = v))"
      />
    </template>
    <div class="url-wrap" @mousemove="onPointerMove" @mouseleave="scheduleClose">
      <div ref="mirror" class="mirror mono" aria-hidden="true">
        <template v-for="(p, i) in parts" :key="i">
          <span v-if="p.variable" :ref="(el) => setSpan(i, el)" class="var" :class="{ missing: !knownVariables.has(p.variable) && !p.variable.startsWith('$'), hot: card?.index === i }">{{ p.text }}</span>
          <span v-else>{{ p.text }}</span>
        </template>
      </div>
      <input
        ref="input"
        class="url mono"
        :value="text"
        spellcheck="false"
        autocomplete="off"
        placeholder="Enter a URL, or paste a cURL command"
        aria-label="URL"
        @input="onInput"
        @scroll="syncScroll"
        @keydown.enter.exact.prevent="emit('send')"
        @keydown.ctrl.space.prevent="onCtrlSpace"
        @paste="(e) => emit('paste', e.clipboardData?.getData('text') ?? '', e)"
      />
    </div>
    <Teleport to="body">
      <div v-if="card" ref="cardEl" class="var-card-host" @mouseenter="keepCard" @mouseleave="scheduleClose" @focusin="pinned = true">
        <VariableCard
          :key="card.name"
          :name="card.name"
          :info="knownVariables.get(card.name)"
          :homes="variableHomes"
          :autofocus="pinned"
          :style="{ left: card.left + 'px', top: card.top + 'px' }"
          @close="closeCard"
        />
      </div>
    </Teleport>
    <button v-if="!sending" class="btn primary send" title="Send (Ctrl Enter)" @click="emit('send')"><Icon :path="mdiSend" :size="15" />Send</button>
    <button v-else class="btn send" title="Cancel (Esc)" @click="emit('cancel')"><Icon :path="mdiStop" :size="15" />Cancel</button>
    <button class="btn icon" :class="{ dirty }" :title="dirty ? 'Save (Ctrl S)' : 'Saved'" aria-label="Save" @click="emit('save')">
      <Icon :path="mdiContentSaveOutline" />
    </button>
  </div>
</template>

<style scoped>
.urlbar {
  display: flex;
  gap: 8px;
  align-items: stretch;
}
/* Picker draws its button outside this component's scope */
:deep(.method-picker) {
  width: 116px; /* fits "SOAP 1.1" and OPTIONS in the code font, with the chevron */
  height: 34px;
  flex: none;
}
.url-wrap {
  position: relative;
  flex: 1;
  min-width: 0;
  height: 34px;
  border: 1px solid var(--border-strong);
  border-radius: var(--radius);
  background: var(--bg-field);
  overflow: hidden;
}
.url-wrap:focus-within {
  border-color: var(--focus);
  box-shadow: 0 0 0 1px var(--focus);
}
.mirror,
.url {
  position: absolute;
  inset: 6px 0; /* a margin above and below, so the selection highlight does not run the full height of the field */
  padding: 0 10px;
  font-size: 13px;
  line-height: 20px;
  white-space: pre;
  letter-spacing: 0;
}
.mirror {
  color: var(--text);
  overflow: hidden;
  pointer-events: none;
}
/* the boxes must not change the width of any character, or the caret drifts from the text; and nothing may reach outside the
   characters (a spread shadow did, and painted over a neighbour: the / in {{a}}/{{b}}) */
.mirror .var {
  padding: 0;
  border-radius: 2px;
}
.mirror .var.hot {
  background: var(--bg-selected);
}
.url {
  width: 100%;
  border: 0;
  outline: 0;
  background: transparent;
  color: transparent;
  caret-color: var(--text);
}
.url::placeholder {
  color: var(--text-3);
}
.url::selection {
  color: transparent;
}
.send {
  height: 34px;
  min-width: 84px;
  font-size: calc(var(--fs) + 0.5px);
}
.btn.icon {
  height: 34px;
  width: 34px;
  color: var(--text-2);
}
/* unsaved changes: the icon brightens and a small dot appears in the corner (the same dot as in the sidebar), the border stays */
.btn.icon.dirty {
  position: relative;
  color: var(--text);
}
.btn.icon.dirty::after {
  content: '';
  position: absolute;
  top: 6px;
  right: 6px;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--accent);
  box-shadow: 0 0 0 2px var(--bg-raised);
}
</style>
