<script setup lang="ts">
// The window: top bar, sidebar, and the open request (or the welcome screen). Boots the stores, tells Java when the first screen is
// ready (so the window appears without a blank flash), and handles the global keyboard shortcuts.
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { api } from './api';
import { newRequestIn } from './actions';
import CommandPalette from './components/shell/CommandPalette.vue';
import Dialogs from './components/shell/Dialogs.vue';
import EditMenu from './components/shell/EditMenu.vue';
import Sidebar from './components/shell/Sidebar.vue';
import Splitter from './components/shell/Splitter.vue';
import TabStrip from './components/shell/TabStrip.vue';
import Toasts from './components/shell/Toasts.vue';
import TopBar from './components/shell/TopBar.vue';
import RequestPage from './components/request/RequestPage.vue';
import Welcome from './components/Welcome.vue';
import Modals from './components/modals/Modals.vue';
import { active, closeDoc, editor, flushDrafts, goBack, goForward, restoreOpen, save, send } from './stores/editor';
import { reloadTree } from './stores/tree';
import { openModal, toastError, ui } from './stores/ui';
import { initUpdates } from './stores/updates';
import { loadWorkspaces, ws } from './stores/workspace';

const ready = ref(false);
const failed = ref('');
const sidebarWidth = ref(ws.settings?.sidebarWidth ?? 300);
const page = ref<InstanceType<typeof RequestPage> | null>(null);

async function boot() {
  try {
    await loadWorkspaces();
    await reloadTree();
    await restoreOpen();
  } catch (e) {
    failed.value = e instanceof Error ? e.message : String(e);
    toastError('Endpoint Studio could not load its data', e);
  } finally {
    ready.value = true;
    await nextTick();
    fitSidebar();
    // the UI font may still be loading: measure again once it is there
    void document.fonts.ready.then(fitSidebar);
    sayReady();
    void initUpdates();
  }
}

/**
 * Tells Java the first screen is there. Behind Jolt's placeholder the page counts as visible and is moved into place with its
 * last painted frame, so wait until the content has been painted (the second animation frame comes after the first is drawn).
 * A window that is simply hidden (first run: no placeholder until the theme is known) never runs animation frames: there a
 * timer, and the web view paints the current page when the window appears.
 */
function sayReady() {
  const ready = () => void api.ready().catch(() => {});
  if (document.visibilityState === 'visible') {
    requestAnimationFrame(() => requestAnimationFrame(ready));
  } else {
    setTimeout(ready, 0);
  }
}

/**
 * The narrowest the sidebar may get: wide enough for its footer links (History, Environments, Cookies) at the current font size and
 * density, measured rather than guessed, and never under 240px.
 */
function sidebarMin(): number {
  const links = document.querySelector<HTMLElement>('[data-sidebar] .links');
  if (!links || !links.lastElementChild) return 240;
  // the links keep their natural width (flex: none), so this does not depend on the sidebar's current width
  const needed = links.lastElementChild.getBoundingClientRect().right - links.getBoundingClientRect().left;
  // + some air after the last link, so it never touches the divider
  return Math.max(240, Math.ceil(needed) + 16);
}
function onSidebar(offset: number) {
  sidebarWidth.value = Math.min(520, Math.max(sidebarMin(), offset));
}
/** A width saved earlier, or a larger font, may leave the footer cut off: widen to fit. */
function fitSidebar() {
  const min = sidebarMin();
  if (sidebarWidth.value < min) sidebarWidth.value = min;
}
function saveSidebar() {
  api.setLayout(Math.round(sidebarWidth.value), ws.settings?.splitPercent ?? 50).catch(() => {});
}

function inEditable(e: KeyboardEvent): boolean {
  const t = e.target as HTMLElement | null;
  return !!t && (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.isContentEditable || !!t.closest('.cm-editor'));
}

function keydown(e: KeyboardEvent) {
  const ctrl = e.ctrlKey || e.metaKey;
  const doc = active.value;
  if (ctrl && e.key === 'Enter' && doc) {
    e.preventDefault();
    void send(doc);
  } else if (ctrl && (e.key === 's' || e.key === 'S') && doc) {
    e.preventDefault();
    void save(doc);
  } else if (ctrl && (e.key === 'k' || e.key === 'K' || e.key === 'p' || e.key === 'P')) {
    e.preventDefault();
    ui.palette = true;
  } else if (ctrl && (e.key === 'n' || e.key === 'N')) {
    e.preventDefault();
    void newRequestIn(null, 'http');
  } else if (ctrl && (e.key === 'w' || e.key === 'W') && doc) {
    e.preventDefault();
    void closeDoc(doc.key);
  } else if (ctrl && (e.key === 'l' || e.key === 'L')) {
    e.preventDefault();
    page.value?.focusUrl();
  } else if (ctrl && e.key === ',') {
    e.preventDefault();
    openModal('settings');
  } else if (ctrl && (e.key === 'e' || e.key === 'E')) {
    e.preventDefault();
    openModal('environments');
  } else if (e.altKey && e.key === 'ArrowLeft') {
    e.preventDefault();
    goBack();
  } else if (e.altKey && e.key === 'ArrowRight') {
    e.preventDefault();
    goForward();
  } else if (ctrl && e.key === 'h' && !inEditable(e)) {
    e.preventDefault();
    ui.sidebarMode = ui.sidebarMode === 'history' ? 'collections' : 'history';
  }
}

const hasDoc = computed(() => !!active.value);
/** Settings → Open requests → As tabs: the open requests are a tab strip above the request instead of a group in the sidebar */
const tabsMode = computed(() => ws.settings?.openRequests === 'tabs' && editor.open.length > 0);

// a larger font or the comfortable density makes the footer wider
watch(
  () => [ws.settings?.fontSize, ws.settings?.density],
  () => setTimeout(fitSidebar, 0),
);

onMounted(() => {
  window.addEventListener('keydown', keydown);
  window.addEventListener('beforeunload', flushDrafts);
  void boot();
});
onBeforeUnmount(() => window.removeEventListener('keydown', keydown));
</script>

<template>
  <div class="app">
    <TopBar />
    <div class="body">
      <div class="side" :style="{ width: `${sidebarWidth}px` }">
        <Sidebar />
      </div>
      <Splitter direction="vertical" @move="onSidebar" @done="saveSidebar" />
      <main class="main">
        <template v-if="ready">
          <div class="stack">
            <TabStrip v-if="tabsMode" />
            <div class="doc">
              <RequestPage v-if="hasDoc" ref="page" :key="active!.key" :doc="active!" />
              <Welcome v-else />
            </div>
          </div>
        </template>
        <p v-if="failed" class="failed">{{ failed }}</p>
      </main>
    </div>
    <CommandPalette />
    <Modals />
    <Dialogs />
    <Toasts />
    <EditMenu />
  </div>
</template>

<style scoped>
.app {
  height: 100%;
  display: flex;
  flex-direction: column;
}
.body {
  flex: 1;
  min-height: 0;
  display: flex;
}
.side {
  flex: none;
  min-width: 0;
}
.main {
  flex: 1;
  min-width: 0;
  min-height: 0;
  position: relative;
}
.stack {
  display: flex;
  flex-direction: column;
  height: 100%;
}
.doc {
  flex: 1;
  min-height: 0;
  min-width: 0;
}
.failed {
  position: absolute;
  left: 20px;
  bottom: 20px;
  color: var(--danger);
}
</style>
