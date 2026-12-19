import { reactive } from 'vue';
import { errorText } from '../jolt';

// Toasts, the confirm/prompt dialogs and which modal is open.

export interface Toast {
  id: number;
  title: string;
  text?: string;
  warning?: boolean;
  /** Buttons under the text; the note stays until one is pressed or it is closed. */
  actions?: { label: string; primary?: boolean; run: () => void }[];
  /** 0..1 draws a bar; null a bar that only moves. Such a note stays until it is dismissed. */
  progress?: number | null;
  sticky?: boolean;
}

export type ModalName = 'settings' | 'environments' | 'cookies' | 'container' | 'history-entry' | 'import' | 'export' | 'code' | null;

export const ui = reactive({
  toasts: [] as Toast[],
  modal: null as ModalName,
  modalArg: null as unknown,
  palette: false,
  settingsSection: 'appearance' as string,
  sidebarMode: 'collections' as 'collections' | 'history',
  dialog: null as null | {
    kind: 'confirm' | 'prompt';
    title: string;
    text?: string;
    confirm: string;
    danger?: boolean;
    value?: string;
    placeholder?: string;
    resolve: (v: string | boolean | null) => void;
  },
});

let toastId = 0;

export function toast(title: string, text?: string, warning = false): number {
  const id = ++toastId;
  ui.toasts.push({ id, title, text, warning });
  setTimeout(() => dismissToast(id), warning ? 8000 : 4000);
  return id;
}

/** A note that stays until dismissed: with buttons, and/or a progress bar. Returns its id. */
export function stickyToast(title: string, text: string | undefined, extra: Pick<Toast, 'actions' | 'progress'> = {}): number {
  const id = ++toastId;
  ui.toasts.push({ id, title, text, sticky: true, ...extra });
  return id;
}

export function changeToast(id: number, change: Partial<Pick<Toast, 'title' | 'text' | 'actions' | 'progress'>>): void {
  const t = ui.toasts.find((x) => x.id === id);
  if (t) Object.assign(t, change);
}

export function toastError(title: string, error: unknown): void {
  toast(title, errorText(error), true);
}

export function dismissToast(id: number): void {
  const i = ui.toasts.findIndex((t) => t.id === id);
  if (i >= 0) ui.toasts.splice(i, 1);
}

export function confirmDialog(title: string, text: string, confirm = 'OK', danger = false): Promise<boolean> {
  return new Promise((resolve) => {
    ui.dialog = { kind: 'confirm', title, text, confirm, danger, resolve: (v) => resolve(v === true) };
  });
}

export function promptDialog(title: string, value = '', confirm = 'OK', placeholder = ''): Promise<string | null> {
  return new Promise((resolve) => {
    ui.dialog = { kind: 'prompt', title, value, confirm, placeholder, resolve: (v) => resolve(typeof v === 'string' ? v : null) };
  });
}

export function openModal(name: Exclude<ModalName, null>, arg: unknown = null): void {
  ui.modal = name;
  ui.modalArg = arg;
}

export function closeModal(): void {
  ui.modal = null;
  ui.modalArg = null;
}
