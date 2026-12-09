// Commands used from several places (sidebar menus, the command palette, keyboard shortcuts): new items, rename, delete, duplicate.
import { api, type TreeItem } from './api';
import { applyTypedUrl, newRequest } from './model';
import { dropMissing, newScratch, openItem, renameDoc, restoreOpen } from './stores/editor';
import { byId, createItem, deleteItem, descendants, duplicateItem, newRequestData, reloadTree, renameItem, toggle } from './stores/tree';
import { confirmDialog, openModal, promptDialog, toast, toastError } from './stores/ui';
import { loadEnvironments, refreshWorkspace, switchWorkspace, ws } from './stores/workspace';

export async function newCollection(): Promise<void> {
  const name = await promptDialog('New collection', '', 'Create', 'Payments API');
  if (!name) return;
  try {
    const c = await createItem('collection', null, name, null, {});
    toggle(c.id, true);
  } catch (e) {
    toastError('Could not create the collection', e);
  }
}

export async function newFolder(parentId: string): Promise<void> {
  const name = await promptDialog('New folder', '', 'Create', 'Customers');
  if (!name) return;
  try {
    await createItem('folder', parentId, name, null, {});
  } catch (e) {
    toastError('Could not create the folder', e);
  }
}

/** A new request inside a container, opened right away. Without a container: a scratch request. */
export async function newRequestIn(parentId: string | null, protocol: 'http' | 'soap' = 'http'): Promise<void> {
  if (!parentId) {
    newScratch(newRequestData(protocol), protocol === 'soap' ? 'Untitled SOAP request' : 'Untitled request');
    return;
  }
  try {
    const item = await createItem('request', parentId, protocol === 'soap' ? 'New SOAP request' : 'New request', protocol, newRequestData(protocol));
    await openItem(item.id);
  } catch (e) {
    toastError('Could not create the request', e);
  }
}

export function newQuickRequest(url = ''): void {
  const spec = newRequest('GET');
  applyTypedUrl(spec, url);
  newScratch(spec);
}

export async function rename(item: TreeItem): Promise<void> {
  const name = await promptDialog(`Rename ${item.kind}`, item.name, 'Rename');
  if (!name || name === item.name) return;
  try {
    await renameItem(item.id, name);
    renameDoc(item.id, name);
  } catch (e) {
    toastError('Could not rename', e);
  }
}

export async function remove(item: TreeItem): Promise<void> {
  const inside = item.kind === 'request' ? 0 : descendants(item.id).filter((id) => byId.value.get(id)?.kind === 'request').length;
  const text = item.kind === 'request' ? `"${item.name}" will be deleted.`
    : `"${item.name}" and the ${inside} request${inside === 1 ? '' : 's'} inside it will be deleted.`;
  if (!(await confirmDialog(`Delete ${item.kind}?`, text, 'Delete', true))) return;
  try {
    await deleteItem(item.id);
    dropMissing();
  } catch (e) {
    toastError('Could not delete', e);
  }
}

export async function duplicate(item: TreeItem): Promise<void> {
  try {
    const copy = await duplicateItem(item.id);
    if (copy.kind === 'request') await openItem(copy.id);
  } catch (e) {
    toastError('Could not duplicate', e);
  }
}

/** Fetches the WSDL a collection was imported from again and adds the operations that are new. Existing requests are left alone. */
export async function refreshFromWsdl(item: TreeItem): Promise<void> {
  if (!ws.current) return;
  try {
    const r = await api.refreshWsdl(ws.current.id, item.id);
    await reloadTree();
    const detail = [
      r.added.length ? `Added: ${r.added.join(', ')}` : '',
      r.missing.length ? `Not in the WSDL any more: ${r.missing.join(', ')}` : '',
      ...r.warnings,
    ].filter(Boolean).join('. ');
    toast(r.summary, detail || undefined);
  } catch (e) {
    toastError('Could not refresh from the WSDL', e);
  }
}

export function containerSettings(item: TreeItem): void {
  openModal('container', item.id);
}

export async function newWorkspace(): Promise<void> {
  const name = await promptDialog('New workspace', '', 'Create', 'Side project');
  if (!name) return;
  try {
    const w = await api.createWorkspace(name);
    await refreshWorkspace();
    await switchTo(w.id);
  } catch (e) {
    toastError('Could not create the workspace', e);
  }
}

export async function renameWorkspace(): Promise<void> {
  if (!ws.current) return;
  const name = await promptDialog('Rename workspace', ws.current.name, 'Rename');
  if (!name) return;
  await api.renameWorkspace(ws.current.id, name);
  await refreshWorkspace();
}

export async function deleteWorkspace(): Promise<void> {
  if (!ws.current) return;
  if (ws.list.length <= 1) {
    toast('The last workspace cannot be deleted');
    return;
  }
  const ok = await confirmDialog('Delete workspace?', `"${ws.current.name}" with all its collections, environments, history and cookies will be deleted.`, 'Delete', true);
  if (!ok) return;
  const gone = ws.current.id;
  await api.deleteWorkspace(gone);
  await refreshWorkspace();
  await switchTo(ws.list.find((w) => w.id !== gone)!.id);
}

export async function switchTo(id: string): Promise<void> {
  await switchWorkspace(id);
  await reloadTree();
  await restoreOpen();
  await loadEnvironments();
}


export async function exportCollection(item: TreeItem, format: 'native' | 'postman'): Promise<void> {
  try {
    const res = await api.exportCollection({ workspaceId: ws.current!.id, itemId: item.id, format, includeEnvironments: false });
    if (res.saved) toast('Exported', res.path);
  } catch (e) {
    toastError('Could not export', e);
  }
}

export async function exportWorkspace(): Promise<void> {
  try {
    const res = await api.exportCollection({ workspaceId: ws.current!.id, itemId: null, format: 'native', includeEnvironments: true });
    if (res.saved) toast('Exported', res.path + ' (secret values are left out)');
  } catch (e) {
    toastError('Could not export', e);
  }
}
