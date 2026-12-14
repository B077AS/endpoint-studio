<script setup lang="ts">
// A text input whose {{variables}} get the grey box and the hover card (value, where it lives, set or change it), like the URL bar.
// The text is drawn on a layer over a transparent input, so the caret, selection and scrolling stay native. Without a variable context
// (provided by the request page), or while the text is masked, it is a plain input.
import { computed, inject, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { VARIABLE_CONTEXT } from './varContext';
import VariableCard from './VariableCard.vue';

const props = withDefaults(defineProps<{ modelValue: string; inputClass?: string; placeholder?: string; type?: 'text' | 'password'; readonly?: boolean; ariaLabel?: string; id?: string }>(), {
  inputClass: '',
  placeholder: '',
  type: 'text',
  readonly: false,
  ariaLabel: undefined,
  id: undefined,
});
const emit = defineEmits<{ 'update:modelValue': [value: string] }>();

const ctx = inject(VARIABLE_CONTEXT, null);
const input = ref<HTMLInputElement | null>(null);
const mirror = ref<HTMLDivElement | null>(null);
const layered = computed(() => !!ctx && props.type !== 'password');

const parts = computed(() => {
  const out: { text: string; variable?: string }[] = [];
  const re = /\{\{([^{}]+)\}\}/g;
  let last = 0;
  let m: RegExpExecArray | null;
  while ((m = re.exec(props.modelValue)) !== null) {
    if (m.index > last) out.push({ text: props.modelValue.slice(last, m.index) });
    out.push({ text: m[0], variable: m[1].trim() });
    last = m.index + m[0].length;
  }
  if (last < props.modelValue.length) out.push({ text: props.modelValue.slice(last) });
  return out;
});

/** the layer must lay its text out exactly like the input under it, whatever class the input has */
function copyStyle() {
  const el = input.value;
  const m = mirror.value;
  if (!el || !m) return;
  const s = getComputedStyle(el);
  for (const p of ['font', 'letterSpacing', 'paddingLeft', 'paddingRight', 'borderLeftWidth', 'borderRightWidth', 'borderTopWidth', 'borderBottomWidth'] as const) {
    m.style[p] = s[p];
  }
  m.scrollLeft = el.scrollLeft; // the layer is new each time a masked value is shown
}
onMounted(copyStyle);
watch(layered, () => nextTick(copyStyle));

function syncScroll() {
  if (mirror.value && input.value) mirror.value.scrollLeft = input.value.scrollLeft;
  if (card.value && !pinned.value) closeCard();
}

// ---- the hover card, as in the URL bar
const varSpans = new Map<number, HTMLElement>();
const card = ref<{ index: number; name: string; left: number; top: number } | null>(null);
const cardEl = ref<HTMLElement | null>(null);
const pinned = ref(false);
let openTimer = 0;
let closeTimer = 0;

function setSpan(i: number, el: unknown) {
  if (el instanceof HTMLElement) varSpans.set(i, el);
  else varSpans.delete(i);
}

function varAt(clientX: number): number | null {
  for (const [i, el] of varSpans) {
    const r = el.getBoundingClientRect();
    if (clientX >= r.left && clientX <= r.right) return i;
  }
  return null;
}

function showCard(index: number, focus: boolean) {
  const el = varSpans.get(index);
  const box = input.value;
  const part = parts.value[index];
  if (!el || !box || !part?.variable) return;
  const r = el.getBoundingClientRect();
  const w = box.getBoundingClientRect();
  card.value = { index, name: part.variable, left: Math.max(8, Math.min(Math.max(r.left, w.left), window.innerWidth - 328)), top: w.bottom + 4 };
  pinned.value = focus;
}

function onPointerMove(e: MouseEvent) {
  if (!layered.value || pinned.value) return;
  const i = varAt(e.clientX);
  clearTimeout(openTimer);
  if (i === null) {
    scheduleClose();
    return;
  }
  clearTimeout(closeTimer);
  if (card.value?.index === i) return;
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
watch(card, (c) => {
  if (c) document.addEventListener('pointerdown', onOutside, true);
  else document.removeEventListener('pointerdown', onOutside, true);
});
onBeforeUnmount(() => {
  document.removeEventListener('pointerdown', onOutside, true);
  clearTimeout(openTimer);
  clearTimeout(closeTimer);
});

/** Ctrl Space with the caret inside a {{variable}} opens its card from the keyboard. */
function onCtrlSpace() {
  if (!layered.value) return;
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

defineExpose({ focus: () => input.value?.focus() });
</script>

<template>
  <div class="vi" @mousemove="onPointerMove" @mouseleave="scheduleClose">
    <input
      :id="id"
      ref="input"
      :class="[inputClass, { layered }]"
      :type="type"
      :value="modelValue"
      :placeholder="placeholder"
      :readonly="readonly"
      :aria-label="ariaLabel"
      spellcheck="false"
      autocomplete="off"
      @input="emit('update:modelValue', ($event.target as HTMLInputElement).value)"
      @scroll="syncScroll"
      @keydown.ctrl.space.prevent="onCtrlSpace"
    />
    <div v-if="layered" ref="mirror" class="mirror mono" aria-hidden="true">
      <span class="line">
        <template v-for="(p, i) in parts" :key="i">
          <span v-if="p.variable" :ref="(el) => setSpan(i, el)" class="var" :class="{ missing: !ctx!.known.value.has(p.variable) && !p.variable.startsWith('$'), hot: card?.index === i }">{{ p.text }}</span>
          <span v-else>{{ p.text }}</span>
        </template>
      </span>
    </div>
    <Teleport to="body">
      <div v-if="card" ref="cardEl" @mouseenter="keepCard" @mouseleave="scheduleClose" @focusin="pinned = true">
        <VariableCard
          :key="card.name"
          :name="card.name"
          :info="ctx!.known.value.get(card.name)"
          :homes="ctx!.homes.value"
          :autofocus="pinned"
          :style="{ left: card.left + 'px', top: card.top + 'px' }"
          @close="closeCard"
        />
      </div>
    </Teleport>
  </div>
</template>

<style scoped>
.vi {
  position: relative;
  display: flex;
  flex: 1;
  width: 100%;
  height: 100%;
  min-width: 0;
}
.vi > input {
  flex: 1;
  min-width: 0;
}
/* the text is drawn by the layer above; the input keeps the caret, the selection and the scrolling */
.vi > input.layered {
  color: transparent;
  caret-color: var(--text);
}
.vi > input.layered::selection {
  color: transparent;
}
.mirror {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  box-sizing: border-box;
  border-style: solid;
  border-color: transparent;
  overflow: hidden;
  pointer-events: none;
  color: var(--text);
  font-size: inherit;
}
.line {
  flex: none;
  white-space: pre;
}
/* the boxes must not change the width of any character, or the caret drifts from the text */
.mirror .var {
  padding: 0;
  border-radius: 2px;
}
.mirror .var.hot {
  background: var(--bg-selected);
}
</style>
