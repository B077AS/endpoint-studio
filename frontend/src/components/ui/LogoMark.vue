<script setup lang="ts">
// The logo (option C "Bracket"): a white capital E on a neutral grey tile, its middle arm free of the spine. The same 48-unit drawing
// as .github/assets/logo.svg and AppIcon.java (which also draws pixel-exact versions of it for the taskbar sizes).
withDefaults(defineProps<{ size?: number }>(), { size: 18 });
</script>

<template>
  <svg class="mark" :width="size" :height="size" viewBox="0 0 48 48" aria-hidden="true" focusable="false">
    <rect width="48" height="48" rx="6" fill="#555555" />
    <g fill="#ffffff">
      <rect x="10" y="6" width="8" height="36" rx="1" />
      <rect x="10" y="6" width="28" height="7.5" rx="1" />
      <rect x="10" y="34.5" width="28" height="7.5" rx="1" />
      <rect x="21.5" y="20.25" width="12.5" height="7.5" rx="1" />
    </g>
  </svg>
</template>

<style scoped>
.mark {
  flex: none;
  display: block;
}
</style>
