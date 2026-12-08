<script setup lang="ts">
// Hosts the modal that is open (only one at a time).
import { closeModal, ui } from '../../stores/ui';
import CodeModal from './CodeModal.vue';
import ContainerModal from './ContainerModal.vue';
import CookiesModal from './CookiesModal.vue';
import EnvironmentsModal from './EnvironmentsModal.vue';
import ImportModal from './ImportModal.vue';
import SettingsModal from './SettingsModal.vue';

function onOpen(open: boolean) {
  if (!open) closeModal();
}
</script>

<template>
  <SettingsModal v-if="ui.modal === 'settings'" @update:open="onOpen" />
  <EnvironmentsModal v-else-if="ui.modal === 'environments'" @update:open="onOpen" />
  <CookiesModal v-else-if="ui.modal === 'cookies'" @update:open="onOpen" />
  <ContainerModal v-else-if="ui.modal === 'container'" :item-id="String(ui.modalArg)" @update:open="onOpen" />
  <CodeModal v-else-if="ui.modal === 'code'" @update:open="onOpen" />
  <ImportModal v-else-if="ui.modal === 'import'" :arg="ui.modalArg" @update:open="onOpen" />
</template>
