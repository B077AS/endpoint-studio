<script setup lang="ts">
import CheckBox from '../ui/Check.vue';
// The check builder: each check is a line of fields (what to look at, where, the condition, the expected value) with its last result.
// No code needed.
import { mdiCheck, mdiClose, mdiPlus } from '@mdi/js';
import type { Check, CheckResult } from '../../api';
import { uid } from '../../util';
import Icon from '../ui/Icon.vue';
import Picker from '../ui/Picker.vue';

const props = defineProps<{ checks: Check[]; results: CheckResult[] | null; soap: boolean }>();

const SOURCES = [
  { value: 'status', label: 'Status code' },
  { value: 'time', label: 'Response time (ms)' },
  { value: 'header', label: 'Header' },
  { value: 'cookie', label: 'Cookie' },
  { value: 'jsonBody', label: 'JSON body' },
  { value: 'xmlBody', label: 'XML body (XPath)' },
  { value: 'body', label: 'Body text' },
  { value: 'size', label: 'Body size (bytes)' },
  { value: 'jsonSchema', label: 'Matches JSON Schema' },
  { value: 'soapFault', label: 'SOAP Fault' },
];

const OPS = [
  { value: 'equals', label: 'equals' },
  { value: 'notEquals', label: 'does not equal' },
  { value: 'contains', label: 'contains' },
  { value: 'notContains', label: 'does not contain' },
  { value: 'matches', label: 'matches regex' },
  { value: 'lt', label: 'is less than' },
  { value: 'lte', label: 'is at most' },
  { value: 'gt', label: 'is greater than' },
  { value: 'gte', label: 'is at least' },
  { value: 'between', label: 'is between' },
  { value: 'in', label: 'is one of' },
  { value: 'exists', label: 'exists' },
  { value: 'notExists', label: 'does not exist' },
  { value: 'empty', label: 'is empty' },
  { value: 'notEmpty', label: 'is not empty' },
  { value: 'typeIs', label: 'has type' },
  { value: 'lengthIs', label: 'has length' },
];

const NEEDS_PATH = new Set(['header', 'cookie', 'jsonBody', 'xmlBody', 'jsonSchema']);
const NO_EXPECTED = new Set(['exists', 'notExists', 'empty', 'notEmpty']);

function pathPlaceholder(source: string): string {
  return ({ header: 'Content-Type', cookie: 'session', jsonBody: '$.data.id', xmlBody: '//ns:Result', jsonSchema: '$ (whole body)' } as Record<string, string>)[source] ?? '';
}

function expectedPlaceholder(c: Check): string {
  if (c.source === 'jsonSchema') return '{ "type": "object", "required": ["id"] }';
  return ({ between: '200..299', in: '200, 201, 204', typeIs: 'string, number, object, array…', matches: '^ch_\\w+$' } as Record<string, string>)[c.op] ?? '';
}

function add() {
  props.checks.push({ id: uid(), enabled: true, source: 'status', path: '', op: 'equals', expected: '200' });
}

function result(c: Check): CheckResult | undefined {
  return props.results?.find((r) => r.id === c.id);
}

function setSource(c: Check, source: string) {
  c.source = source;
  if (source === 'jsonSchema') c.op = 'valid';
  else if (source === 'soapFault') c.op = 'notExists';
  else if (c.op === 'valid') c.op = 'equals';
}
</script>

<template>
  <div class="checks">
    <!-- Each check reads as a line of ordinary fields: what to look at, where, the condition, the value. The last result follows
         on the same line when there is room and drops under the fields when the column is narrow. -->
    <ul v-if="checks.length" class="rules">
      <li v-for="c in checks" :key="c.id" class="rule" :class="{ off: c.enabled === false, failed: result(c) && !result(c)!.passed }">
        <CheckBox v-model="c.enabled" class="toggle" aria-label="Run this check" />
        <div class="fields">
          <Picker :model-value="c.source" :options="SOURCES" aria-label="What to check" class="rule-source" @update:model-value="(v) => setSource(c, v)" />
          <input v-if="NEEDS_PATH.has(c.source)" v-model="c.path" class="field mono rule-path" :placeholder="pathPlaceholder(c.source)" spellcheck="false" aria-label="Target" />
          <span v-if="c.source === 'jsonSchema'" class="word">is valid against</span>
          <Picker v-else v-model="c.op" :options="OPS" aria-label="Condition" class="rule-op" />
          <input v-if="!NO_EXPECTED.has(c.op)" v-model="c.expected" class="field mono rule-value" :placeholder="expectedPlaceholder(c)" spellcheck="false" aria-label="Expected value" />
          <span v-if="result(c)" class="outcome" :class="result(c)!.passed ? 'pass' : 'fail'" :title="result(c)!.message ?? result(c)!.actual ?? ''">
            <Icon :path="result(c)!.passed ? mdiCheck : mdiClose" :size="14" />
            <span>{{ result(c)!.passed ? 'Passed' : 'Failed' }}</span>
            <span v-if="result(c)!.message || result(c)!.actual != null" class="got mono">{{ result(c)!.message ?? 'got ' + result(c)!.actual }}</span>
          </span>
        </div>
        <button class="btn ghost sm icon remove" aria-label="Remove check" title="Remove" @click="checks.splice(checks.indexOf(c), 1)"><Icon :path="mdiClose" :size="12" /></button>
      </li>
    </ul>
    <div class="foot">
      <button class="btn sm" @click="add"><Icon :path="mdiPlus" :size="14" />Add check</button>
      <span class="faint">{{ soap ? 'XPath can use the prefixes of the response, like //soap:Body.' : 'JSON paths look like $.data.items[0].id; filters like $..items[?(@.qty > 1)] work.' }}</span>
    </div>
  </div>
</template>

<style scoped>
.checks {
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
  align-items: flex-start;
  gap: 10px;
  padding: 8px 6px 8px 10px;
  border-top: 1px solid var(--border);
}
.rule:first-child {
  border-top: 0;
}
.rule.failed {
  background: var(--danger-bg);
}
/* the checkbox and the remove button line up with the first row of fields */
.toggle {
  flex: none;
  margin-top: calc((var(--control) - 14px) / 2);
}
.remove {
  flex: none;
  margin-top: calc((var(--control) - 24px) / 2);
  color: var(--text-3);
}
/* the fields of a row on a grid, so they line up from row to row: one line when the section is wide, two when it is narrow
   (what and where, then the condition, the value and the result), the same for every row */
.fields {
  flex: 1;
  min-width: 0;
  display: grid;
  grid-template-columns: 160px minmax(0, 1.3fr) 140px minmax(0, 1fr) minmax(0, 0.9fr);
  grid-template-areas: 'src path op val out';
  align-items: center;
  gap: 6px;
}
@container (max-width: 699px) {
  .fields {
    grid-template-columns: 160px minmax(0, 1fr) minmax(0, 0.9fr);
    grid-template-areas: 'src path path' 'op val out';
  }
}
.rule.off .fields {
  opacity: 0.55;
}
:deep(.rule-source) {
  grid-area: src;
  width: 100%;
}
:deep(.rule-op) {
  grid-area: op;
  width: 100%;
}
.rule-path {
  grid-area: path;
  min-width: 0;
}
.rule-value {
  grid-area: val;
  min-width: 0;
}
.word {
  grid-area: op;
  color: var(--text-2);
  font-size: var(--fs-sm);
  padding: 0 4px;
}
/* the result: after the fields when there is room, else on its own line under them */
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
  color: inherit;
  opacity: 0.85;
}
.foot {
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: var(--fs-sm);
}
</style>
