<script setup lang="ts">
// Settings → Updates: the release notes of the installed version and, when there is one, of the newer release (from GitHub). The box
// takes all the room the page has left and scrolls inside itself, so the page of the modal never scrolls.
import { mdiArrowExpand, mdiOpenInNew, mdiRefresh } from '@mdi/js';
import { computed, onMounted, ref, watch } from 'vue';
import { api } from '../../api';
import { parseMarkdown } from '../../markdown';
import { toastError } from '../../stores/ui';
import { loadNotes, notes, updates } from '../../stores/updates';
import Icon from '../ui/Icon.vue';
import Modal from '../ui/Modal.vue';
import Segmented from '../ui/Segmented.vue';
import ReleaseBody from './ReleaseBody.vue';

const target = computed(() => updates.ready || (updates.available ? updates.latest : ''));
const tabs = computed(() => {
  const list = [{ value: updates.current, label: `This version ${updates.current}` }];
  if (target.value && target.value !== updates.current) list.push({ value: target.value, label: `Available ${target.value}` });
  return list;
});
const picked = ref('');
const shown = computed(() => (tabs.value.some((t) => t.value === picked.value) ? picked.value : tabs.value[tabs.value.length - 1].value));
watch(target, () => (picked.value = ''));

const release = computed(() => notes.releases.find((r) => r.version === shown.value) ?? null);
const blocks = computed(() => (release.value?.body.trim() ? parseMarkdown(release.value.body) : []));
const published = computed(() => (release.value?.date ? new Date(release.value.date).toLocaleDateString(undefined, { year: 'numeric', month: 'long', day: 'numeric' }) : ''));

// nothing to read (could not load, or no notes for this version): one quiet row under the table instead of a tall empty box
const compact = computed(() => !notes.loading && (!!notes.error || !blocks.value.length));

const reading = ref(false);

onMounted(() => void loadNotes());

async function open(url: string) {
  try {
    await api.openExternal(url);
  } catch (e) {
    toastError('Could not open the link', e);
  }
}
</script>

<template>
  <div class="notes-wrap" :class="{ compact }">
    <div class="head">
      <h4>Release notes</h4>
      <Segmented v-if="tabs.length > 1" :model-value="shown" :options="tabs" aria-label="Release" @update:model-value="(v) => (picked = v)" />
      <button v-if="blocks.length && !notes.loading && !notes.error" class="btn ghost icon read" title="Read in a larger window" aria-label="Read in a larger window" @click="reading = true"><Icon :path="mdiArrowExpand" :size="14" /></button>
    </div>
    <div class="box">
      <div v-if="notes.loading" class="body"><div v-for="w in [30, 80, 65, 72, 40]" :key="w" class="sk" :style="{ width: w + '%' }" /></div>
      <div v-else-if="notes.error" class="state">
        <span class="msg">{{ notes.error }}</span>
        <button class="btn sm" @click="loadNotes(true)"><Icon :path="mdiRefresh" :size="14" />Try again</button>
      </div>
      <div v-else class="body selectable">
        <template v-if="blocks.length">
          <ReleaseBody :blocks="blocks" />
        </template>
        <p v-else class="faint">{{ release ? 'No release notes were written for this version.' : `There is no published release for ${shown} on GitHub.` }}</p>
      </div>
      <div v-if="release && !notes.loading && !notes.error" class="foot">
        <span>Published {{ published }}</span>
        <span class="grow" />
        <button class="link" @click="open(release.url)"><Icon :path="mdiOpenInNew" :size="13" />View on GitHub</button>
      </div>
    </div>

    <Modal v-model:open="reading" :title="`Release notes ${shown}`" width="760px" height="640px">
      <div class="reader selectable"><ReleaseBody :blocks="blocks" /></div>
      <template #footer>
        <span class="faint">Published {{ published }}</span>
        <span class="grow" />
        <button v-if="release" class="link" @click="open(release.url)"><Icon :path="mdiOpenInNew" :size="13" />View on GitHub</button>
      </template>
    </Modal>
  </div>
</template>

<style scoped>
.notes-wrap {
  flex: 1;
  min-height: 120px;
  display: flex;
  flex-direction: column;
  margin-top: 22px;
}
/* nothing to read: one quiet row under the table instead of an empty box that fills the page */
.notes-wrap.compact {
  flex: none;
  min-height: 0;
}
.notes-wrap.compact .box {
  flex: none;
}
.head {
  display: flex;
  align-items: center;
  margin-bottom: 6px;
}
.head h4 {
  flex: 1;
  margin: 0;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.05em;
  text-transform: uppercase;
  color: var(--text-3);
}
.box {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  border: 1px solid var(--border);
  border-radius: var(--radius);
}
.body {
  flex: 1;
  min-height: 0;
  overflow: auto;
  padding: 14px 16px;
}
.compact .body {
  flex: none;
  padding: 12px 16px;
}
.compact .body p {
  margin: 0;
}
.reader {
  padding: 14px 20px;
  font-size: 14px;
  line-height: 1.55;
}
.read {
  margin-left: 8px;
}
.sk {
  height: 10px;
  margin: 9px 0;
  border-radius: 2px;
  background: var(--bg-selected);
}
.state {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 16px;
}
.msg {
  flex: 1;
  color: var(--text-2);
}
.foot {
  display: flex;
  align-items: center;
  padding: 9px 16px;
  border-top: 1px solid var(--border);
  color: var(--text-3);
  font-size: var(--fs-sm);
}
.grow {
  flex: 1;
}
</style>
