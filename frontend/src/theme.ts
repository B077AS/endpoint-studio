import { computed, reactive, watch } from 'vue';
import { accentByKey } from './accents';
import { api, type Preference, type Settings } from './api';

// Theme, accent, density, font sizes and the code font. Java remembers them and injects them as window.__STUDIO__ so the first paint
// is right; here they are applied to the page (data attributes + CSS variables) and the native title bar is repainted to match.

const boot = window.__STUDIO__;
const darkQuery = matchMedia('(prefers-color-scheme: dark)');

export const appearance = reactive({
  preference: (boot?.settings.preference ?? 'system') as Preference,
  accent: boot?.settings.accent ?? 'none',
  density: boot?.settings.density ?? 'comfortable',
  fontSize: boot?.settings.fontSize ?? 13,
  codeFont: boot?.settings.codeFont ?? 'JetBrains Mono',
  coloredMethods: boot?.settings.coloredMethods ?? false,
  systemDark: darkQuery.matches,
});

export const scheme = computed<'light' | 'dark'>(() =>
  appearance.preference === 'system' ? (appearance.systemDark ? 'dark' : 'light') : appearance.preference,
);

const HEX = /^#[0-9a-f]{6}$/i;

function applyTheme(): void {
  const root = document.documentElement;
  const dark = scheme.value === 'dark';
  const accent = accentByKey(appearance.accent);
  root.dataset.theme = scheme.value;
  root.dataset.density = appearance.density;
  root.dataset.colored = String(appearance.coloredMethods);
  root.dataset.accent = appearance.accent;
  root.style.setProperty('--accent', dark ? accent.dark : accent.light);
  root.style.setProperty('--on-accent', dark ? accent.onDark : accent.onLight);
  root.style.setProperty('--focus', appearance.accent === 'none' ? (dark ? '#a3a3a3' : '#57534e') : dark ? accent.dark : accent.light);
  root.style.setProperty('--fs', `${appearance.fontSize}px`);
  root.style.setProperty('--fs-sm', `${appearance.fontSize - 1}px`);
  root.style.setProperty('--check', appearance.fontSize === 14 ? '14px' : '13px');
  root.style.setProperty(
    '--mono',
    `'${appearance.codeFont}', monospace`,
  );

  const css = getComputedStyle(root);
  const background = css.getPropertyValue('--bg-side').trim();
  const text = css.getPropertyValue('--text').trim();
  if (!HEX.test(background) || !HEX.test(text)) return;
  api
    .setTheme({ preference: appearance.preference, accent: appearance.accent, scheme: scheme.value, background, text })
    .catch((e) => console.warn('Could not update the window theme:', e));
}

/** Takes appearance values from saved settings (after Settings → Appearance changed them). */
export function adoptSettings(s: Settings): void {
  appearance.preference = s.preference;
  appearance.accent = s.accent;
  appearance.density = s.density;
  appearance.fontSize = s.fontSize;
  appearance.codeFont = s.codeFont;
  appearance.coloredMethods = s.coloredMethods;
}

let started = false;

export function initTheme(): void {
  if (started) return;
  started = true;
  darkQuery.addEventListener('change', (e) => {
    appearance.systemDark = e.matches;
  });
  watch(
    () => [scheme.value, appearance.accent, appearance.preference, appearance.density, appearance.fontSize, appearance.codeFont, appearance.coloredMethods],
    applyTheme,
    { immediate: true, flush: 'sync' },
  );
}

/** Fonts bundled with the app (styles/fonts.css): always there. The others are the system's. */
const BUNDLED = new Set(['JetBrains Mono', 'Fira Code', 'Source Code Pro', 'Ubuntu Mono', 'monospace']);
let canvas: CanvasRenderingContext2D | null = null;

/** Whether a code font can be drawn: bundled, or installed (its width differs from both generic fallbacks it would otherwise get). */
export function fontAvailable(name: string): boolean {
  if (BUNDLED.has(name)) return true;
  canvas ??= document.createElement('canvas').getContext('2d');
  if (!canvas) return true;
  const sample = 'mmmmmmmmmmlli0Oo';
  const width = (font: string) => {
    canvas!.font = `72px ${font}`;
    return canvas!.measureText(sample).width;
  };
  return width(`'${name}', monospace`) !== width('monospace') || width(`'${name}', serif`) !== width('serif');
}
