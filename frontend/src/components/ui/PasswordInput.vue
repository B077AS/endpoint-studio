<script setup lang="ts">
// A masked input with our own show/hide button (the web view's built-in one is turned off in components.css: it draws the caret at the
// far end of the field). Attributes go to the input. With secret off it is a plain text input.
import { mdiEyeOffOutline, mdiEyeOutline } from '@mdi/js';
import { ref } from 'vue';
import Icon from './Icon.vue';

defineOptions({ inheritAttrs: false });
withDefaults(defineProps<{ secret?: boolean }>(), { secret: true });
const model = defineModel<string>({ required: true });

const input = ref<HTMLInputElement | null>(null);
const shown = ref(false);

defineExpose({ focus: () => input.value?.focus() });
</script>

<template>
  <div class="pw">
    <input ref="input" v-bind="$attrs" v-model="model" :class="{ eyed: secret }" :type="secret && !shown ? 'password' : 'text'" spellcheck="false" autocomplete="off" />
    <!-- mousedown is cancelled so the focus and the caret stay where they are in the input -->
    <button v-if="secret" type="button" class="btn ghost sm icon eye" :aria-label="shown ? 'Hide' : 'Show'" @mousedown.prevent @click="shown = !shown">
      <Icon :path="shown ? mdiEyeOffOutline : mdiEyeOutline" :size="14" />
    </button>
  </div>
</template>

<style scoped>
.pw {
  position: relative;
  display: flex;
  min-width: 0;
}
.pw input {
  flex: 1;
  min-width: 0;
}
.pw input.eyed {
  padding-right: 32px;
}
.eye {
  position: absolute;
  right: 3px;
  top: 50%;
  transform: translateY(-50%);
  color: var(--text-3);
}
</style>
