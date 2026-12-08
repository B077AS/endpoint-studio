<script setup lang="ts">
// The bar under the native title bar: workspace switcher, the command search (Ctrl K), the environment picker and Settings.
import {
  mdiBriefcaseEditOutline,
  mdiBriefcaseOutline,
  mdiBriefcasePlusOutline,
  mdiBriefcaseRemoveOutline,
  mdiChevronDown,
  mdiCogOutline,
  mdiExport,
  mdiMagnify,
  mdiTuneVariant,
} from '@mdi/js';
import {
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuPortal,
  DropdownMenuRoot,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from 'reka-ui';
import { computed } from 'vue';
import { deleteWorkspace, exportWorkspace, newWorkspace, renameWorkspace, switchTo } from '../../actions';
import { openModal, ui } from '../../stores/ui';
import { setActiveEnvironment, ws } from '../../stores/workspace';
import Icon from '../ui/Icon.vue';

const env = computed(() => ws.environments.find((e) => e.id === ws.activeEnvId) ?? null);
</script>

<template>
  <header class="topbar">
    <DropdownMenuRoot :modal="false">
      <DropdownMenuTrigger class="btn ghost workspace" aria-label="Workspace">
        <span class="app">Endpoint Studio</span>
        <span class="sep">/</span>
        <span class="name">{{ ws.current?.name }}</span>
        <Icon :path="mdiChevronDown" :size="14" class="faint" />
      </DropdownMenuTrigger>
      <DropdownMenuPortal>
        <DropdownMenuContent class="menu" align="start" :side-offset="4" @close-auto-focus.prevent>
          <DropdownMenuLabel class="menu-label">Workspaces</DropdownMenuLabel>
          <DropdownMenuItem v-for="w in ws.list" :key="w.id" class="menu-item" :class="{ on: w.id === ws.current?.id }" @select="switchTo(w.id)">
            <Icon :path="mdiBriefcaseOutline" :size="14" class="i" />{{ w.name }}
          </DropdownMenuItem>
          <DropdownMenuSeparator class="menu-sep" />
          <DropdownMenuItem class="menu-item" @select="newWorkspace"><Icon :path="mdiBriefcasePlusOutline" :size="14" class="i" />New workspace…</DropdownMenuItem>
          <DropdownMenuItem class="menu-item" @select="renameWorkspace"><Icon :path="mdiBriefcaseEditOutline" :size="14" class="i" />Rename this workspace…</DropdownMenuItem>
          <DropdownMenuItem class="menu-item" @select="exportWorkspace"><Icon :path="mdiExport" :size="14" class="i" />Export this workspace…</DropdownMenuItem>
          <DropdownMenuItem class="menu-item danger" :disabled="ws.list.length <= 1" @select="deleteWorkspace"><Icon :path="mdiBriefcaseRemoveOutline" :size="14" class="i" />Delete this workspace…</DropdownMenuItem>
        </DropdownMenuContent>
      </DropdownMenuPortal>
    </DropdownMenuRoot>

    <div class="grow" />
    <button class="search" @click="ui.palette = true">
      <Icon :path="mdiMagnify" :size="15" />
      <span>Search requests, environments, actions</span>
      <kbd>Ctrl K</kbd>
    </button>
    <div class="grow" />

    <DropdownMenuRoot :modal="false">
      <DropdownMenuTrigger class="btn env" aria-label="Environment">
        <span class="env-square" :style="{ background: env?.color || 'transparent', border: env ? 'none' : '1px solid var(--border-strong)' }" />
        <span>{{ env ? env.name : 'No environment' }}</span>
        <Icon :path="mdiChevronDown" :size="14" class="faint" />
      </DropdownMenuTrigger>
      <DropdownMenuPortal>
        <DropdownMenuContent class="menu" align="end" :side-offset="4" @close-auto-focus.prevent>
          <DropdownMenuItem class="menu-item" :class="{ on: !env }" @select="setActiveEnvironment(null)">
            <span class="env-square" style="border: 1px solid var(--border-strong)" />No environment
          </DropdownMenuItem>
          <DropdownMenuItem v-for="e in ws.environments" :key="e.id" class="menu-item" :class="{ on: e.id === ws.activeEnvId }" @select="setActiveEnvironment(e.id)">
            <span class="env-square" :style="{ background: e.color || 'var(--text-3)' }" />{{ e.name }}
            <span v-if="e.isProtected" class="shortcut">protected</span>
          </DropdownMenuItem>
          <DropdownMenuSeparator class="menu-sep" />
          <DropdownMenuItem class="menu-item" @select="openModal('environments')"><Icon :path="mdiTuneVariant" :size="14" class="i" />Manage environments… <span class="shortcut">Ctrl E</span></DropdownMenuItem>
        </DropdownMenuContent>
      </DropdownMenuPortal>
    </DropdownMenuRoot>
    <button class="btn ghost icon gear" aria-label="Settings" title="Settings (Ctrl ,)" @click="openModal('settings')"><Icon :path="mdiCogOutline" /></button>
  </header>
</template>

<style scoped>
.topbar {
  height: 40px;
  flex: none;
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 0 8px;
  background: var(--bg-side);
  border-bottom: 1px solid var(--border);
}
/* every control in the bar is 28px high */
.workspace,
.gear {
  height: 28px;
}
.gear {
  width: 28px;
}
.workspace {
  gap: 6px;
  font-weight: 400;
}
.app {
  font-weight: 600;
}
.sep {
  color: var(--text-3);
}
.name {
  color: var(--text-2);
  max-width: 220px;
  overflow: hidden;
  text-overflow: ellipsis;
}
.grow {
  flex: 1;
}
.search {
  width: min(420px, 40vw);
  height: 28px;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 8px 0 10px;
  border: 1px solid var(--border-strong);
  border-radius: var(--radius);
  background: var(--bg-field);
  color: var(--text-3);
  cursor: pointer;
  text-align: left;
}
.search span {
  flex: 1;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.search:hover {
  border-color: var(--text-3);
}
.env {
  height: 28px;
  gap: 8px;
  font-weight: 400;
  max-width: 240px;
}
.env span:nth-child(2) {
  overflow: hidden;
  text-overflow: ellipsis;
}
</style>
