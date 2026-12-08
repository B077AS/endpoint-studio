<script setup lang="ts">
// A row of mutually exclusive choices (Pretty | Raw | Hex, Form | XML…).
withDefaults(defineProps<{ modelValue: string; options: { value: string; label: string; disabled?: boolean }[]; small?: boolean; ariaLabel?: string }>(), {
  small: false,
  ariaLabel: undefined,
});
const emit = defineEmits<{ 'update:modelValue': [value: string] }>();
</script>

<template>
  <div class="seg" :class="{ sm: small }" role="group" :aria-label="ariaLabel">
    <button
      v-for="o in options"
      :key="o.value"
      type="button"
      :aria-pressed="o.value === modelValue"
      :disabled="o.disabled"
      @click="emit('update:modelValue', o.value)"
    >
      {{ o.label }}
    </button>
  </div>
</template>
