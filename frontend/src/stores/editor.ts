import { computed, reactive, watch, type WatchStopHandle } from 'vue';
import { api, type ExecutionResult, type RequestSpec } from '../api';
import { errorText } from '../jolt';
import { newRequest, normalizeRequest } from '../model';
import { clone, debounce, uid } from '../util';
import { byId, reloadTree, renameItem, reveal, tree } from './tree';
import { confirmDialog, promptDialog, toast, toastError } from './ui';
import { activeEnvironment, currentId, loadEnvironments, ws } from './workspace';

// The requests that are open (the "Open" group of the sidebar), the one on screen, back/forward, unsaved edits and sending.
//
// Edits are drafts: every change is saved to the database a moment later (items.saveDraft), so nothing is lost on a crash or restart;
// Save makes the draft the saved version. A request that is not in a collection yet ("scratch") lives in app state until it is saved.

export interface OpenDoc {
  key: string;
  itemId: string | null;
  name: string;
  protocol: 'http' | 'soap';
  spec: RequestSpec;
  /** JSON of the saved version, to tell whether there are unsaved edits. */
  saved: string;
  response: ExecutionResult | null;
  previous: ExecutionResult | null;
  sending: boolean;
  sendId: string | null;
  sendStarted: number;
  locals: Record<string, string>;
  view: { response: string; bodyMode: string; filter: string };
}

export const editor = reactive({
  open: [] as OpenDoc[],
  activeKey: null as string | null,
  back: [] as string[],
  forward: [] as string[],
  restored: false,
});

export const active = computed<OpenDoc | null>(() => editor.open.find((d) => d.key === editor.activeKey) ?? null);

export function isDirty(doc: OpenDoc): boolean {
  return JSON.stringify(doc.spec) !== doc.saved;
}

const watchers = new Map<string, WatchStopHandle>();

function track(doc: OpenDoc): void {
  const save = debounce(() => {
    if (!doc.itemId) {
      persistScratch();
      return;
    }
    const dirty = isDirty(doc);
    const call = dirty ? api.saveDraft(doc.itemId, clone(doc.spec)) : api.discard(doc.itemId);
    call.then(() => markTreeDirty(doc.itemId!, dirty)).catch((e) => console.warn('Could not keep the draft:', e));
  }, 400);
  watchers.set(doc.key, watch(() => doc.spec, save, { deep: true }));
}

function markTreeDirty(itemId: string, dirty: boolean): void {
  const item = tree.items.find((i) => i.id === itemId);
  if (item) {
    item.dirty = dirty;
    const doc = editor.open.find((d) => d.itemId === itemId);
    if (doc && doc.protocol === 'http') item.method = doc.spec.method.toUpperCase();
  }
}

function makeDoc(key: string, itemId: string | null, name: string, protocol: 'http' | 'soap', spec: RequestSpec, saved: RequestSpec): OpenDoc {
  return reactive({
    key, itemId, name, protocol, spec, saved: JSON.stringify(saved), response: null, previous: null, sending: false, sendId: null,
    sendStarted: 0, locals: {}, view: { response: 'body', bodyMode: 'pretty', filter: '' },
  }) as OpenDoc;
}

// ------------------------------------------------------------------------------------------------ opening and closing

export async function openItem(itemId: string, focus = true): Promise<void> {
  const existing = editor.open.find((d) => d.itemId === itemId);
  if (existing) {
    if (focus) activate(existing.key);
    return;
  }
  const item = await api.item(itemId);
  if (item.kind !== 'request') return;
  const saved = normalizeRequest(item.data);
  const spec = item.draft ? normalizeRequest(item.draft) : clone(saved);
  const doc = makeDoc(itemId, itemId, item.name, item.protocol === 'soap' ? 'soap' : 'http', spec, saved);
  editor.open.push(doc);
  track(doc);
  // restoring the open requests (no focus) leaves the tree as it was left: nothing is expanded for them
  if (focus) {
    activate(doc.key);
    reveal(itemId);
  }
  persistOpen();
}

/** A new request outside any collection. */
export function newScratch(spec: RequestSpec = newRequest(), name = 'Untitled request'): OpenDoc {
  const key = `scratch:${uid()}`;
  const doc = makeDoc(key, null, name, spec.soap ? 'soap' : 'http', spec, newRequest());
  doc.saved = '';
  editor.open.push(doc);
  track(doc);
  activate(key);
  persistOpen();
  persistScratch();
  return doc;
}

export function activate(key: string, fromHistory = false): void {
  if (editor.activeKey === key) return;
  if (!fromHistory && editor.activeKey) {
    editor.back.push(editor.activeKey);
    if (editor.back.length > 50) editor.back.shift();
    editor.forward = [];
  }
  editor.activeKey = key;
  persistOpen();
}

export function goBack(): void {
  while (editor.back.length) {
    const key = editor.back.pop()!;
    if (editor.open.some((d) => d.key === key)) {
      if (editor.activeKey) editor.forward.push(editor.activeKey);
      activate(key, true);
      return;
    }
  }
}

export function goForward(): void {
  while (editor.forward.length) {
    const key = editor.forward.pop()!;
    if (editor.open.some((d) => d.key === key)) {
      if (editor.activeKey) editor.back.push(editor.activeKey);
      activate(key, true);
      return;
    }
  }
}

export async function closeDoc(key: string): Promise<void> {
  const i = editor.open.findIndex((d) => d.key === key);
  if (i < 0) return;
  const doc = editor.open[i];
  if (!doc.itemId && doc.saved === '' && (doc.spec.url || doc.spec.body.text)) {
    const ok = await confirmClose(doc);
    if (!ok) return;
  }
  if (doc.sending && doc.sendId) api.cancel(doc.sendId).catch(() => {});
  watchers.get(key)?.();
  watchers.delete(key);
  editor.open.splice(i, 1);
  if (editor.activeKey === key) {
    const next = editor.back.filter((k) => editor.open.some((d) => d.key === k)).pop() ?? editor.open[Math.min(i, editor.open.length - 1)]?.key ?? null;
    editor.activeKey = next;
  }
  persistOpen();
  persistScratch();
}

async function confirmClose(doc: OpenDoc): Promise<boolean> {
  return confirmDialog('Close this request?', `"${doc.name}" is not saved in a collection, so it will be lost.`, 'Close', true);
}

/** Closes the docs of items that no longer exist (deleted in the tree). */
export function dropMissing(): void {
  for (const doc of [...editor.open]) {
    if (doc.itemId && !byId.value.has(doc.itemId)) {
      watchers.get(doc.key)?.();
      watchers.delete(doc.key);
      editor.open.splice(editor.open.indexOf(doc), 1);
      if (editor.activeKey === doc.key) editor.activeKey = editor.open[0]?.key ?? null;
    }
  }
  for (const doc of editor.open) {
    if (doc.itemId) {
      const item = byId.value.get(doc.itemId);
      if (item) doc.name = item.name;
    }
  }
  persistOpen();
}

// ------------------------------------------------------------------------------------------------ saving

export async function save(doc: OpenDoc): Promise<void> {
  if (!doc.itemId) {
    await saveScratchAs(doc);
    return;
  }
  try {
    const item = await api.commit(doc.itemId, clone(doc.spec));
    doc.saved = JSON.stringify(normalizeRequest(item.data));
    markTreeDirty(doc.itemId, false);
  } catch (e) {
    toastError('Could not save', e);
  }
}

export async function revert(doc: OpenDoc): Promise<void> {
  if (!doc.itemId) return;
  const item = await api.discard(doc.itemId);
  const saved = normalizeRequest(item.data);
  doc.spec = clone(saved);
  doc.saved = JSON.stringify(saved);
  markTreeDirty(doc.itemId, false);
}

/** Saves a scratch request into a collection: the first one, or a new "My requests" collection when there is none. */
async function saveScratchAs(doc: OpenDoc): Promise<void> {
  const name = await promptDialog('Save request as', doc.name === 'Untitled request' ? suggestName(doc.spec) : doc.name, 'Save');
  if (!name) return;
  let collection = tree.items.find((i) => i.kind === 'collection' && !i.parentId);
  try {
    if (!collection) {
      const created = await api.createItem({ workspaceId: currentId(), parentId: null, kind: 'collection', name: 'My requests', data: {} });
      await reloadTree();
      collection = tree.items.find((i) => i.id === created.id);
    }
    const item = await api.createItem({
      workspaceId: currentId(), parentId: collection!.id, kind: 'request', protocol: doc.protocol, name, data: clone(doc.spec),
    });
    await reloadTree();
    const oldKey = doc.key;
    watchers.get(oldKey)?.();
    watchers.delete(oldKey);
    doc.key = item.id;
    doc.itemId = item.id;
    doc.name = name;
    doc.saved = JSON.stringify(doc.spec);
    track(doc);
    if (editor.activeKey === oldKey) editor.activeKey = item.id;
    reveal(item.id);
    persistOpen();
    persistScratch();
    toast('Saved', `In ${collection!.name}`);
  } catch (e) {
    toastError('Could not save', e);
  }
}

function suggestName(spec: RequestSpec): string {
  const path = spec.url.replace(/^[a-z]+:\/\/[^/]*/i, '').replace(/\?.*$/, '');
  const last = path.split('/').filter(Boolean).pop();
  return last ? `${spec.method.toUpperCase()} ${last}` : 'New request';
}

// ------------------------------------------------------------------------------------------------ sending

export async function send(doc: OpenDoc): Promise<void> {
  if (doc.sending) return;
  const env = activeEnvironment();
  if (env?.isProtected) {
    const ok = await confirmDialog(`Send to ${env.name}?`, `${env.name} is protected: requests to it need a confirmation.`, 'Send');
    if (!ok) return;
  }
  doc.sending = true;
  doc.sendId = uid();
  doc.sendStarted = performance.now();
  const before = doc.response;
  try {
    const { result, locals } = await api.send({
      workspaceId: currentId(), itemId: doc.itemId, request: clone(doc.spec), environmentId: ws.activeEnvId, locals: doc.locals, sendId: doc.sendId,
    });
    doc.previous = before && !before.error ? before : doc.previous;
    doc.response = result;
    Object.assign(doc.locals, locals);
    if (result.captures.some((c) => c.value != null && c.scope !== 'local')) {
      // captured values were saved into variables: refresh what the UI shows
      void loadEnvironments();
    }
  } catch (e) {
    doc.response = {
      id: '', error: { phase: 'app', message: errorText(e) }, status: 0, reason: '', version: '', headers: [], trailers: [], interim: [],
      timing: { dns: 0, connect: 0, tls: 0, send: 0, waiting: 0, download: 0, total: 0 }, totalMs: 0,
      sizes: { headers: 0, bodyWire: 0, bodyDecoded: 0, requestHeaders: 0, requestBody: 0 }, hops: [], cookies: [], checks: [], captures: [],
      unresolved: [], warnings: [], startedAt: Date.now(),
    };
  } finally {
    doc.sending = false;
    doc.sendId = null;
  }
}

export async function cancel(doc: OpenDoc): Promise<void> {
  if (doc.sendId) await api.cancel(doc.sendId).catch(() => {});
}

// ------------------------------------------------------------------------------------------------ remembering what is open

const persistOpen = debounce(() => {
  if (!ws.current) return;
  api.putState(`open:${ws.current.id}`, { keys: editor.open.map((d) => d.key), active: editor.activeKey }).catch(() => {});
}, 300);

const persistScratch = debounce(() => {
  if (!ws.current) return;
  const scratch = editor.open.filter((d) => !d.itemId).map((d) => ({ key: d.key, name: d.name, spec: d.spec }));
  api.putState(`scratch:${ws.current.id}`, scratch).catch(() => {});
}, 400);

export async function restoreOpen(): Promise<void> {
  for (const key of [...watchers.keys()]) {
    watchers.get(key)?.();
    watchers.delete(key);
  }
  editor.open = [];
  editor.activeKey = null;
  editor.back = [];
  editor.forward = [];
  if (!ws.current) return;
  const [openState, scratchState] = await Promise.all([
    api.getState<{ keys: string[]; active: string | null }>(`open:${ws.current.id}`),
    api.getState<{ key: string; name: string; spec: RequestSpec }[]>(`scratch:${ws.current.id}`),
  ]);
  const scratch = new Map((scratchState.value ?? []).map((s) => [s.key, s]));
  for (const key of openState.value?.keys ?? []) {
    if (key.startsWith('scratch:')) {
      const s = scratch.get(key);
      if (s) {
        const doc = makeDoc(key, null, s.name, s.spec.soap ? 'soap' : 'http', normalizeRequest(s.spec), newRequest());
        doc.saved = '';
        editor.open.push(doc);
        track(doc);
      }
    } else if (byId.value.has(key)) {
      try {
        await openItem(key, false);
      } catch {
        // gone meanwhile
      }
    }
  }
  const wanted = openState.value?.active;
  editor.activeKey = editor.open.some((d) => d.key === wanted) ? (wanted as string) : editor.open[0]?.key ?? null;
  editor.restored = true;
}

export function flushDrafts(): void {
  persistOpen.flush();
  persistScratch.flush();
}

/** Renames an open request: in the tree too when it is saved in a collection. */
export async function renameOpen(doc: OpenDoc, name: string): Promise<void> {
  try {
    if (doc.itemId) await renameItem(doc.itemId, name);
    doc.name = name;
    persistOpen();
    persistScratch();
  } catch (err) {
    toastError('Could not rename', err);
  }
}

export function renameDoc(itemId: string, name: string): void {
  const doc = editor.open.find((d) => d.itemId === itemId);
  if (doc) doc.name = name;
}

export function errorMessage(e: unknown): string {
  return errorText(e);
}
