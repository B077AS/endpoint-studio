<script setup lang="ts">
import Check from '../ui/Check.vue';
// The cookie jar of the workspace: every cookie by domain, with delete, clear and add-by-hand.
import { mdiContentCopy, mdiDeleteOutline, mdiInformationOutline, mdiPlus } from '@mdi/js';
import { computed, onMounted, reactive, ref } from 'vue';
import { api, type Cookie } from '../../api';
import { confirmDialog, toastError } from '../../stores/ui';
import { currentId } from '../../stores/workspace';
import Icon from '../ui/Icon.vue';
import Modal from '../ui/Modal.vue';

const emit = defineEmits<{ 'update:open': [open: boolean] }>();
const cookies = ref<Cookie[]>([]);
const filter = ref('');
const adding = ref(false);
const blank = () => ({ domain: '', path: '/', name: '', value: '', expires: '', secure: false, httpOnly: false, sameSite: '' });
const form = reactive(blank());
const canAdd = computed(() => !!form.domain.trim() && (!!form.name.trim() || !!form.value));

function openAdd() {
  Object.assign(form, blank(), { domain: active.value ?? '' });
  adding.value = true;
}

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

const picked = ref<string | null>(null);
// the selected domain, or the first one when nothing is picked or the pick no longer matches
const active = computed(() => (groups.value.some(([d]) => d === picked.value) ? picked.value : (groups.value[0]?.[0] ?? null)));
const activeList = computed(() => groups.value.find(([d]) => d === active.value)?.[1] ?? []);

// the cookie being inspected (its own dialog: every attribute with room to read it)
const inspected = ref<Cookie | null>(null);
const copied = ref(false);
async function copyValue(c: Cookie) {
  try {
    await api.writeClipboard(c.value);
    copied.value = true;
    setTimeout(() => (copied.value = false), 1500);
  } catch (e) {
    toastError('Could not copy', e);
  }
}
async function removeInspected() {
  const c = inspected.value;
  inspected.value = null;
  if (c) await remove(c);
}
function scope(c: Cookie): string {
  return c.hostOnly ? `${c.domain} only` : `${c.domain.replace(/^\./, '')} and its subdomains`;
}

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
  if (!canAdd.value) return;
  const exp = form.expires.trim() ? Date.parse(form.expires.trim()) : NaN;
  try {
    await api.putCookie(currentId(), {
      name: form.name.trim(), value: form.value, domain: form.domain.trim(), hostOnly: !form.domain.trim().startsWith('.'), path: form.path || '/',
      expires: Number.isNaN(exp) ? null : exp, secure: form.secure, httpOnly: form.httpOnly, sameSite: form.sameSite || null, created: 0,
    });
    adding.value = false;
    await load();
  } catch (e) {
    toastError('Could not add the cookie', e);
  }
}
</script>

<template>
  <Modal :open="true" title="Cookies" width="900px" height="600px" @update:open="(o) => emit('update:open', o)">
    <div class="wrap">
      <aside class="side">
        <div class="search"><input v-model="filter" class="field" placeholder="Filter" aria-label="Filter cookies" /></div>
        <div class="lbl">Domains</div>
        <div class="domains">
          <button v-for="[domain, list] in groups" :key="domain" class="dom" :class="{ on: domain === active }" @click="picked = domain">
            <span class="mono t">{{ domain }}</span><span class="n">{{ list.length }}</span>
          </button>
          <p v-if="cookies.length && !groups.length" class="faint note">No match.</p>
        </div>
        <div class="sidefoot">
          <span class="faint">{{ cookies.length }} cookie{{ cookies.length === 1 ? '' : 's' }}</span>
          <button class="btn sm" :disabled="!cookies.length" @click="clearAll"><Icon :path="mdiDeleteOutline" :size="14" />Clear all</button>
        </div>
      </aside>
      <section class="pane">
        <div class="ph">
          <b v-if="active" class="mono">{{ active }}</b>
          <span v-if="active" class="faint">{{ activeList.length }} cookie{{ activeList.length === 1 ? '' : 's' }}</span>
          <div style="flex: 1" />
          <button class="btn sm" @click="openAdd"><Icon :path="mdiPlus" :size="14" />Add cookie</button>
          <button v-if="active" class="btn sm" @click="clearDomain(active)">Clear domain</button>
        </div>
        <div class="list">
          <p v-if="!cookies.length" class="empty faint">No cookies yet. Responses that set cookies fill the jar; matching cookies are sent automatically.</p>
          <table v-else-if="activeList.length" class="tbl">
            <colgroup><col style="width: 22%" /><col style="width: 38%" /><col style="width: 10%" /><col style="width: 20%" /><col style="width: 88px" /></colgroup>
            <thead><tr><th>Name</th><th>Value</th><th>Path</th><th>Expires</th><th /></tr></thead>
            <tbody>
              <tr v-for="c in activeList" :key="c.name + c.path" class="clickable" @click="inspected = c">
                <td class="mono name">{{ c.name || '(no name)' }}</td>
                <td class="mono value selectable" :title="c.value">{{ c.value }}</td>
                <td class="mono faint">{{ c.path }}</td>
                <td class="faint">{{ expires(c) }}</td>
                <td>
                  <div class="acts">
                    <button class="act" aria-label="Inspect cookie" title="Inspect" @click.stop="inspected = c"><Icon :path="mdiInformationOutline" :size="15" /></button>
                    <button class="act del" aria-label="Delete cookie" title="Delete" @click.stop="remove(c)"><Icon :path="mdiDeleteOutline" :size="15" /></button>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </div>
    <Modal :open="!!inspected" title="Cookie" width="560px" layer="dialog" @update:open="(o) => { if (!o) inspected = null; }">
      <div v-if="inspected" class="detail">
        <section>
          <h4>Cookie</h4>
          <dl>
            <dt>Name</dt><dd class="mono selectable">{{ inspected.name || '(no name)' }}</dd>
            <dt>Value</dt>
            <dd class="mono selectable val">{{ inspected.value || '(empty)' }}</dd>
          </dl>
          <button class="btn sm copy" @click="copyValue(inspected)"><Icon :path="mdiContentCopy" :size="14" />{{ copied ? 'Copied' : 'Copy value' }}</button>
        </section>
        <section>
          <h4>Scope</h4>
          <dl>
            <dt>Domain</dt><dd class="mono selectable">{{ inspected.domain }}</dd>
            <dt>Sent to</dt><dd>{{ scope(inspected) }}</dd>
            <dt>Path</dt><dd class="mono selectable">{{ inspected.path }}</dd>
          </dl>
        </section>
        <section>
          <h4>Lifetime</h4>
          <dl>
            <dt>Expires</dt><dd>{{ expires(inspected) }}</dd>
            <template v-if="inspected.created"><dt>Stored</dt><dd>{{ new Date(inspected.created).toLocaleString() }}</dd></template>
          </dl>
        </section>
        <section>
          <h4>Flags</h4>
          <dl>
            <dt>Secure</dt><dd>{{ inspected.secure ? 'Yes, only sent over HTTPS' : 'No' }}</dd>
            <dt>HttpOnly</dt><dd>{{ inspected.httpOnly ? 'Yes, hidden from page scripts' : 'No' }}</dd>
            <dt>SameSite</dt><dd>{{ inspected.sameSite || 'Not set' }}</dd>
          </dl>
        </section>
      </div>
      <template #footer>
        <button class="btn danger-text" type="button" @click="removeInspected"><Icon :path="mdiDeleteOutline" :size="14" />Delete</button>
        <div style="flex: 1" />
        <button class="btn" type="button" @click="inspected = null">Close</button>
      </template>
    </Modal>
    <Modal :open="adding" title="Add cookie" width="520px" layer="dialog" @update:open="(o) => (adding = o)">
      <form id="add-cookie" class="form" @submit.prevent="add">
        <section>
          <h4>Cookie</h4>
          <label class="f"><span>Name</span><input v-model="form.name" class="field mono" placeholder="session" /></label>
          <label class="f"><span>Value</span><input v-model="form.value" class="field mono" placeholder="abc123" /></label>
        </section>
        <section>
          <h4>Scope</h4>
          <label class="f"><span>Domain</span><input v-model="form.domain" class="field mono" placeholder="example.com" />
            <small>Start with a dot (.example.com) to include subdomains.</small></label>
          <label class="f"><span>Path</span><input v-model="form.path" class="field mono" placeholder="/" /></label>
        </section>
        <section>
          <h4>Lifetime and flags</h4>
          <label class="f"><span>Expires</span><input v-model="form.expires" class="field mono" placeholder="2027-01-31" />
            <small>Leave empty for a session cookie.</small></label>
          <label class="f"><span>SameSite</span>
            <select v-model="form.sameSite" class="field"><option value="">Not set</option><option>Lax</option><option>Strict</option><option>None</option></select></label>
          <div class="checks">
            <label class="row-label"><Check v-model="form.secure" />Secure</label>
            <label class="row-label"><Check v-model="form.httpOnly" />HttpOnly</label>
          </div>
        </section>
      </form>
      <template #footer>
        <div style="flex: 1" />
        <button class="btn" type="button" @click="adding = false">Cancel</button>
        <button class="btn primary" type="submit" form="add-cookie" :disabled="!canAdd">Add</button>
      </template>
    </Modal>
  </Modal>
</template>

<style scoped>
.wrap {
  display: flex;
  flex: 1;
  min-height: 0;
}
.side {
  width: 230px;
  flex: none;
  display: flex;
  flex-direction: column;
  background: var(--bg-side);
  border-right: 1px solid var(--border);
}
.search {
  padding: 10px 12px 4px;
}
.search .field {
  width: 100%;
}
.lbl {
  padding: 10px 12px 4px;
  color: var(--text-3);
  font-size: 11px;
  text-transform: uppercase;
  letter-spacing: 0.04em;
}
.domains {
  flex: 1;
  overflow: auto;
}
.dom {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  height: var(--row);
  padding: 0 12px;
  border: 0;
  background: none;
  color: var(--text-2);
  cursor: pointer;
  text-align: left;
}
.dom:hover {
  background: var(--bg-hover);
}
.dom.on {
  background: var(--bg-selected);
  color: var(--text);
}
.dom .t {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.dom .n {
  margin-left: auto;
  color: var(--text-3);
  font-size: var(--fs-sm);
}
.note {
  padding: 0 12px;
}
.sidefoot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 10px 12px;
  border-top: 1px solid var(--border);
}
.pane {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}
.ph {
  display: flex;
  align-items: center;
  gap: 10px;
  height: 44px;
  flex: none;
  padding: 0 16px;
  border-bottom: 1px solid var(--border);
}
.list {
  flex: 1;
  overflow: auto;
}
.empty {
  padding: 32px 16px;
  text-align: center;
}
.tbl {
  width: 100%;
  border-collapse: collapse;
  font-size: var(--fs-sm);
  table-layout: fixed;
}
.tbl th {
  padding: 8px 8px 6px;
  text-align: left;
  font-weight: 500;
  font-size: 11px;
  color: var(--text-3);
  text-transform: uppercase;
  letter-spacing: 0.04em;
}
.tbl td {
  height: 36px;
  padding: 0 8px;
  border-top: 1px solid var(--border);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.tbl th:first-child,
.tbl td:first-child {
  padding-left: 16px;
}
.tbl td.name {
  font-weight: 600;
}
.tbl td.value {
  color: var(--text-2);
}
.tbl tbody tr:hover td {
  background: var(--bg-hover);
}
.tbl th:last-child,
.tbl td:last-child {
  padding-right: 16px;
  text-align: right;
  overflow: visible;
  text-overflow: clip;
}
.acts {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 6px;
}
/* square icon buttons, always visible, no border: a fill on hover (the trash turns red) */
.act {
  display: inline-grid;
  place-items: center;
  flex: none;
  width: 28px;
  height: 28px;
  padding: 0;
  border: 0;
  border-radius: var(--radius);
  background: none;
  color: var(--text-2);
  cursor: pointer;
}
.act:hover {
  background: var(--bg-selected);
  color: var(--text);
}
.act.del:hover {
  color: var(--danger);
}
.act:focus-visible {
  outline: 2px solid var(--focus);
  outline-offset: 1px;
}
.tbl tbody tr.clickable {
  cursor: pointer;
}
.detail {
  display: flex;
  flex-direction: column;
  gap: 18px;
  padding: 16px;
}
.detail section {
  display: flex;
  flex-direction: column;
  gap: 8px;
  align-items: flex-start;
}
.detail h4 {
  margin: 0;
  font-size: var(--fs-sm);
  font-weight: 600;
  color: var(--text-2);
  text-transform: uppercase;
  letter-spacing: 0.04em;
}
.detail dl {
  display: grid;
  grid-template-columns: 90px minmax(0, 1fr);
  gap: 6px 12px;
  margin: 0;
  width: 100%;
}
.detail dt {
  color: var(--text-2);
}
.detail dd {
  margin: 0;
  min-width: 0;
  overflow-wrap: anywhere;
}
.detail .val {
  max-height: 140px;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-all;
}
.detail .copy {
  margin-left: 102px;
}
.form {
  display: flex;
  flex-direction: column;
  gap: 18px;
  padding: 16px;
}
.form section {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.form h4 {
  margin: 0;
  font-size: var(--fs-sm);
  font-weight: 600;
  color: var(--text-2);
  text-transform: uppercase;
  letter-spacing: 0.04em;
}
.f {
  display: grid;
  grid-template-columns: 90px 1fr;
  align-items: center;
  gap: 4px 12px;
}
.f small {
  grid-column: 2;
  color: var(--text-2);
  font-size: var(--fs-sm);
}
.checks {
  display: flex;
  gap: 20px;
  padding-left: 102px;
}
</style>
