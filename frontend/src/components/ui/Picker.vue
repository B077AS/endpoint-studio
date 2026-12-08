<script setup lang="ts">
// A dropdown choice (method, body type, auth type, environment…): a button showing the current value, a menu of options.
// Built on Reka's DropdownMenu radio items rather than a native <select>, which WebView2 and WebKitGTK draw differently.
import { mdiChevronDown } from '@mdi/js';
import {
  DropdownMenuContent,
  DropdownMenuPortal,
  DropdownMenuRadioGroup,
  DropdownMenuRadioItem,
  DropdownMenuRoot,
  DropdownMenuTrigger,
  DropdownMenuSeparator,
} from 'reka-ui';
import { computed } from 'vue';
import Icon from './Icon.vue';

export interface PickerOption {
  value: string;
  label: string;
  hint?: string;
  separatorBefore?: boolean;
}

const props = withDefaults(
  defineProps<{ modelValue: string; options: PickerOption[]; placeholder?: string; mono?: boolean; small?: boolean; ariaLabel?: string; align?: 'start' | 'end' }>(),
  { placeholder: 'Choose', mono: false, small: false, ariaLabel: undefined, align: 'start' },
);
const emit = defineEmits<{ 'update:modelValue': [value: string] }>();
// DropdownMenuRoot draws no element, so a class given to <Picker> (width, height) would be lost: it goes to the button instead
defineOptions({ inheritAttrs: false });

const current = computed(() => props.options.find((o) => o.value === props.modelValue));
</script>

<template>
  <DropdownMenuRoot :modal="false">
    <DropdownMenuTrigger class="btn picker" :class="{ mono, sm: small }" :aria-label="ariaLabel" v-bind="$attrs">
      <slot name="label" :option="current">
        <span class="text">{{ current?.label ?? (modelValue || placeholder) }}</span>
      </slot>
      <Icon :path="mdiChevronDown" :size="14" class="chev" />
    </DropdownMenuTrigger>
    <DropdownMenuPortal>
      <DropdownMenuContent class="menu flat" :align="align" :side-offset="4" @close-auto-focus.prevent>
        <DropdownMenuRadioGroup :model-value="modelValue" @update:model-value="(v) => emit('update:modelValue', String(v))">
          <template v-for="o in options" :key="o.value">
            <DropdownMenuSeparator v-if="o.separatorBefore" class="menu-sep" />
            <DropdownMenuRadioItem :value="o.value" class="menu-item" :class="{ mono }">
              <span>{{ o.label }}</span>
              <span v-if="o.hint" class="shortcut">{{ o.hint }}</span>
            </DropdownMenuRadioItem>
          </template>
        </DropdownMenuRadioGroup>
      </DropdownMenuContent>
    </DropdownMenuPortal>
  </DropdownMenuRoot>
</template>

<style scoped>
.picker {
  justify-content: space-between;
  gap: 8px;
  font-weight: 400;
}
.picker .text {
  overflow: hidden;
  text-overflow: ellipsis;
}
.chev {
  flex: none;
  color: var(--text-3);
}
.mono {
  font-family: var(--mono);
}
</style>
