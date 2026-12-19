<script setup lang="ts">
import Check from '../ui/Check.vue';
// "Save values": take something from the response and keep it in a variable for later requests (an id, a token, a Location).
import { mdiAlertCircleOutline, mdiClose, mdiHelpCircleOutline, mdiPlus } from '@mdi/js';
import { onBeforeUnmount, ref, watch } from 'vue';
import type { Capture, CaptureResult } from '../../api';
import { uid } from '../../util';
import Icon from '../ui/Icon.vue';
import Picker from '../ui/Picker.vue';

const props = defineProps<{ captures: Capture[]; results: CaptureResult[] | null }>();

const showHelp = ref(false);
const helpBox = ref<HTMLElement | null>(null);
function away(e: Event) {
  if (!helpBox.value?.contains(e.target as Node)) showHelp.value = false;
}
function esc(e: KeyboardEvent) {
  if (e.key === 'Escape') showHelp.value = false;
}
watch(showHelp, (v) => {
  const m = v ? 'addEventListener' : 'removeEventListener';
  document[m]('mousedown', away);
  document[m]('keydown', esc as EventListener);
});
onBeforeUnmount(() => {
  document.removeEventListener('mousedown', away);
  document.removeEventListener('keydown', esc as EventListener);
});
const EXAMPLE = '{' + '{userId}' + '}';

const SOURCES = [
  { value: 'jsonBody', label: 'JSON body' },
  { value: 'xmlBody', label: 'XML body (XPath)' },
  { value: 'header', label: 'Header' },
  { value: 'cookie', label: 'Cookie' },
  { value: 'status', label: 'Status code' },
  { value: 'body', label: 'Body (regex)' },
];
const SCOPES = [
  { value: 'environment', label: 'Environment' },
  { value: 'collection', label: 'Collection' },
  { value: 'global', label: 'Globals' },
  { value: 'local', label: 'This session only' },
];

function add() {
  props.captures.push({ id: uid(), enabled: true, source: 'jsonBody', path: '$.id', variable: '', scope: 'environment' });
}

function result(c: Capture): CaptureResult | undefined {
  return props.results?.find((r) => r.id === c.id);
}
</script>

<template>
  <div class="captures">
    <!-- Each value reads as a line: where it comes from, the path, the variable it goes into and where that variable lives; the value
         saved last follows when there is room, else it drops under the fields. -->
    <ul v-if="captures.length" class="rules">
      <li v-for="c in captures" :key="c.id" class="rule" :class="{ off: c.enabled === false }">
        <Check v-model="c.enabled" class="toggle" aria-label="Save this value" />
        <div class="fields">
          <Picker v-model="c.source" :options="SOURCES" aria-label="From" class="rule-source" />
          <input v-if="c.source !== 'status'" v-model="c.path" class="field mono rule-path" spellcheck="false" aria-label="Path"
                 :placeholder="c.source === 'header' ? 'Location' : c.source === 'body' ? 'token=(\\w+)' : c.source === 'xmlBody' ? '//ns:Id' : '$.id'" />
          <span class="word word-into">into</span>
          <input v-model="c.variable" class="field mono rule-var" placeholder="variableName" spellcheck="false" aria-label="Variable name" />
          <span class="word word-in">in</span>
          <Picker v-model="c.scope" :options="SCOPES" aria-label="Save in" class="rule-scope" />
          <span v-if="result(c)" class="outcome" :class="result(c)!.value != null ? 'pass' : 'fail'" :title="result(c)!.message ?? result(c)!.value ?? ''">
            <template v-if="result(c)!.value != null"><span>saved</span><span class="got mono">{{ result(c)!.value }}</span></template>
            <template v-else><Icon :path="mdiAlertCircleOutline" :size="14" /><span class="got">{{ result(c)!.message }}</span></template>
          </span>
        </div>
        <button class="btn ghost sm icon remove" aria-label="Remove" title="Remove" @click="captures.splice(captures.indexOf(c), 1)"><Icon :path="mdiClose" :size="12" /></button>
      </li>
    </ul>
    <div class="foot">
      <button class="btn sm" @click="add"><Icon :path="mdiPlus" :size="14" />Add value</button>
      <span class="faint">Use a saved value anywhere as {{ EXAMPLE }}.</span>
      <div ref="helpBox" class="help-wrap">
        <button class="btn ghost sm icon" :aria-expanded="showHelp" aria-label="How saving values works" title="How saving values works" @click="showHelp = !showHelp"><Icon :path="mdiHelpCircleOutline" :size="16" /></button>
        <ol v-if="showHelp" class="help" role="dialog" aria-label="How saving values works">
          <li><b>Take it from the response.</b> Pick where it comes from (JSON body, header, cookie, status code) and the path, for example <span class="mono">$.data[0].id</span>.</li>
          <li><b>Name the variable.</b> Choose where it lives: Environment, Collection, Globals, or this session only.</li>
          <li><b>Send the request.</b> The value is saved every time the request succeeds. Put {{ EXAMPLE }} in a URL, header or body of any later request to use it.</li>
        </ol>
      </div>
    </div>
  </div>
</template>

<style scoped>
.captures {
  container-type: inline-size;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.rules {
  list-style: none;
  margin: 0;
  padding: 0;
  border: 1px solid var(--border);
  border-radius: var(--radius);
}
.rule {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 6px 8px 10px;
  border-top: 1px solid var(--border);
}
.rule:first-child {
  border-top: 0;
}
.toggle {
  flex: none;
}
.remove {
  flex: none;
  color: var(--text-3);
}
/* the fields of a row on a grid, so they line up from row to row: one line when the section is wide, two when it is narrow
   (where it comes from, then where it goes and the value saved), the same for every row */
.fields {
  flex: 1;
  min-width: 0;
  display: grid;
  grid-template-columns: 140px minmax(0, 1.3fr) auto minmax(0, 1fr) auto 130px minmax(0, 0.6fr);
  grid-template-areas: 'src path into var in scope out';
  align-items: center;
  gap: 6px;
}
@container (max-width: 699px) {
  .fields {
    grid-template-columns: 140px minmax(0, 1fr) 140px;
    grid-template-areas: 'src path path' 'into var scope' 'out out out';
  }
  .word-in {
    display: none;
  }
  .word-into {
    justify-self: end;
    padding-right: 4px;
  }
}
.rule.off .fields {
  opacity: 0.55;
}
:deep(.rule-source) {
  grid-area: src;
  width: 100%;
}
:deep(.rule-scope) {
  grid-area: scope;
  width: 100%;
}
.word-into {
  grid-area: into;
}
.word-in {
  grid-area: in;
}
.rule-path {
  grid-area: path;
  min-width: 0;
}
.rule-var {
  grid-area: var;
  min-width: 0;
}
.word {
  color: var(--text-2);
  font-size: var(--fs-sm);
}
.outcome {
  grid-area: out;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  max-width: 100%;
  padding-left: 4px;
  font-size: var(--fs-sm);
  white-space: nowrap;
}
.outcome.pass {
  color: var(--text-2);
}
.outcome.fail {
  color: var(--danger);
}
.got {
  overflow: hidden;
  text-overflow: ellipsis;
  color: var(--text);
}
.outcome.fail .got {
  color: inherit;
}
.help-wrap {
  position: relative;
  margin-left: auto;
}
.help-wrap > .btn {
  color: var(--text-3);
}
.help {
  position: absolute;
  right: 0;
  bottom: calc(100% + 6px);
  z-index: 20;
  width: min(360px, 80vw);
  margin: 0;
  padding: 12px 14px 12px 32px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  background: var(--bg-raised);
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-menu);
  color: var(--text-2);
  font-size: var(--fs-sm);
}
.help b {
  color: var(--text);
  font-weight: 600;
}
.foot {
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: var(--fs-sm);
}
</style>
