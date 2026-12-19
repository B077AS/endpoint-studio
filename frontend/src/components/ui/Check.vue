<script setup lang="ts">
import { mdiCheck } from '@mdi/js';
import { CheckboxIndicator, CheckboxRoot } from 'reka-ui';
import Icon from './Icon.vue';

// A checkbox drawn by us (Reka UI's CheckboxRoot underneath: keyboard, focus, aria), so it looks the same in WebView2 and
// WebKitGTK, which draw a native one differently. Classes and aria-label fall through to the box; inside a <label> a click on the
// text toggles it.
defineProps<{ modelValue?: boolean | null; disabled?: boolean }>();
const emit = defineEmits<{ 'update:modelValue': [value: boolean] }>();
</script>

<template>
  <CheckboxRoot class="check" :model-value="modelValue === true" :disabled="disabled" @update:model-value="(v) => emit('update:modelValue', v === true)">
    <CheckboxIndicator as-child><Icon :path="mdiCheck" :size="12" /></CheckboxIndicator>
  </CheckboxRoot>
</template>
