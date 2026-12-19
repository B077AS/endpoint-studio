<script setup lang="ts">
import Check from '../ui/Check.vue';
// Environments and the globals: a list on the left, the chosen one's variables on the right. Secret values live in the OS keystore.
// An environment can be protected: sending to it asks first (production safety).
import { mdiPlus } from '@mdi/js';
import { computed, onMounted, ref, watch } from 'vue';
import { ENV_COLORS } from '../../accents';
import { api, type Environment, type Variable } from '../../api';
import { confirmDialog, promptDialog, toast, toastError } from '../../stores/ui';
import { loadEnvironments, refreshWorkspace, setActiveEnvironment, ws } from '../../stores/workspace';
import { clone } from '../../util';
import Icon from '../ui/Icon.vue';
import Modal from '../ui/Modal.vue';
import VariablesTable from './VariablesTable.vue';

const emit = defineEmits<{ 'update:open': [open: boolean] }>();

const GLOBALS_NOTE = 'Globals are visible to every request in this workspace, under the environment and collection variables.';
const ENV_NOTE = 'Use these as {{name}} in URLs, headers, bodies and auth. The active environment wins over collection variables and globals.';

const selected = ref<string>('globals');
const draft = ref<{ name: string; color: string | null; isProtected: boolean; variables: Variable[] } | null>(null);
const original = ref('');

const current = computed<Environment | null>(() => ws.environments.find((e) => e.id === selected.value) ?? null);
const dirty = computed(() => draft.value != null && JSON.stringify(draft.value) !== original.value);

function load() {
  if (selected.value === 'globals') {
    draft.value = { name: 'Globals', color: null, isProtected: false, variables: clone(ws.current?.globals ?? []) };
  } else if (current.value) {
    draft.value = { name: current.value.name, color: current.value.color ?? null, isProtected: current.value.isProtected, variables: clone(current.value.variables) };
  } else {
    draft.value = null;
  }
  original.value = JSON.stringify(draft.value);
}

onMounted(() => {
  if (ws.activeEnvId) selected.value = ws.activeEnvId;
  load();
});

async function choose(id: string) {
  if (dirty.value && !(await confirmDialog('Discard changes?', 'The changes to this environment are not saved.', 'Discard', true))) return;
  selected.value = id;
  load();
}

async function save() {
  if (!draft.value || !ws.current) return;
  const vars = draft.value.variables.filter((v) => v.key.trim() !== '');
  try {
    if (selected.value === 'globals') {
      await api.setGlobals(ws.current.id, vars);
      await refreshWorkspace();
    } else {
      await api.updateEnvironment({ id: selected.value, name: draft.value.name.trim() || 'Untitled', color: draft.value.color, isProtected: draft.value.isProtected, variables: vars });
      await loadEnvironments();
    }
    load();
    toast('Saved');
  } catch (e) {
    toastError('Could not save', e);
  }
}

async function create() {
  const name = await promptDialog('New environment', '', 'Create', 'staging');
  if (!name || !ws.current) return;
  try {
    const env = await api.createEnvironment(ws.current.id, name, ENV_COLORS[ws.environments.length % ENV_COLORS.length]);
    await loadEnvironments();
    selected.value = env.id;
    load();
  } catch (e) {
    toastError('Could not create the environment', e);
  }
}

async function duplicate() {
  if (!current.value) return;
  const copy = await api.duplicateEnvironment(current.value.id);
  await loadEnvironments();
  selected.value = copy.id;
  load();
}

async function remove() {
  if (!current.value) return;
  if (!(await confirmDialog('Delete environment?', `"${current.value.name}" and its variables will be deleted.`, 'Delete', true))) return;
  const id = current.value.id;
  await api.deleteEnvironment(id);
  if (ws.activeEnvId === id) await setActiveEnvironment(null);
  await loadEnvironments();
  selected.value = 'globals';
  load();
}

watch(() => ws.current?.id, () => {
  selected.value = 'globals';
  load();
});
</script>

<template>
  <Modal :open="true" title="Environments" width="1040px" height="640px" @update:open="(o) => emit('update:open', o)">
    <div class="layout">
      <nav class="list" aria-label="Environments">
        <button class="env" :class="{ on: selected === 'globals' }" @click="choose('globals')">
          <span class="env-square" style="background: var(--text-3)" />Globals
        </button>
        <button v-for="e in ws.environments" :key="e.id" class="env" :class="{ on: selected === e.id }" @click="choose(e.id)">
          <span class="env-square" :style="{ background: e.color || 'var(--text-3)' }" />
          <span class="ename">{{ e.name }}</span>
          <span v-if="e.id === ws.activeEnvId" class="tag">active</span>
          <span v-else-if="e.isProtected" class="tag">protected</span>
        </button>
        <button class="btn sm new" @click="create"><Icon :path="mdiPlus" :size="14" />New environment</button>
      </nav>
      <div v-if="draft" class="detail">
        <div class="head">
          <input v-if="selected !== 'globals'" v-model="draft.name" class="field name" aria-label="Environment name" />
          <h3 v-else>Globals</h3>
          <div v-if="selected !== 'globals'" class="colors" role="radiogroup" aria-label="Colour">
            <button v-for="c in ENV_COLORS" :key="c" class="color" :class="{ on: draft.color === c }" :style="{ background: c }" :aria-label="`Colour ${c}`" @click="draft.color = c" />
          </div>
          <label v-if="selected !== 'globals'" class="row-label protect">
            <Check v-model="draft.isProtected" /> Ask before sending (protected)
          </label>
        </div>
        <p class="faint small">
          {{ selected === 'globals' ? GLOBALS_NOTE : ENV_NOTE }}
        </p>
        <VariablesTable v-model:variables="draft.variables" />
        <div class="notes">
          <div><b>Lookup order</b><br />Request values → environment → collection → globals. Hover a variable in a request to see where its value comes from.</div>
          <div><b>Secrets</b><br />Kept in the OS keystore, masked here, never written to the database or exports.</div>
          <div><b>Built-in values</b><br /><span class="mono">$guid $timestamp $isoTimestamp $randomInt $randomEmail</span> and more, made fresh on every send.</div>
        </div>
      </div>
    </div>
    <template #footer>
      <template v-if="selected !== 'globals' && current">
        <button class="btn" @click="setActiveEnvironment(current.id)">Use this environment</button>
        <button class="btn" @click="duplicate">Duplicate</button>
        <button class="btn danger-text" @click="remove">Delete</button>
      </template>
      <div style="flex: 1" />
      <button class="btn" :disabled="!dirty" @click="load">Revert</button>
      <button class="btn primary" :disabled="!dirty" @click="save">Save</button>
    </template>
  </Modal>
</template>

<style scoped>
.layout {
  display: flex;
  flex: 1;
  min-height: 0;
}
.list {
  width: 230px;
  flex: none;
  border-right: 1px solid var(--border);
  padding: 10px 8px;
  display: flex;
  flex-direction: column;
  gap: 1px;
  background: var(--bg-side);
  overflow: auto;
}
.env {
  display: flex;
  align-items: center;
  gap: 8px;
  border: 0;
  background: none;
  padding: 7px 10px;
  border-radius: var(--radius);
  color: var(--text-2);
  cursor: pointer;
  text-align: left;
}
.env.on {
  background: var(--bg-selected);
  color: var(--text);
}
.ename {
  flex: 1;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.tag {
  font-size: 11px;
  color: var(--text-3);
}
.new {
  margin-top: 8px;
  align-self: flex-start;
}
.detail {
  flex: 1;
  min-width: 0;
  overflow: auto;
  padding: 16px 20px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.head {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
}
.head h3 {
  margin: 0;
}
.name {
  font-size: calc(var(--fs) + 2px);
  font-weight: 600;
  width: 240px;
}
.colors {
  display: flex;
  gap: 6px;
}
.color {
  width: 16px;
  height: 16px;
  border: 0;
  border-radius: 2px;
  cursor: pointer;
  padding: 0;
}
.color.on {
  outline: 2px solid var(--text);
  outline-offset: 1px;
}
.protect {
  margin-left: auto;
}
.small {
  font-size: var(--fs-sm);
  margin: 0;
}
.notes {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 16px;
  color: var(--text-2);
  font-size: var(--fs-sm);
  line-height: 1.5;
}
.notes > div {
  border-top: 1px solid var(--border);
  padding-top: 10px;
}
.notes b {
  color: var(--text);
  font-weight: 600;
}
</style>
