import { reactive } from 'vue';
import { api, type Environment, type Settings, type Variable, type VariableHome, type Workspace } from '../api';
import { normalizeContainer } from '../model';
import { toastError } from './ui';

// The current workspace, its environments and the active one, and the saved settings.

export const ws = reactive({
  list: [] as Workspace[],
  current: null as Workspace | null,
  environments: [] as Environment[],
  activeEnvId: null as string | null,
  settings: (window.__STUDIO__?.settings ?? null) as Settings | null,
  secretsPersistent: true,
  secretsNote: '',
  /** bumped whenever a variable is set from outside the Environments/Collection modals, so open pages reload what they see */
  varsVersion: 0,
});

export function currentId(): string {
  if (!ws.current) throw new Error('No workspace is loaded');
  return ws.current.id;
}

export function activeEnvironment(): Environment | null {
  return ws.environments.find((e) => e.id === ws.activeEnvId) ?? null;
}

export async function loadWorkspaces(): Promise<void> {
  const [{ workspaces }, last, settings] = await Promise.all([api.workspaces(), api.getState<string>('workspace'), api.settings()]);
  ws.list = workspaces;
  ws.settings = settings.settings;
  ws.secretsPersistent = settings.secretsPersistent;
  ws.secretsNote = settings.secretsNote;
  let current = workspaces.find((w) => w.id === last.value) ?? workspaces[0] ?? null;
  if (!current) {
    current = await api.createWorkspace('My workspace');
    ws.list = [current];
  }
  ws.current = current;
  await loadEnvironments();
}

export async function loadEnvironments(): Promise<void> {
  if (!ws.current) return;
  const [{ environments }, active] = await Promise.all([api.environments(ws.current.id), api.getState<string>(`env:${ws.current.id}`)]);
  ws.environments = environments;
  ws.activeEnvId = environments.some((e) => e.id === active.value) ? (active.value as string) : null;
}

export async function setActiveEnvironment(id: string | null): Promise<void> {
  ws.activeEnvId = id;
  if (ws.current) await api.putState(`env:${ws.current.id}`, id).catch((e) => toastError('Could not remember the environment', e));
}

export async function refreshWorkspace(): Promise<void> {
  const { workspaces } = await api.workspaces();
  ws.list = workspaces;
  if (ws.current) ws.current = workspaces.find((w) => w.id === ws.current!.id) ?? workspaces[0] ?? null;
}

export async function switchWorkspace(id: string): Promise<void> {
  const target = ws.list.find((w) => w.id === id);
  if (!target) return;
  ws.current = target;
  await api.putState('workspace', id);
  await loadEnvironments();
}

export async function saveSettings(next: Settings): Promise<Settings> {
  const { settings } = await api.saveSettings(next);
  ws.settings = settings;
  return settings;
}

/** Sets one variable where it lives (or adds it there), keeping its secret flag and description. Used by the variable hover card. */
export async function setVariable(home: VariableHome, ownerId: string, name: string, value: string): Promise<void> {
  const put = (list: Variable[]): Variable[] => {
    const out = list.map((v) => ({ ...v }));
    const hit = out.find((v) => v.key === name);
    if (hit) {
      hit.value = value;
      hit.enabled = true;
    } else out.push({ key: name, value, enabled: true, secret: false, description: '' });
    return out;
  };
  if (home === 'environment') {
    const env = ws.environments.find((e) => e.id === ownerId);
    if (!env) throw new Error('That environment no longer exists');
    const saved = await api.updateEnvironment({ id: env.id, name: env.name, color: env.color, isProtected: env.isProtected, variables: put(env.variables) });
    ws.environments = ws.environments.map((e) => (e.id === saved.id ? saved : e));
  } else if (home === 'globals') {
    if (!ws.current) throw new Error('No workspace is loaded');
    const saved = await api.setGlobals(ws.current.id, put(ws.current.globals));
    ws.current = saved;
    ws.list = ws.list.map((w) => (w.id === saved.id ? saved : w));
  } else {
    const item = await api.item(ownerId);
    const spec = normalizeContainer(item.draft ?? item.data);
    spec.variables = put(spec.variables);
    await api.commit(ownerId, spec);
  }
  ws.varsVersion++;
}
