import { reactive } from 'vue';
import { api } from '../api';
import { errorText, onEvent } from '../jolt';
import { changeToast, dismissToast, stickyToast, toast, toastError } from './ui';
import { flushDrafts } from './editor';
import { ws } from './workspace';

// Updating the installed copy (jpack, on the Java side). Nothing is downloaded or installed without the user: the page looks for a
// newer release a little after start-up (every start, no limit) and on request; downloading and restarting are the user's decision.

export const updates = reactive({
  /** False in a build folder, or a copy whose folder cannot be written to; `reason` says which. */
  supported: false,
  reason: '',
  current: '',
  /** Time of the last check (ms since 1970), 0 = never. */
  lastChecked: 0,
  checking: false,
  /** A newer release than the installed one exists. */
  available: false,
  latest: '',
  size: 0,
  downloading: false,
  received: 0,
  total: 0,
  /** The version that is downloaded and waits for a restart ('' = none). */
  ready: '',
  error: '',
});

/** How long after start-up the check waits, so it never competes with the window appearing. */
const START_DELAY_MS = 20_000;

let availableNote = 0;
let announcedReady = '';

export async function initUpdates(): Promise<void> {
  onEvent<{ received: number; total: number }>('update.progress', (p) => {
    updates.received = p.received;
    updates.total = p.total;
  });
  onEvent<{ version: string }>('update.ready', (p) => {
    updates.ready = p.version;
  });
  try {
    const s = await api.updateStatus();
    updates.supported = s.supported;
    updates.reason = s.reason ?? '';
    updates.current = s.version ?? '';
    updates.lastChecked = s.lastChecked ?? 0;
    updates.ready = s.downloaded ?? '';
  } catch (e) {
    updates.supported = false;
    updates.reason = errorText(e);
    return;
  }
  if (!updates.supported) return;
  if (updates.ready) announceReady();
  else if (ws.settings?.updates?.checkAtStartup !== false) setTimeout(() => void checkForUpdate(true), START_DELAY_MS);
}

/** Asks whether a newer release exists. `quiet` (the start-up check) says nothing unless there is something to do. */
export async function checkForUpdate(quiet = false): Promise<void> {
  if (updates.checking || updates.downloading) return;
  updates.checking = true;
  updates.error = '';
  try {
    const r = await api.updateCheck();
    updates.lastChecked = r.checkedAt;
    updates.available = r.available;
    updates.latest = r.version;
    updates.size = r.size;
    if (r.downloaded && updates.latest) updates.ready = updates.latest;
    if (updates.ready) announceReady();
    else if (updates.available) announceAvailable();
    else if (!quiet) toast('Endpoint Studio is up to date', `Version ${updates.current}`);
  } catch (e) {
    updates.error = errorText(e);
    if (!quiet) toastError('Could not check for updates', e);
  } finally {
    updates.checking = false;
  }
}

function announceAvailable(): void {
  if (availableNote) return;
  availableNote = stickyToast(`Endpoint Studio ${updates.latest} is available`, `You have ${updates.current}. Nothing changes until you restart.`, {
    actions: [
      { label: 'Download', primary: true, run: () => void downloadUpdate() },
      { label: 'Later', run: () => { dismissToast(availableNote); availableNote = 0; } },
    ],
  });
}

export async function downloadUpdate(): Promise<void> {
  if (updates.downloading || updates.ready) return;
  updates.downloading = true;
  updates.received = 0;
  updates.total = 0;
  updates.error = '';
  const title = `Downloading Endpoint Studio ${updates.latest}`;
  let id = availableNote;
  if (id) changeToast(id, { title, text: undefined, actions: undefined, progress: null });
  else id = stickyToast(title, undefined, { progress: null });
  availableNote = id;
  const watch = setInterval(() => {
    if (updates.total > 0) changeToast(id, { progress: updates.received / updates.total });
  }, 200);
  try {
    const r = await api.updateDownload();
    updates.ready = r.version || updates.latest;
    announceReady();
  } catch (e) {
    updates.error = errorText(e);
    toastError('The update could not be downloaded', e);
  } finally {
    clearInterval(watch);
    dismissToast(id);
    availableNote = 0;
    updates.downloading = false;
  }
}

function announceReady(): void {
  if (announcedReady === updates.ready) return;
  announcedReady = updates.ready;
  let id = 0;
  id = stickyToast(`Endpoint Studio ${updates.ready} is ready`, 'Restart to finish updating. Your open requests come back as they were.', {
    actions: [{ label: 'Restart now', primary: true, run: () => void restartToUpdate() }, { label: 'Later', run: () => dismissToast(id) }],
  });
}

/** Restarts into the downloaded version. Unsaved edits are kept as drafts, so they are there after the restart. */
export async function restartToUpdate(): Promise<void> {
  try {
    flushDrafts();
    await api.updateRestart();
  } catch (e) {
    toastError('Could not restart', e);
  }
}

// ---- release notes (the published GitHub releases, shown in Settings → Updates)

export interface ReleaseNote {
  version: string;
  date: string;
  body: string;
  url: string;
}

export const notes = reactive({ loading: false, loaded: false, error: '', releases: [] as ReleaseNote[] });

export async function loadNotes(refresh = false): Promise<void> {
  if (notes.loading || (notes.loaded && !refresh)) return;
  notes.loading = true;
  notes.error = '';
  try {
    notes.releases = (await api.updateNotes(refresh)).releases;
    notes.loaded = true;
  } catch (e) {
    notes.error = errorText(e);
  } finally {
    notes.loading = false;
  }
}
