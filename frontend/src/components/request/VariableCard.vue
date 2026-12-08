<script setup lang="ts">
// The card shown when the pointer rests on a {{variable}} in the URL: its value and where it comes from, editable in place; for one
// that is not defined anywhere, a value field and where to keep it (the active environment, the collection, or the workspace globals).
import { computed, nextTick, onMounted, ref } from 'vue';
import type { VariableHome, VisibleVariable } from '../../api';
import { toast, toastError, openModal } from '../../stores/ui';
import { setVariable } from '../../stores/workspace';
import Segmented from '../ui/Segmented.vue';

export interface Home {
  kind: VariableHome;
  id: string;
  label: string;
}

const props = defineProps<{ name: string; info: VisibleVariable | undefined; homes: Home[]; autofocus?: boolean }>();
const emit = defineEmits<{ close: [] }>();

const dynamic = computed(() => props.name.startsWith('$'));
const value = ref(props.info?.value ?? '');
const home = ref(props.homes[0] ? `${props.homes[0].kind}:${props.homes[0].id}` : '');
const saving = ref(false);
const field = ref<HTMLInputElement | null>(null);

const KIND_LABEL: Record<VariableHome, string> = { environment: 'Environment', collection: 'Collection', globals: 'Globals' };
const homeOptions = computed(() => props.homes.map((h) => ({ value: `${h.kind}:${h.id}`, label: h.kind === 'globals' ? 'Globals' : h.label })));
const changed = computed(() => (props.info ? value.value !== props.info.value : true));

onMounted(() => {
  if (props.autofocus) nextTick(() => field.value?.focus());
});

async function save() {
  if (saving.value || dynamic.value || !changed.value) return;
  let kind: VariableHome;
  let id: string;
  let where: string;
  if (props.info) {
    kind = props.info.kind;
    id = props.info.ownerId;
    where = props.info.scope;
  } else {
    const h = props.homes.find((x) => `${x.kind}:${x.id}` === home.value);
    if (!h) return;
    kind = h.kind;
    id = h.id;
    where = h.kind === 'globals' ? 'Globals' : h.label;
  }
  saving.value = true;
  try {
    await setVariable(kind, id, props.name, value.value);
    toast(`Saved ${props.name}`, `in ${where}`);
    emit('close');
  } catch (e) {
    toastError(`Could not save ${props.name}`, e);
  } finally {
    saving.value = false;
  }
}

function editAll() {
  emit('close');
  if (props.info?.kind === 'collection') openModal('container', props.info.ownerId);
  else openModal('environments');
}
</script>

<template>
  <div class="var-card" role="dialog" :aria-label="`Variable ${name}`" @keydown.esc.stop.prevent="emit('close')">
    <div class="head">
      <span class="name mono">{{ name }}</span>
      <span v-if="dynamic" class="where">Generated</span>
      <span v-else-if="info?.kind === 'globals'" class="where">Globals</span>
      <span v-else-if="info" class="where">{{ KIND_LABEL[info.kind] }}<span class="vsep" aria-hidden="true" />{{ info.scope }}</span>
      <span v-else class="where warn">Not set</span>
    </div>

    <p v-if="dynamic" class="note">A new value is made up each time the request is sent.</p>
    <template v-else>
      <input
        ref="field"
        v-model="value"
        class="field mono value"
        :type="info?.secret ? 'password' : 'text'"
        spellcheck="false"
        autocomplete="off"
        :placeholder="info ? 'Empty' : 'Value'"
        :aria-label="`Value of ${name}`"
        @keydown.enter.prevent="save"
      />
      <div v-if="!info" class="save-in">
        <span class="label">Save in</span>
        <Segmented v-model="home" :options="homeOptions" small aria-label="Where to save the variable" />
      </div>
      <div class="actions">
        <button class="link" @click="editAll">All variables…</button>
        <button class="btn sm primary" :disabled="saving || !changed" @click="save">{{ info ? 'Save' : 'Set' }}</button>
      </div>
      <p v-if="!info && homes.length === 1 && homes[0].kind === 'globals'" class="note">
        Pick an environment in the top bar to keep it there instead.
      </p>
    </template>
  </div>
</template>

<style scoped>
.var-card {
  position: fixed;
  z-index: 60;
  width: 320px;
  background: var(--bg-raised);
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-menu);
  padding: 10px;
  color: var(--text);
  font-size: var(--fs);
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.head {
  display: flex;
  align-items: baseline;
  gap: 8px;
  min-width: 0;
}
.name {
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.where {
  margin-left: auto;
  flex: none;
  color: var(--text-3);
  font-size: var(--fs-sm);
  max-width: 60%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.where.warn {
  color: var(--warn);
}
.value {
  width: 100%;
}
.save-in {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.save-in .label {
  color: var(--text-3);
  font-size: var(--fs-sm);
  flex: none;
}
.actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.note {
  margin: 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
}
</style>
