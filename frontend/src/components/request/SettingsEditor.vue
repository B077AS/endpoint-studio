<script setup lang="ts">
// This request's own settings; each one left at "Default" follows Settings → Requests.
import { computed } from 'vue';
import type { RequestSettings } from '../../api';
import { ws } from '../../stores/workspace';
import Picker from '../ui/Picker.vue';

const props = defineProps<{ settings: RequestSettings }>();
const d = computed(() => ws.settings?.requests);

function tri(value: boolean | null | undefined): string {
  return value == null ? 'default' : value ? 'on' : 'off';
}

function setTri(key: keyof RequestSettings, v: string) {
  (props.settings as Record<string, unknown>)[key] = v === 'default' ? null : v === 'on';
}

function triOptions(defaultValue: boolean | undefined, on = 'On', off = 'Off') {
  return [
    { value: 'default', label: `Default (${defaultValue ? on : off})` },
    { value: 'on', label: on },
    { value: 'off', label: off },
  ];
}

const AUTO = ['Host', 'User-Agent', 'Accept', 'Accept-Encoding', 'Connection', 'Content-Type', 'Content-Length'];
const autoOff = computed(() => new Set((props.settings.autoHeaders ?? '').split(',').map((s) => s.trim().toLowerCase()).filter(Boolean)));

function toggleAuto(name: string, on: boolean) {
  const set = new Set(autoOff.value);
  if (on) set.delete(name.toLowerCase());
  else set.add(name.toLowerCase());
  props.settings.autoHeaders = AUTO.filter((a) => set.has(a.toLowerCase())).join(',') || null;
}
</script>

<template>
  <div class="settings">
    <div class="row">
      <span class="label">Timeout</span>
      <div class="inline">
        <input
          class="field mono num"
          type="number"
          min="0"
          :value="settings.timeoutMs ?? ''"
          :placeholder="String(d?.timeoutMs ?? 0)"
          aria-label="Timeout in milliseconds"
          @input="settings.timeoutMs = ($event.target as HTMLInputElement).value === '' ? null : Number(($event.target as HTMLInputElement).value)"
        />
        <span class="faint">ms (0 = no limit)</span>
      </div>
    </div>
    <div class="row">
      <span class="label">Follow redirects</span>
      <Picker :model-value="tri(settings.followRedirects)" :options="triOptions(d?.followRedirects)" @update:model-value="(v) => setTri('followRedirects', v)" />
    </div>
    <div class="row">
      <span class="label">At most</span>
      <div class="inline">
        <input class="field mono num" type="number" min="1" max="100" :value="settings.maxRedirects ?? ''" :placeholder="String(d?.maxRedirects ?? 10)"
               aria-label="Maximum redirects" @input="settings.maxRedirects = ($event.target as HTMLInputElement).value === '' ? null : Number(($event.target as HTMLInputElement).value)" />
        <span class="faint">redirects</span>
      </div>
    </div>
    <div class="row">
      <span class="label">POST after 301/302</span>
      <Picker :model-value="tri(settings.keepMethodOnRedirect)" :options="triOptions(d?.keepMethodOnRedirect, 'Keep POST', 'Switch to GET')" @update:model-value="(v) => setTri('keepMethodOnRedirect', v)" />
    </div>
    <div class="row">
      <span class="label">Authorization on other hosts</span>
      <Picker :model-value="tri(settings.forwardAuthOnRedirect)" :options="triOptions(d?.forwardAuthOnRedirect, 'Keep it', 'Drop it')" @update:model-value="(v) => setTri('forwardAuthOnRedirect', v)" />
    </div>
    <div class="row">
      <span class="label">Verify TLS certificates</span>
      <Picker :model-value="tri(settings.verifyTls)" :options="triOptions(d?.verifyTls)" @update:model-value="(v) => setTri('verifyTls', v)" />
    </div>
    <div class="row">
      <span class="label">HTTP version</span>
      <Picker
        :model-value="settings.httpVersion ?? 'default'"
        :options="[{ value: 'default', label: `Default (${d?.httpVersion === '2' ? 'HTTP/2' : 'HTTP/1.1'})` }, { value: '1.1', label: 'HTTP/1.1' }, { value: '2', label: 'HTTP/2' }]"
        @update:model-value="(v) => (settings.httpVersion = v === 'default' ? null : v)"
      />
    </div>
    <div class="row">
      <span class="label">Encode the URL</span>
      <Picker :model-value="tri(settings.encodeUrl)" :options="triOptions(d?.encodeUrl, 'Encode illegal characters', 'Send exactly as typed')" @update:model-value="(v) => setTri('encodeUrl', v)" />
    </div>
    <div class="row">
      <span class="label">Cookie jar</span>
      <Picker :model-value="tri(settings.cookieJar)" :options="triOptions(d?.cookieJar, 'Send and store cookies', 'Ignore the jar')" @update:model-value="(v) => setTri('cookieJar', v)" />
    </div>
    <div class="row">
      <span class="label">Automatic headers</span>
      <div class="autos">
        <label v-for="a in AUTO" :key="a" class="row-label">
          <input type="checkbox" class="check" :checked="!autoOff.has(a.toLowerCase())" @change="toggleAuto(a, ($event.target as HTMLInputElement).checked)" />
          <span class="mono">{{ a }}</span>
        </label>
      </div>
    </div>
  </div>
</template>

<style scoped>
.settings {
  display: flex;
  flex-direction: column;
  gap: 8px;
  max-width: 720px;
}
.row {
  display: grid;
  grid-template-columns: 200px minmax(0, 1fr);
  gap: 12px;
  align-items: center;
}
.row :deep(.btn.picker) {
  width: 300px;
}
.label {
  color: var(--text-2);
}
.inline {
  display: flex;
  align-items: center;
  gap: 8px;
}
.num {
  width: 120px;
}
.autos {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 16px;
  font-size: var(--fs-sm);
}
</style>
