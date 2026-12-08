<script setup lang="ts">
// The cookie jar of the workspace: every cookie by domain, with delete, clear and add-by-hand.
import { mdiClose, mdiDeleteOutline, mdiPlus } from '@mdi/js';
import { computed, onMounted, reactive, ref } from 'vue';
import { api, type Cookie } from '../../api';
import { confirmDialog, toastError } from '../../stores/ui';
import { currentId } from '../../stores/workspace';
import Icon from '../ui/Icon.vue';
import Modal from '../ui/Modal.vue';

const emit = defineEmits<{ 'update:open': [open: boolean] }>();
const cookies = ref<Cookie[]>([]);
const filter = ref('');
const form = reactive({ domain: '', path: '/', name: '', value: '', expires: '', secure: false, httpOnly: false });

async function load() {
  try {
    cookies.value = (await api.cookies(currentId())).cookies;
  } catch (e) {
    toastError('Could not load cookies', e);
  }
}
onMounted(load);

const groups = computed(() => {
  const q = filter.value.toLowerCase();
  const map = new Map<string, Cookie[]>();
  for (const c of cookies.value) {
    if (q && !`${c.domain} ${c.name} ${c.value}`.toLowerCase().includes(q)) continue;
    const list = map.get(c.domain) ?? [];
    list.push(c);
    map.set(c.domain, list);
  }
  return [...map.entries()].sort(([a], [b]) => a.localeCompare(b));
});

function expires(c: Cookie): string {
  if (c.expires == null) return 'session';
  return new Date(c.expires).toLocaleString();
}

async function remove(c: Cookie) {
  await api.deleteCookie(currentId(), c.domain, c.path, c.name);
  await load();
}

async function clearDomain(domain: string) {
  await api.clearCookies(currentId(), domain);
  await load();
}

async function clearAll() {
  if (!(await confirmDialog('Clear all cookies?', 'Every cookie of this workspace will be deleted.', 'Clear', true))) return;
  await api.clearCookies(currentId(), null);
  await load();
}

async function add() {
  if (!form.domain.trim() || (!form.name.trim() && !form.value)) return;
  const exp = form.expires.trim() ? Date.parse(form.expires.trim()) : NaN;
  try {
    await api.putCookie(currentId(), {
      name: form.name.trim(), value: form.value, domain: form.domain.trim(), hostOnly: !form.domain.trim().startsWith('.'), path: form.path || '/',
      expires: Number.isNaN(exp) ? null : exp, secure: form.secure, httpOnly: form.httpOnly, sameSite: null, created: 0,
    });
    Object.assign(form, { name: '', value: '', expires: '' });
    await load();
  } catch (e) {
    toastError('Could not add the cookie', e);
  }
}
</script>

<template>
  <Modal :open="true" title="Cookies" width="900px" height="600px" @update:open="(o) => emit('update:open', o)">
    <div class="wrap">
      <div class="bar">
        <input v-model="filter" class="field" placeholder="Filter by domain, name or value" aria-label="Filter cookies" />
        <span class="faint">{{ cookies.length }} cookie{{ cookies.length === 1 ? '' : 's' }}</span>
        <div style="flex: 1" />
        <button class="btn sm" :disabled="!cookies.length" @click="clearAll"><Icon :path="mdiDeleteOutline" :size="14" />Clear all</button>
      </div>
      <div class="list">
        <p v-if="!cookies.length" class="faint">No cookies yet. Responses that set cookies fill the jar; matching cookies are sent automatically.</p>
        <div v-for="[domain, list] in groups" :key="domain" class="group">
          <div class="domain"><span class="mono">{{ domain }}</span><button class="link" @click="clearDomain(domain)">Clear</button></div>
          <table class="tbl">
            <tr v-for="c in list" :key="c.name + c.path">
              <td class="mono name">{{ c.name || '(no name)' }}</td>
              <td class="mono value selectable" :title="c.value">{{ c.value }}</td>
              <td class="mono faint">{{ c.path }}</td>
              <td class="faint">{{ expires(c) }}</td>
              <td class="faint flags"><template v-for="(f, i) in [c.secure ? 'Secure' : '', c.httpOnly ? 'HttpOnly' : '', c.sameSite ?? '', c.hostOnly ? '' : 'subdomains'].filter(Boolean)" :key="f"><span v-if="i" class="vsep" aria-hidden="true" />{{ f }}</template></td>
              <td><button class="btn ghost sm icon" aria-label="Delete cookie" @click="remove(c)"><Icon :path="mdiClose" :size="12" /></button></td>
            </tr>
          </table>
        </div>
      </div>
      <form class="add" @submit.prevent="add">
        <span class="faint">Add</span>
        <input v-model="form.domain" class="field mono" placeholder="example.com" aria-label="Domain" />
        <input v-model="form.path" class="field mono" placeholder="/" aria-label="Path" />
        <input v-model="form.name" class="field mono" placeholder="name" aria-label="Name" />
        <input v-model="form.value" class="field mono" placeholder="value" aria-label="Value" />
        <input v-model="form.expires" class="field mono" placeholder="expires (2027-01-31)" aria-label="Expires" />
        <label class="row-label"><input v-model="form.secure" type="checkbox" class="check" />Secure</label>
        <button class="btn" type="submit"><Icon :path="mdiPlus" :size="14" />Add</button>
      </form>
    </div>
  </Modal>
</template>

<style scoped>
.wrap {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-height: 0;
}
.bar {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 16px;
  border-bottom: 1px solid var(--border);
}
.bar .field {
  width: 320px;
}
.list {
  flex: 1;
  overflow: auto;
  padding: 8px 16px;
}
.group {
  margin-bottom: 12px;
}
.domain {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 6px 0;
  font-weight: 600;
}
.tbl {
  width: 100%;
  border-collapse: collapse;
  font-size: var(--fs-sm);
  table-layout: fixed;
}
.tbl td {
  border-top: 1px solid var(--border);
  padding: 4px 8px 4px 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.tbl td.name {
  width: 18%;
}
.tbl td.value {
  width: 32%;
}
.tbl td:last-child {
  width: 30px;
}
.add {
  display: grid;
  grid-template-columns: auto 1.2fr 0.6fr 1fr 1.2fr 1fr auto auto;
  gap: 6px;
  align-items: center;
  padding: 10px 16px;
  border-top: 1px solid var(--border);
}
</style>
