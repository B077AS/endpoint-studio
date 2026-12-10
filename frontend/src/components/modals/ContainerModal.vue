<script setup lang="ts">
// Settings of a collection or folder: authentication and headers that the requests inside inherit, variables (collections), notes.
import { mdiTableEdit, mdiTextBoxEditOutline } from '@mdi/js';
import { computed, onMounted, ref } from 'vue';
import { api, type ContainerSpec, type Item } from '../../api';
import { normalizeContainer } from '../../model';
import { reloadTree } from '../../stores/tree';
import { toast, toastError } from '../../stores/ui';
import { clone } from '../../util';
import AuthEditor from '../request/AuthEditor.vue';
import KeyValueTable from '../request/KeyValueTable.vue';
import Icon from '../ui/Icon.vue';
import Modal from '../ui/Modal.vue';
import Section from '../request/Section.vue';
import VariablesTable from './VariablesTable.vue';

const props = defineProps<{ itemId: string }>();
const emit = defineEmits<{ 'update:open': [open: boolean] }>();

const item = ref<Item | null>(null);
const spec = ref<ContainerSpec | null>(null);
const original = ref('');
const name = ref('');
const bulk = ref(false);

onMounted(async () => {
  try {
    item.value = await api.item(props.itemId);
    spec.value = normalizeContainer(item.value.draft ?? item.value.data);
    if (item.value.kind === 'collection' && spec.value.auth.type === 'inherit') spec.value.auth.type = 'none';
    name.value = item.value.name;
    original.value = JSON.stringify(spec.value) + name.value;
  } catch (e) {
    toastError('Could not open the settings', e);
    emit('update:open', false);
  }
});

const dirty = computed(() => spec.value != null && JSON.stringify(spec.value) + name.value !== original.value);

async function save() {
  if (!item.value || !spec.value) return;
  try {
    const data = clone(spec.value);
    data.headers = data.headers.filter((h) => h.key.trim() !== '');
    data.variables = data.variables.filter((v) => v.key.trim() !== '');
    await api.commit(item.value.id, data);
    if (name.value.trim() && name.value.trim() !== item.value.name) await api.renameItem(item.value.id, name.value.trim());
    await reloadTree();
    toast('Saved');
    emit('update:open', false);
  } catch (e) {
    toastError('Could not save', e);
  }
}
</script>

<template>
  <Modal :open="true" :title="item ? `${item.kind === 'collection' ? 'Collection' : 'Folder'} settings` : 'Settings'" width="1040px" height="760px"
         @update:open="(o) => emit('update:open', o)">
    <div v-if="spec && item" class="wrap">
      <input v-model="name" class="field name" aria-label="Name" />
      <p class="faint small">Requests inside {{ item.kind === 'collection' ? 'this collection' : 'this folder' }} use these unless they set their own.</p>
      <Section title="Authorization" storage-key="c-auth" default-open :summary="spec.auth.type">
        <AuthEditor :auth="spec.auth" :allow-inherit="item.kind !== 'collection'" :item-id="item.id" />
      </Section>
      <Section title="Headers" storage-key="c-headers" :default-open="spec.headers.length > 0" :summary="spec.headers.map((h) => h.key).filter(Boolean).join(', ') || 'none'">
        <template #actions="{ open }"><button v-if="open" class="link" @click="bulk = !bulk"><Icon :path="bulk ? mdiTableEdit : mdiTextBoxEditOutline" :size="14" />{{ bulk ? 'Table' : 'Bulk edit' }}</button></template>
        <KeyValueTable v-model:rows="spec.headers" v-model:bulk="bulk" key-placeholder="Header" />
        <p class="faint small top-gap">A request header with the same name replaces one from here.</p>
      </Section>
      <Section v-if="item.kind === 'collection'" title="Variables" storage-key="c-vars" default-open :summary="spec.variables.map((v) => v.key).filter(Boolean).join(', ') || 'none'">
        <VariablesTable v-model:variables="spec.variables" />
      </Section>
      <Section title="Description" storage-key="c-desc" :default-open="!!spec.description" :summary="spec.description.split('\n')[0] || 'none'">
        <textarea v-model="spec.description" class="field notes" rows="6" placeholder="What these requests are for, how to get credentials…" />
      </Section>
    </div>
    <template #footer>
      <div style="flex: 1" />
      <button class="btn" @click="emit('update:open', false)">Cancel</button>
      <button class="btn primary" :disabled="!dirty" @click="save">Save</button>
    </template>
  </Modal>
</template>

<style scoped>
.wrap {
  padding: 16px 20px;
  display: flex;
  flex-direction: column;
  gap: 12px;
  overflow: auto;
}
/* when the sections open and the page scrolls, nothing may be squeezed to make room */
.wrap > * {
  flex: none;
}
.top-gap {
  margin-top: 8px;
}
.name {
  width: 100%;
  max-width: 460px;
  height: 40px;
  padding: 0 12px;
  font-size: calc(var(--fs) + 2px);
  font-weight: 600;
}
.small {
  margin: 0;
  font-size: var(--fs-sm);
}
.notes {
  width: 100%;
}
</style>
