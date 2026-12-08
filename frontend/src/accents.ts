// The accent colours. "none" keeps the app pure black and white (the primary button is the text colour inverted); the others colour
// the Send button, focus rings, selection and checked toggles. Each has a value for light and dark mode and the text colour readable on
// it. The keys must match Settings.ACCENTS in Java.

export interface Accent {
  key: string;
  name: string;
  light: string;
  dark: string;
  onLight: string;
  onDark: string;
}

export const ACCENTS: Accent[] = [
  { key: 'none', name: 'None', light: '#1c1917', dark: '#ededed', onLight: '#ffffff', onDark: '#161616' },
  { key: 'blue', name: 'Blue', light: '#2a62d9', dark: '#6d9eff', onLight: '#ffffff', onDark: '#0b1424' },
  { key: 'teal', name: 'Teal', light: '#0b7f70', dark: '#3cc2ad', onLight: '#ffffff', onDark: '#04201b' },
  { key: 'green', name: 'Green', light: '#2f7d3f', dark: '#6cc17e', onLight: '#ffffff', onDark: '#0a1f0e' },
  { key: 'amber', name: 'Amber', light: '#9a6516', dark: '#e0a63a', onLight: '#ffffff', onDark: '#1d1405' },
  { key: 'orange', name: 'Orange', light: '#c2501a', dark: '#f08a55', onLight: '#ffffff', onDark: '#2a1004' },
  { key: 'red', name: 'Red', light: '#c8302a', dark: '#ff6b61', onLight: '#ffffff', onDark: '#2a0710' },
  { key: 'pink', name: 'Pink', light: '#b8387b', dark: '#ec7fb4', onLight: '#ffffff', onDark: '#2b0a1c' },
  { key: 'violet', name: 'Violet', light: '#6a4bc4', dark: '#a58cf0', onLight: '#ffffff', onDark: '#150c33' },
];

export function accentByKey(key: string): Accent {
  return ACCENTS.find((a) => a.key === key) ?? ACCENTS[0];
}

/** Colours an environment can have (the small square in the picker). */
export const ENV_COLORS = ['#8a8a8a', '#3e9b4f', '#c98a12', '#d64550', '#2f6feb', '#8a5cd8', '#14a08a', '#d9622b'];
