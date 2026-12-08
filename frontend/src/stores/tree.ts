import { computed, reactive } from 'vue';
import { api, type ItemKind, type RequestSpec, type TreeItem } from '../api';
import { newRequest, newSoapRequest } from '../model';
import { currentId } from './workspace';

// The sidebar tree of the current workspace: collections, folders and requests, which folders are expanded, and the operations on them.

export const tree = reactive({
  items: [] as TreeItem[],
  expanded: new Set<string>(),
  loaded: false,
});

const EXPANDED_KEY = 'endpoint-studio.expanded';

try {
  for (const id of JSON.parse(localStorage.getItem(EXPANDED_KEY) ?? '[]') as string[]) tree.expanded.add(id);
} catch {
  // nothing remembered
}

function rememberExpanded(): void {
  localStorage.setItem(EXPANDED_KEY, JSON.stringify([...tree.expanded]));
}

/** Children of each parent ('' = top level), in sidebar order. */
export const childrenOf = computed(() => {
  const map = new Map<string, TreeItem[]>();
  for (const item of tree.items) {
    const key = item.parentId ?? '';
    const list = map.get(key) ?? [];
    list.push(item);
    map.set(key, list);
  }
  for (const list of map.values()) list.sort((a, b) => a.sort - b.sort);
  return map;
});

export const byId = computed(() => new Map(tree.items.map((i) => [i.id, i])));

export async function reloadTree(): Promise<void> {
  const { items } = await api.tree(currentId());
  tree.items = items;
  tree.loaded = true;
}

export function toggle(id: string, open?: boolean): void {
  const next = open ?? !tree.expanded.has(id);
  if (next) tree.expanded.add(id);
  else tree.expanded.delete(id);
  rememberExpanded();
}

/** Opens every folder above an item so it can be seen. */
export function reveal(id: string): void {
  let cursor = byId.value.get(id)?.parentId ?? null;
  while (cursor) {
    tree.expanded.add(cursor);
    cursor = byId.value.get(cursor)?.parentId ?? null;
  }
  rememberExpanded();
}

/** The path of names from the collection down to the item's parent. */
export function breadcrumb(id: string): TreeItem[] {
  const chain: TreeItem[] = [];
  let cursor = byId.value.get(id)?.parentId ?? null;
  while (cursor) {
    const item = byId.value.get(cursor);
    if (!item) break;
    chain.unshift(item);
    cursor = item.parentId ?? null;
  }
  return chain;
}

export function collectionOf(id: string): TreeItem | null {
  let item = byId.value.get(id) ?? null;
  while (item && item.parentId) item = byId.value.get(item.parentId) ?? null;
  return item && item.kind === 'collection' ? item : null;
}

export async function createItem(kind: ItemKind, parentId: string | null, name: string, protocol: string | null = null,
                                 data?: unknown, afterId: string | null = null) {
  const created = await api.createItem({ workspaceId: currentId(), parentId, kind, protocol, name, data, afterId });
  if (parentId) toggle(parentId, true);
  await reloadTree();
  return created;
}

export function newRequestData(protocol: 'http' | 'soap'): RequestSpec {
  return protocol === 'soap' ? newSoapRequest() : newRequest();
}

export async function renameItem(id: string, name: string): Promise<void> {
  await api.renameItem(id, name);
  await reloadTree();
}

export async function duplicateItem(id: string) {
  const copy = await api.duplicateItem(id);
  await reloadTree();
  return copy;
}

export async function deleteItem(id: string): Promise<void> {
  await api.deleteItem(id);
  await reloadTree();
}

export async function moveItem(id: string, parentId: string | null, beforeId: string | null): Promise<void> {
  await api.moveItem(id, parentId, beforeId);
  if (parentId) toggle(parentId, true);
  await reloadTree();
}

/** Every request id under a container, in order (for "Run" and deletes). */
export function descendants(id: string): string[] {
  const out: string[] = [];
  const walk = (parent: string) => {
    for (const child of childrenOf.value.get(parent) ?? []) {
      out.push(child.id);
      if (child.kind !== 'request') walk(child.id);
    }
  };
  walk(id);
  return out;
}
