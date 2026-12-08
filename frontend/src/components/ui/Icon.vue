<script setup lang="ts">
// An SVG path from @mdi/js: <Icon :path="mdiSend" />. Only imported icons end up in the bundle.
withDefaults(defineProps<{ path: string; size?: number }>(), { size: 16 });
</script>

<template>
  <svg class="icon" :width="size" :height="size" viewBox="0 0 24 24" aria-hidden="true">
    <path :d="path" fill="currentColor" />
  </svg>
</template>

<style scoped>
.icon {
  flex: none;
}
</style>
