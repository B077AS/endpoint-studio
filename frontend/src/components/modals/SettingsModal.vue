<script setup lang="ts">
import Check from '../ui/Check.vue';
// Settings: Appearance (as approved in the mockups), Requests, Network, Certificates, Data, Shortcuts, About. Changes apply right away
// and are saved on this computer.
import {
  mdiCertificateOutline,
  mdiAlertCircleOutline,
  mdiCheck,
  mdiDownloadOutline,
  mdiRefresh,
  mdiRestart,
  mdiDatabaseOutline,
  mdiDeleteOutline,
  mdiApplicationOutline,
  mdiBugOutline,
  mdiDesktopTowerMonitor,
  mdiFolderOutline,
  mdiGithub,
  mdiInformationOutline,
  mdiLanguageJava,
  mdiLinux,
  mdiMicrosoftWindows,
  mdiOpenInNew,
  mdiPackageVariantClosed,
  mdiShieldKeyOutline,
  mdiTagOutline,
  mdiKeyboardOutline,
  mdiLanConnect,
  mdiMinus,
  mdiPaletteOutline,
  mdiPlus,
  mdiSwapHorizontal,
} from '@mdi/js';
import { computed, onMounted, reactive, ref, watch } from 'vue';
import { ACCENTS } from '../../accents';
import { api, type Settings } from '../../api';
import { confirmDialog, toast, toastError, ui } from '../../stores/ui';
import { checkForUpdate, downloadUpdate, restartToUpdate, updates } from '../../stores/updates';
import { saveSettings, ws } from '../../stores/workspace';
import { adoptSettings, appearance, fontAvailable, scheme } from '../../theme';
import { clone, debounce } from '../../util';
import Icon from '../ui/Icon.vue';
import LogoMark from '../ui/LogoMark.vue';
import Modal from '../ui/Modal.vue';
import PasswordInput from '../ui/PasswordInput.vue';
import Picker from '../ui/Picker.vue';
import Segmented from '../ui/Segmented.vue';
import CertificatesSettings from './CertificatesSettings.vue';
import UpdateNotes from './UpdateNotes.vue';

const emit = defineEmits<{ 'update:open': [open: boolean] }>();

const SECTIONS = [
  { id: 'appearance', label: 'Appearance', icon: mdiPaletteOutline },
  { id: 'requests', label: 'Requests', icon: mdiSwapHorizontal },
  { id: 'network', label: 'Network & proxy', icon: mdiLanConnect },
  { id: 'certificates', label: 'Certificates', icon: mdiCertificateOutline },
  { id: 'data', label: 'Data & history', icon: mdiDatabaseOutline },
  { id: 'shortcuts', label: 'Shortcuts', icon: mdiKeyboardOutline },
  { id: 'updates', label: 'Updates', icon: mdiRefresh },
  { id: 'about', label: 'About', icon: mdiInformationOutline },
];

const s = reactive<Settings>(clone(ws.settings!));
const info = ref<{ os: string; java: string; version: string; jolt: string; dataDir: string } | null>(null);

// ---- updates
const updateState = computed(() => {
  const u = updates;
  if (!u.supported) return { icon: mdiInformationOutline, tone: '', title: 'Updates are not available here', text: u.reason || 'This one was started from a build folder.' };
  if (u.ready) return { icon: mdiCheck, tone: 'warn', title: `Version ${u.ready} is ready to install`, text: 'It is installed when Endpoint Studio restarts. Your open requests come back as they were.' };
  if (u.downloading) return { icon: mdiDownloadOutline, tone: '', title: `Downloading ${u.latest}…`, text: 'You can keep working. Nothing changes until you restart.' };
  if (u.available) return { icon: mdiDownloadOutline, tone: 'warn', title: `Version ${u.latest} is available`, text: `You have ${u.current}. Downloading does not change anything until you restart.` };
  if (u.checking) return { icon: mdiRefresh, tone: '', title: 'Looking for updates…', text: 'Asking GitHub for the latest release.' };
  if (u.error) return { icon: mdiAlertCircleOutline, tone: 'bad', title: 'Could not check for updates', text: 'Check your connection or proxy settings and try again.' };
  if (u.lastChecked) return { icon: mdiCheck, tone: '', title: 'You are up to date', text: `Endpoint Studio ${u.current} is the newest release.` };
  return { icon: mdiRefresh, tone: '', title: 'Not checked yet', text: 'Look for a newer release of Endpoint Studio.' };
});
const updateRows = computed(() => {
  const u = updates;
  const latest = u.ready ? ['Downloaded', u.ready] : ['Latest release', u.available ? u.latest : u.checking ? '…' : u.lastChecked && !u.error ? u.current : 'Not checked'];
  const rows: [string, string, boolean][] = [['Installed', u.current || 'dev', true]];
  if (u.supported) rows.push([latest[0], latest[1], latest[1] !== 'Not checked'], ['Last checked', u.lastChecked ? new Date(u.lastChecked).toLocaleString() : 'Never', false]);
  return rows;
});
const updatePercent = computed(() => (updates.total ? Math.round((updates.received / updates.total) * 100) : 0));
const megabytes = (n: number) => (n / 1048576).toFixed(1);

// ---- about
const REPOSITORY = 'https://github.com/B077AS/endpoint-studio';
const LINKS = [
  { icon: mdiGithub, label: 'GitHub', url: REPOSITORY },
  { icon: mdiPackageVariantClosed, label: 'Releases', url: REPOSITORY + '/releases' },
  { icon: mdiBugOutline, label: 'Report an issue', url: REPOSITORY + '/issues' },
];
const systemRows = computed(() => {
  const os = info.value?.os ?? '';
  return [
    { icon: mdiTagOutline, label: 'Version', value: info.value?.version ?? '', mono: true },
    { icon: os.startsWith('Windows') ? mdiMicrosoftWindows : os.startsWith('Linux') ? mdiLinux : mdiDesktopTowerMonitor, label: 'Operating system', value: os, mono: false },
    { icon: mdiLanguageJava, label: 'Java runtime', value: info.value?.java ?? '', mono: false },
    { icon: mdiApplicationOutline, label: 'Jolt', value: info.value?.jolt ?? '', mono: true },
    { icon: mdiFolderOutline, label: 'Data folder', value: info.value?.dataDir ?? '', mono: true },
    { icon: mdiShieldKeyOutline, label: 'Secrets', value: ws.secretsPersistent ? 'OS keystore' : 'Memory only (no OS keystore)', mono: false },
  ];
});
async function openLink(url: string) {
  try {
    await api.openExternal(url);
  } catch (e) {
    toastError('Could not open the link', e);
  }
}
const proxyPassword = ref('');
const hasProxyPassword = ref(false);

const persist = debounce(async () => {
  try {
    const saved = await saveSettings(clone(s));
    adoptSettings(saved);
  } catch (e) {
    toastError('Could not save the settings', e);
  }
}, 300);
watch(s, persist, { deep: true });

// appearance changes are shown at once, before the save round trip
watch(() => [s.preference, s.accent, s.density, s.fontSize, s.codeFont, s.coloredMethods], () => {
  appearance.preference = s.preference;
  appearance.accent = s.accent;
  appearance.density = s.density;
  appearance.fontSize = s.fontSize;
  appearance.codeFont = s.codeFont;
  appearance.coloredMethods = s.coloredMethods;
});

onMounted(async () => {
  info.value = await api.info().catch(() => null);
  hasProxyPassword.value = (await api.hasSecret('proxy/password').catch(() => ({ has: false }))).has;
});

const FONTS = ['JetBrains Mono', 'Cascadia Code', 'Consolas', 'Fira Code', 'Source Code Pro', 'Ubuntu Mono', 'DejaVu Sans Mono', 'monospace'];

// both network tables edit in place and end with an empty row for adding, like the variables table
const noProxyRows = computed(() => [...s.network.noProxy, '']);
function setNoProxy(i: number, value: string) {
  const list = [...s.network.noProxy];
  list[i] = value;
  s.network.noProxy = list;
}
// a single-line input would glue pasted lines together, so a pasted list becomes one row per entry
function pasteNoProxy(i: number, e: ClipboardEvent) {
  const entries = (e.clipboardData?.getData('text') ?? '').split(/[\s,;]+/).filter(Boolean);
  if (entries.length < 2) return;
  e.preventDefault();
  const list = [...s.network.noProxy];
  list.splice(i, 1, ...entries);
  s.network.noProxy = [...new Set(list)];
}
async function removeNoProxy(i: number) {
  const entry = s.network.noProxy[i];
  if (!(await confirmDialog('Delete entry?', entry ? `"${entry}" will be removed from "No proxy for".` : 'This empty row will be removed.', 'Delete', true))) return;
  s.network.noProxy = s.network.noProxy.filter((_, j) => j !== i);
}

// saved as a map, edited as rows: a row counts once it has both a host and an address
const resolveList = ref(Object.entries(s.network.resolve).map(([host, address]) => ({ host, address })));
const resolveRows = computed(() => [...resolveList.value, { host: '', address: '' }]);
function saveResolve() {
  s.network.resolve = Object.fromEntries(resolveList.value.map((r) => [r.host.trim().toLowerCase(), r.address.trim()]).filter(([host, address]) => host && address));
}
function setResolve(i: number, key: 'host' | 'address', value: string) {
  if (i >= resolveList.value.length) resolveList.value.push({ host: '', address: '' });
  resolveList.value[i][key] = value;
  saveResolve();
}
async function removeResolve(i: number) {
  const { host, address } = resolveList.value[i];
  if (!(await confirmDialog('Delete host override?', host ? `The override for "${host}"${address ? ` to ${address}` : ''} will be removed.` : 'This unfinished row will be removed.', 'Delete', true))) return;
  resolveList.value.splice(i, 1);
  saveResolve();
}

async function saveProxyPassword() {
  await api.setSecret('proxy/password', proxyPassword.value);
  hasProxyPassword.value = !!proxyPassword.value;
  proxyPassword.value = '';
  toast(hasProxyPassword.value ? 'Proxy password saved in the keystore' : 'Proxy password removed');
}

async function clearHistory() {
  if (!ws.current) return;
  await api.clearHistory(ws.current.id);
  toast('History cleared');
}

async function clearCookies() {
  if (!ws.current) return;
  await api.clearCookies(ws.current.id, null);
  toast('Cookies cleared');
}

function swatch(key: string) {
  const a = ACCENTS.find((x) => x.key === key)!;
  return scheme.value === 'dark' ? a.dark : a.light;
}

const SHORTCUTS: [group: string, rows: [label: string, keys: string][]][] = [
  ['General', [['Search and actions', 'Ctrl K'], ['Settings', 'Ctrl ,'], ['Environments', 'Ctrl E'], ['History', 'Ctrl H']]],
  ['Requests', [['Send', 'Ctrl Enter'], ['Save', 'Ctrl S'], ['New request', 'Ctrl N'], ['Close request', 'Ctrl W'], ['Cancel sending', 'Esc']]],
  ['Navigation', [['Focus the URL', 'Ctrl L'], ['Back', 'Alt ←'], ['Forward', 'Alt →']]],
  ['Editor', [['Find in an editor', 'Ctrl F'], ['Fold', 'Ctrl Shift ['], ['Unfold', 'Ctrl Shift ]']]],
];
const shortcutFilter = ref('');
const shortcutGroups = computed(() => {
  const q = shortcutFilter.value.trim().toLowerCase();
  return SHORTCUTS.map(([group, rows]) => [group, rows.filter(([label, keys]) => !q || `${group} ${label} ${keys}`.toLowerCase().includes(q))] as const).filter(([, rows]) => rows.length);
});
// pressing a key combination in the filter box searches for it instead of triggering it
function captureCombo(e: KeyboardEvent) {
  e.stopPropagation();
  if (['Control', 'Alt', 'Shift', 'Meta'].includes(e.key) || !(e.ctrlKey || e.altKey || e.metaKey)) return;
  e.preventDefault();
  const key = e.key === 'ArrowLeft' ? '←' : e.key === 'ArrowRight' ? '→' : e.key.length === 1 ? e.key.toUpperCase() : e.key;
  shortcutFilter.value = [e.ctrlKey || e.metaKey ? 'Ctrl' : '', e.altKey ? 'Alt' : '', e.shiftKey ? 'Shift' : '', key].filter(Boolean).join(' ');
}
</script>

<template>
  <Modal :open="true" title="Settings" width="1120px" height="660px" @update:open="(o) => emit('update:open', o)">
    <div class="layout">
      <nav class="nav" aria-label="Settings sections">
        <button v-for="sec in SECTIONS" :key="sec.id" :class="{ on: ui.settingsSection === sec.id }" @click="ui.settingsSection = sec.id"><Icon :path="sec.icon" :size="15" />{{ sec.label }}</button>
      </nav>
      <div class="content" :class="{ fill: ui.settingsSection === 'updates' || ui.settingsSection === 'shortcuts' }">
        <template v-if="ui.settingsSection === 'appearance'">
          <div class="field-row">
            <div class="lbl"><span>Theme</span><span class="hint">System follows Windows or your Linux desktop.</span></div>
            <div class="themes">
              <button v-for="t in (['system', 'light', 'dark'] as const)" :key="t" class="theme" :class="{ on: s.preference === t }" @click="s.preference = t">
                <span class="tile" :class="t"><span class="side" /></span>
                <span>{{ t === 'system' ? 'System' : t === 'light' ? 'Paper' : 'Graphite' }}</span>
              </button>
            </div>
          </div>
          <div class="field-row">
            <div class="lbl"><span>Accent</span><span class="hint">None keeps it black and white. An accent colours Send, focus and selection.</span></div>
            <div class="swatches">
              <button v-for="a in ACCENTS" :key="a.key" class="swatch" :class="{ on: s.accent === a.key, none: a.key === 'none' }"
                      :style="{ background: swatch(a.key) }" :aria-label="a.name" :title="a.name" @click="s.accent = a.key" />
            </div>
          </div>
          <div class="field-row">
            <div class="lbl"><span>Density</span><span class="hint">Compact fits more rows in tables and the tree.</span></div>
            <Segmented v-model="s.density" :options="[{ value: 'compact', label: 'Compact' }, { value: 'comfortable', label: 'Comfortable' }]" />
          </div>
          <div class="field-row">
            <div class="lbl"><span>Text size</span></div>
            <div class="inline">
              <button class="btn icon sm" aria-label="Smaller" @click="s.fontSize = Math.max(12, s.fontSize - 1)"><Icon :path="mdiMinus" :size="14" /></button>
              <span class="size">{{ s.fontSize }} px</span>
              <button class="btn icon sm" aria-label="Larger" @click="s.fontSize = Math.min(16, s.fontSize + 1)"><Icon :path="mdiPlus" :size="14" /></button>
            </div>
          </div>
          <div class="field-row">
            <div class="lbl"><span>Code font</span><span class="hint">For URLs, bodies and responses.</span></div>
            <div class="inline wrap">
              <Picker v-model="s.codeFont" :options="FONTS.map((f) => ({ value: f, label: f, hint: fontAvailable(f) ? undefined : 'not installed' }))" class="wide" />
              <label class="row-label"><Check v-model="s.wrap" /> Wrap long lines</label>
            </div>
          </div>
          <div class="field-row">
            <div class="lbl"><span>Colour</span><span class="hint">Off keeps methods and syntax grey; colour is only used where it means something.</span></div>
            <label class="row-label"><Check v-model="s.coloredMethods" /> Colour HTTP methods and syntax</label>
          </div>
          <div class="field-row">
            <div class="lbl"><span>Open requests</span><span class="hint">{{ s.openRequests === 'tabs' ? 'A tab bar above the request. Close a tab with its x; the arrow at the right lists every open request.' : 'Listed in an Open group at the top of the sidebar, above your collections.' }}</span></div>
            <Segmented v-model="s.openRequests" :options="[{ value: 'sidebar', label: 'In the sidebar' }, { value: 'tabs', label: 'As tabs' }]" />
          </div>
          <div class="field-row">
            <div class="lbl"><span>Response position</span><span class="hint">Automatic puts it below on narrow windows.</span></div>
            <Segmented v-model="s.responsePosition" :options="[{ value: 'auto', label: 'Automatic' }, { value: 'right', label: 'Side by side' }, { value: 'below', label: 'Below' }]" />
          </div>
        </template>

        <template v-else-if="ui.settingsSection === 'requests'">
          <p class="intro">Defaults for every request. A request can override each of them under "Request settings".</p>
          <div class="field-row"><div class="lbl"><span>Timeout</span><span class="hint">0 waits forever.</span></div>
            <div class="inline"><input v-model.number="s.requests.timeoutMs" class="field mono num" type="number" min="0" /><span class="faint">ms</span></div></div>
          <div class="field-row"><div class="lbl"><span>Connect timeout</span></div>
            <div class="inline"><input v-model.number="s.requests.connectTimeoutMs" class="field mono num" type="number" min="100" /><span class="faint">ms</span></div></div>
          <div class="field-row"><div class="lbl"><span>Redirects</span></div>
            <div class="inline wrap">
              <label class="row-label"><Check v-model="s.requests.followRedirects" /> Follow</label>
              <span class="faint">at most</span><input v-model.number="s.requests.maxRedirects" class="field mono num sm" type="number" min="1" max="100" />
              <label class="row-label"><Check v-model="s.requests.keepMethodOnRedirect" /> Keep POST on 301/302</label>
              <label class="row-label"><Check v-model="s.requests.forwardAuthOnRedirect" /> Keep Authorization on other hosts</label>
            </div></div>
          <div class="field-row"><div class="lbl"><span>TLS</span><span class="hint">Turn off verification only for servers you trust.</span></div>
            <div class="inline wrap">
              <label class="row-label"><Check v-model="s.requests.verifyTls" /> Verify certificates</label>
              <span class="faint">versions</span>
              <Picker :model-value="s.requests.tlsMin ?? ''" :options="[{ value: '', label: 'Java default' }, ...['TLSv1', 'TLSv1.1', 'TLSv1.2', 'TLSv1.3'].map((v) => ({ value: v, label: v }))]"
                      small @update:model-value="(v) => (s.requests.tlsMin = v || null)" />
              <span class="faint">to</span>
              <Picker :model-value="s.requests.tlsMax ?? ''" :options="[{ value: '', label: 'Java default' }, ...['TLSv1.2', 'TLSv1.3'].map((v) => ({ value: v, label: v }))]"
                      small @update:model-value="(v) => (s.requests.tlsMax = v || null)" />
            </div></div>
          <div class="field-row"><div class="lbl"><span>HTTP version</span><span class="hint">HTTP/1.1 uses Endpoint Studio's own client (exact bytes and timing).</span></div>
            <Segmented v-model="s.requests.httpVersion" :options="[{ value: '1.1', label: 'HTTP/1.1' }, { value: '2', label: 'HTTP/2' }]" /></div>
          <div class="field-row"><div class="lbl"><span>User-Agent</span></div>
            <input class="field mono wide-field" :value="s.requests.userAgent ?? ''" placeholder="EndpointStudio/0.1" @input="s.requests.userAgent = ($event.target as HTMLInputElement).value || null" /></div>
          <div class="field-row"><div class="lbl"><span>Behaviour</span></div>
            <div class="col">
              <label class="row-label"><Check v-model="s.requests.cookieJar" /> Send and store cookies (cookie jar)</label>
              <label class="row-label"><Check v-model="s.requests.encodeUrl" /> Encode illegal characters in URLs</label>
              <label class="row-label"><Check v-model="s.requests.reuseConnections" /> Reuse connections (keep-alive)</label>
            </div></div>
          <div class="field-row"><div class="lbl"><span>Largest response body</span><span class="hint">0 = no limit. Big bodies are kept on disk, not in memory.</span></div>
            <div class="inline"><input v-model.number="s.requests.maxBodyMb" class="field mono num" type="number" min="0" /><span class="faint">MB</span></div></div>
        </template>

        <template v-else-if="ui.settingsSection === 'network'">
          <div class="field-row"><div class="lbl"><span>Proxy</span></div>
            <Segmented v-model="s.network.proxyMode" :options="[{ value: 'none', label: 'None' }, { value: 'system', label: 'System' }, { value: 'manual', label: 'Manual' }]" /></div>
          <template v-if="s.network.proxyMode === 'manual'">
            <div class="field-row"><div class="lbl"><span>Type</span></div>
              <Segmented v-model="s.network.proxyType" :options="[{ value: 'http', label: 'HTTP' }, { value: 'socks5', label: 'SOCKS5' }, { value: 'socks4', label: 'SOCKS4' }]" /></div>
            <div class="field-row"><div class="lbl"><span>Host and port</span></div>
              <div class="inline"><input v-model="s.network.proxyHost" class="field mono" placeholder="proxy.example.com" /><input v-model.number="s.network.proxyPort" class="field mono num sm" type="number" /></div></div>
            <div class="field-row"><div class="lbl"><span>Username</span><span class="hint">Optional.</span></div><input v-model="s.network.proxyUser" class="field mono" /></div>
            <div class="field-row"><div class="lbl"><span>Password</span><span class="hint">Kept in the OS keystore.</span></div>
              <div class="inline"><PasswordInput v-model="proxyPassword" class="field mono" aria-label="Proxy password" :placeholder="hasProxyPassword ? 'saved — type to replace' : ''" />
                <button class="btn" @click="saveProxyPassword">{{ proxyPassword ? 'Save' : hasProxyPassword ? 'Remove' : 'Save' }}</button></div></div>
            <div v-if="s.network.proxyType !== 'http'" class="field-row"><div class="lbl"><span>DNS</span></div>
              <label class="row-label"><Check v-model="s.network.proxyRemoteDns" /> Let the proxy resolve host names</label></div>
          </template>
          <div class="field-row"><div class="lbl"><span>No proxy for</span><span class="hint">Hosts, *.example.com, 10.0.0.0/8.</span></div>
            <div class="grid-table no-proxy">
              <div class="grid-row head"><span class="grid-cell">Host or network</span><span /></div>
              <div v-for="(entry, i) in noProxyRows" :key="i" class="grid-row">
                <span class="grid-cell">
                  <input class="cell-input mono" :value="entry" :placeholder="i >= s.network.noProxy.length ? 'Add host' : ''" spellcheck="false" aria-label="Host to reach without the proxy"
                         @input="setNoProxy(i, ($event.target as HTMLInputElement).value)" @paste="pasteNoProxy(i, $event)" />
                </span>
                <span class="del-cell">
                  <button v-if="i < s.network.noProxy.length" class="btn ghost sm icon del" aria-label="Delete" title="Delete" @click="removeNoProxy(i)"><Icon :path="mdiDeleteOutline" :size="14" /></button>
                </span>
              </div>
            </div></div>
          <div class="field-row"><div class="lbl"><span>Host overrides</span><span class="hint">Send a host name to another address, like curl --resolve.</span></div>
            <div class="grid-table resolve">
              <div class="grid-row head"><span class="grid-cell">Host</span><span class="grid-cell">Address</span><span /></div>
              <div v-for="(r, i) in resolveRows" :key="i" class="grid-row">
                <span class="grid-cell">
                  <input class="cell-input mono" :value="r.host" :placeholder="i >= resolveList.length ? 'Add host' : ''" spellcheck="false" aria-label="Host name"
                         @input="setResolve(i, 'host', ($event.target as HTMLInputElement).value)" />
                </span>
                <span class="grid-cell">
                  <input class="cell-input mono" :value="r.address" :placeholder="i >= resolveList.length ? '127.0.0.1' : ''" spellcheck="false" aria-label="Address"
                         @input="setResolve(i, 'address', ($event.target as HTMLInputElement).value)" />
                </span>
                <span class="del-cell">
                  <button v-if="i < resolveList.length" class="btn ghost sm icon del" aria-label="Delete" title="Delete" @click="removeResolve(i)"><Icon :path="mdiDeleteOutline" :size="14" /></button>
                </span>
              </div>
            </div></div>
        </template>

        <CertificatesSettings v-else-if="ui.settingsSection === 'certificates'" :certificates="s.certificates" />

        <template v-else-if="ui.settingsSection === 'data'">
          <div class="field-row"><div class="lbl"><span>History</span><span class="hint">Sends kept per workspace.</span></div>
            <div class="inline"><input v-model.number="s.historyKeep" class="field mono num" type="number" min="10" /><button class="btn" @click="clearHistory"><Icon :path="mdiDeleteOutline" :size="14" />Clear history</button></div></div>
          <div class="field-row"><div class="lbl"><span>Cookies</span></div><button class="btn" @click="clearCookies"><Icon :path="mdiDeleteOutline" :size="14" />Clear all cookies of this workspace</button></div>
          <div class="field-row"><div class="lbl"><span>Secrets</span></div>
            <span :class="ws.secretsPersistent ? 'muted' : 'warn'">{{ ws.secretsPersistent ? 'Secret variables and passwords are kept in the OS keystore.' : `There is no OS keystore (${ws.secretsNote}); secrets are kept until Endpoint Studio closes.` }}</span></div>
          <div class="field-row"><div class="lbl"><span>Your data</span></div>
            <span class="muted">Everything stays on this computer: no account, no sync. Use Export to move or back up collections.</span></div>
        </template>

        <template v-else-if="ui.settingsSection === 'shortcuts'">
          <div class="sc-tools">
            <input v-model="shortcutFilter" class="field" placeholder="Filter, or press a key combination" aria-label="Filter shortcuts" @keydown="captureCombo" />
            <span class="faint sc-hint"><kbd>Ctrl</kbd> <kbd>K</kbd> opens the command palette</span>
          </div>
          <div class="sc-list">
          <template v-for="[group, rows] in shortcutGroups" :key="group">
            <h4 class="about-section">{{ group }}</h4>
            <div class="about-rows">
              <div v-for="[label, keys] in rows" :key="label" class="about-row sc-row">
                <span>{{ label }}</span>
                <span class="sc-keys"><kbd v-for="(k, i) in keys.split(' ')" :key="i">{{ k }}</kbd></span>
              </div>
            </div>
          </template>
          <p v-if="!shortcutGroups.length" class="faint sc-empty">No shortcut matches.</p>
          </div>
        </template>

        <template v-else-if="ui.settingsSection === 'updates'">
          <div class="upd">
            <div class="upd-top">
              <div class="upd-ico" :class="updateState.tone"><Icon :path="updateState.icon" :size="16" :class="{ spin: updates.checking }" /></div>
              <div class="upd-text"><b>{{ updateState.title }}</b><span>{{ updateState.text }}</span></div>
              <div class="upd-btns">
                <button v-if="updates.ready" class="btn primary" @click="restartToUpdate()"><Icon :path="mdiRestart" :size="14" />Restart to update</button>
                <template v-else>
                  <button class="btn" :disabled="!updates.supported || updates.checking || updates.downloading" @click="checkForUpdate()"><Icon :path="mdiRefresh" :size="14" />{{ updates.available ? 'Check again' : updates.error ? 'Try again' : 'Check for updates' }}</button>
                  <button v-if="updates.available" class="btn primary" :disabled="updates.downloading" @click="downloadUpdate()"><Icon :path="mdiDownloadOutline" :size="14" />Download{{ updates.size ? ` (${megabytes(updates.size)} MB)` : '' }}</button>
                </template>
              </div>
            </div>
            <div v-if="updates.downloading" class="upd-prog">
              <div class="upd-bar"><i :class="{ idle: !updates.total }" :style="updates.total ? { width: updatePercent + '%' } : undefined" /></div>
              <div v-if="updates.total" class="upd-meta"><span>{{ megabytes(updates.received) }} of {{ megabytes(updates.total) }} MB</span><span>{{ updatePercent }}%</span></div>
            </div>
            <div v-if="updates.error && !updates.checking" class="upd-err">{{ updates.error }}</div>
            <div class="upd-rows">
              <div v-for="row in updateRows" :key="row[0]" class="about-row"><span class="k">{{ row[0] }}</span><span class="v" :class="{ mono: row[2] }">{{ row[1] }}</span></div>
            </div>
          </div>

          <UpdateNotes />

          <h4 class="about-section">Automatic checks</h4>
          <div class="field-row">
            <div class="lbl"><span>Check for updates</span></div>
            <label class="row-label"><Check v-model="s.updates.checkAtStartup" /> When Endpoint Studio opens</label>
          </div>
        </template>

        <template v-else-if="ui.settingsSection === 'about'">
          <div class="about-head">
            <LogoMark :size="56" />
            <div>
              <div class="about-title"><h3>Endpoint Studio</h3><span v-if="info" class="about-version mono">{{ /^\d/.test(info.version) ? `v${info.version}` : info.version }}</span></div>
              <p class="muted">A REST and SOAP client that keeps everything on your computer: no account, no subscription, no cloud.</p>
            </div>
          </div>

          <h4 class="about-section">System</h4>
          <div class="about-rows">
            <div v-for="row in systemRows" :key="row.label" class="about-row">
              <Icon :path="row.icon" :size="16" /><span class="k">{{ row.label }}</span><span class="v selectable" :class="{ mono: row.mono }" :title="row.value">{{ row.value || '…' }}</span>
            </div>
          </div>

          <h4 class="about-section">Links</h4>
          <div class="about-links">
            <button v-for="link in LINKS" :key="link.label" class="about-link" :title="link.url" @click="openLink(link.url)">
              <Icon :path="link.icon" :size="18" /><span>{{ link.label }}</span><Icon :path="mdiOpenInNew" :size="12" class="faint" />
            </button>
          </div>

          <p class="about-foot faint">Free and open source under the MIT licence. Built on Jolt and jpack. Public Suffix List by Mozilla (MPL 2.0).</p>
        </template>
      </div>
    </div>
    <template #footer>
      <span class="faint small">Changes apply right away and are saved on this computer.</span>
    </template>
  </Modal>
</template>

<style scoped>
.layout {
  display: flex;
  flex: 1;
  min-height: 0;
}
.nav {
  width: 190px;
  flex: none;
  border-right: 1px solid var(--border);
  padding: 10px 8px;
  display: flex;
  flex-direction: column;
  gap: 1px;
}
.nav button {
  display: flex;
  align-items: center;
  gap: 9px;
  text-align: left;
  border: 0;
  background: none;
  padding: 7px 10px;
  border-radius: var(--radius);
  color: var(--text-2);
  cursor: pointer;
}
.nav button:hover {
  color: var(--text);
}
.nav button.on {
  background: var(--bg-selected);
  color: var(--text);
}
.content {
  flex: 1;
  min-width: 0;
  overflow: auto;
  padding: 4px 24px 20px;
}
.intro {
  color: var(--text-2);
  margin: 14px 0 4px;
}
.field-row {
  display: grid;
  grid-template-columns: 210px minmax(0, 1fr);
  gap: 16px;
  padding: 14px 0;
  border-bottom: 1px solid var(--border);
  align-items: start;
}
/* a whole-pixel line, so rows do not end up between pixels, where text and boxes round differently */
.field-row {
  line-height: 20px;
}
.field-row:last-child {
  border-bottom: 0;
}
.lbl {
  display: flex;
  flex-direction: column;
  gap: 3px;
  padding-top: 5px;
}
/* plain text and checkboxes on the right start on the same line as the label on the left */
.field-row > .row-label,
.field-row > .col > .row-label:first-child,
.field-row > span {
  padding-top: 5px;
}
.hint {
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.4;
}
.themes {
  display: flex;
  gap: 12px;
}
.theme {
  width: 132px;
  border: 1px solid var(--border-strong);
  border-radius: var(--radius);
  background: var(--bg);
  padding: 6px;
  display: flex;
  flex-direction: column;
  gap: 6px;
  text-align: left;
  cursor: pointer;
  color: var(--text);
}
.theme.on {
  border-color: var(--text);
  box-shadow: 0 0 0 1px var(--text);
}
.tile {
  height: 60px;
  display: flex;
  border: 1px solid var(--border);
}
.tile.light {
  background: #fff;
}
.tile.light .side {
  width: 30px;
  background: #fafaf9;
  border-right: 1px solid #e7e5e4;
}
.tile.dark {
  background: #161616;
}
.tile.dark .side {
  width: 30px;
  background: #131313;
  border-right: 1px solid #2a2a2a;
}
.tile.system {
  background: linear-gradient(90deg, #fafaf9 50%, #161616 50%);
}
.swatches {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  padding-top: 3px;
}
.swatch {
  width: 22px;
  height: 22px;
  border-radius: 3px;
  border: 0;
  cursor: pointer;
  padding: 0;
}
.swatch.on {
  outline: 2px solid var(--text);
  outline-offset: 2px;
}
.inline {
  display: flex;
  align-items: center;
  gap: 8px;
}
.inline.wrap {
  flex-wrap: wrap;
}
.col {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.size {
  width: 48px;
  text-align: center;
}
.num {
  width: 120px;
}
.num.sm {
  width: 80px;
}
/* Picker draws its button outside this component's scope */
:deep(.wide) {
  min-width: 200px;
}
.wide-field {
  max-width: 360px;
}
.no-proxy .grid-row {
  grid-template-columns: minmax(0, 1fr) 44px;
}
.resolve .grid-row {
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr) 44px;
}
.del-cell {
  display: flex;
  align-items: center;
  justify-content: center;
  border-left: 1px solid var(--border);
}
.del {
  color: var(--text-3);
}
.del:hover {
  color: var(--danger);
}
/* a button alone in a row is as wide as its text */
.field-row > .btn {
  justify-self: start;
}
/* Updates: the release notes take what is left and scroll inside their own box, so the page itself never scrolls */
.content.fill {
  display: flex;
  flex-direction: column;
  overflow: hidden;
}
.content.fill > :not(.notes-wrap) {
  flex: none;
}
.sc-tools {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 16px;
}
/* only the list scrolls; it reaches the dialog's edge so the scrollbar sits where it does on other tabs */
.content.fill > .sc-list {
  flex: 1;
  min-height: 0;
  overflow: auto;
  margin: 10px -24px -20px;
  padding: 0 24px 20px;
}
.sc-list > .about-section:first-child {
  margin-top: 6px;
}
.sc-tools .field {
  flex: 1;
}
.sc-hint {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: var(--fs-sm);
  white-space: nowrap;
}
.sc-row {
  justify-content: space-between;
  color: var(--text);
}
.sc-keys {
  display: inline-flex;
  gap: 4px;
}
.sc-keys kbd {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 20px;
  height: 20px;
  padding: 0 5px;
  color: var(--text-2);
}
.sc-empty {
  padding: 24px;
  text-align: center;
}
.small {
  font-size: var(--fs-sm);
}
h3 {
  margin: 16px 0 6px;
}
.upd {
  margin-top: 16px;
  border: 1px solid var(--border);
  border-radius: var(--radius);
}
.upd-top {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 16px;
}
.upd-ico {
  width: 32px;
  height: 32px;
  flex: none;
  display: grid;
  place-items: center;
  border: 1px solid var(--border-strong);
  border-radius: var(--radius);
  color: var(--text-2);
}
.upd-ico.warn {
  color: var(--warn);
  border-color: var(--warn);
}
.upd-ico.bad {
  color: var(--danger);
  border-color: var(--danger);
}
.upd-text {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.upd-text b {
  font-size: 15px;
  font-weight: 600;
}
.upd-text span {
  color: var(--text-2);
}
.upd-btns {
  display: flex;
  gap: 8px;
}
.upd-prog {
  padding: 0 16px 16px;
}
.upd-bar {
  height: 4px;
  background: var(--bg-selected);
  border-radius: 2px;
  overflow: hidden;
}
.upd-bar i {
  display: block;
  height: 100%;
  background: var(--accent);
  transition: width 0.2s;
}
.upd-bar i.idle {
  width: 35%;
  animation: upd-slide 1.1s ease-in-out infinite alternate;
}
@keyframes upd-slide {
  to {
    transform: translateX(185%);
  }
}
.upd-meta {
  display: flex;
  justify-content: space-between;
  margin-top: 6px;
  color: var(--text-3);
  font-size: var(--fs-sm);
}
.upd-err {
  padding: 0 16px 14px;
  color: var(--danger);
  font-size: var(--fs-sm);
}
.upd-rows {
  border-top: 1px solid var(--border);
}
.spin {
  animation: upd-spin 1s linear infinite;
}
@keyframes upd-spin {
  to {
    transform: rotate(360deg);
  }
}
.about-head {
  display: flex;
  align-items: center;
  gap: 16px;
  margin-top: 16px;
}
.about-title {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 4px;
}
.about-title h3 {
  margin: 0;
  font-size: 18px;
}
.about-version {
  font-size: var(--fs-sm);
  color: var(--text-2);
  border: 1px solid var(--border-strong);
  border-radius: 3px;
  padding: 0 6px;
}
.about-section {
  margin: 24px 0 6px;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.05em;
  text-transform: uppercase;
  color: var(--text-3);
}
.about-rows {
  border: 1px solid var(--border);
  border-radius: var(--radius);
}
.about-row {
  display: flex;
  align-items: center;
  gap: 10px;
  min-height: 34px;
  padding: 0 12px;
  color: var(--text-2);
}
.about-row + .about-row {
  border-top: 1px solid var(--border);
}
.about-row .k {
  width: 140px;
  flex: none;
  color: var(--text-3);
}
.about-row .v {
  flex: 1;
  min-width: 0;
  color: var(--text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.about-links {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}
.about-link {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 40px;
  padding: 0 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius);
  background: var(--bg-raised);
  color: var(--text);
  cursor: pointer;
}
.about-link span {
  flex: 1;
  text-align: left;
}
.about-link:hover {
  background: var(--bg-hover);
  border-color: var(--border-strong);
}
.about-foot {
  margin-top: 20px;
  font-size: var(--fs-sm);
}
.about-head p {
  margin: 0;
}
</style>
