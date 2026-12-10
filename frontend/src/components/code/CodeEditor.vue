<script setup lang="ts">
// CodeMirror 6 for every code surface: request bodies, scripts, the response viewer (read-only), raw views. Coloured from the theme's
// CSS variables, so it follows Graphite/Paper and the "coloured syntax" setting. {{variables}} are marked and offered as completions.
import { autocompletion, closeBrackets, closeBracketsKeymap, completionKeymap, type CompletionContext } from '@codemirror/autocomplete';
import { defaultKeymap, history, historyKeymap, indentWithTab } from '@codemirror/commands';
import { html } from '@codemirror/lang-html';
import { javascript } from '@codemirror/lang-javascript';
import { json } from '@codemirror/lang-json';
import { xml } from '@codemirror/lang-xml';
import {
  bracketMatching,
  foldGutter,
  foldKeymap,
  HighlightStyle,
  indentOnInput,
  syntaxHighlighting,
} from '@codemirror/language';
import { highlightSelectionMatches, search, searchKeymap } from '@codemirror/search';
import { Compartment, EditorState, type Extension } from '@codemirror/state';
import {
  Decoration,
  drawSelection,
  closeHoverTooltips,
  EditorView,
  highlightActiveLine,
  highlightActiveLineGutter,
  hoverTooltip,
  keymap,
  lineNumbers,
  MatchDecorator,
  placeholder as placeholderExt,
  ViewPlugin,
  type DecorationSet,
  type ViewUpdate,
} from '@codemirror/view';
import { tags as t } from '@lezer/highlight';
import { createApp, h, inject, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import VariableCard from '../request/VariableCard.vue';
import { VARIABLE_CONTEXT } from '../request/varContext';

const props = withDefaults(
  defineProps<{
    modelValue: string;
    language?: string;
    readonly?: boolean;
    lineNumbers?: boolean;
    wrap?: boolean;
    placeholder?: string;
    minHeight?: string;
    maxHeight?: string;
    variables?: string[];
    ariaLabel?: string;
  }>(),
  { language: 'text', readonly: false, lineNumbers: true, wrap: true, placeholder: '', minHeight: '0', maxHeight: 'none', variables: () => [], ariaLabel: 'Code' },
);
const emit = defineEmits<{ 'update:modelValue': [value: string] }>();

const host = ref<HTMLDivElement | null>(null);
let view: EditorView | null = null;
const languageConf = new Compartment();
const wrapConf = new Compartment();
const readonlyConf = new Compartment();

function languageExt(lang: string): Extension {
  switch (lang) {
    case 'json':
    case 'graphql-variables':
      return json();
    case 'xml':
    case 'soap':
      return xml();
    case 'html':
      return html();
    case 'javascript':
    case 'js':
      return javascript();
    default:
      return [];
  }
}

const highlight = HighlightStyle.define([
  { tag: [t.propertyName, t.attributeName], color: 'var(--syn-key)' },
  { tag: [t.string, t.special(t.string)], color: 'var(--syn-string)' },
  { tag: [t.number, t.integer, t.float], color: 'var(--syn-number)' },
  { tag: [t.bool, t.null, t.atom, t.keyword], color: 'var(--syn-literal)' },
  { tag: [t.tagName, t.typeName], color: 'var(--syn-tag)' },
  { tag: [t.attributeValue], color: 'var(--syn-string)' },
  { tag: [t.comment, t.lineComment, t.blockComment], color: 'var(--syn-comment)', fontStyle: 'italic' },
  { tag: [t.punctuation, t.bracket, t.separator, t.angleBracket], color: 'var(--syn-punct)' },
  { tag: [t.definition(t.variableName), t.function(t.variableName)], color: 'var(--syn-key)' },
]);

const theme = EditorView.theme({
  '&': { color: 'var(--text)', backgroundColor: 'transparent', fontSize: 'calc(var(--fs) - 0.5px)', height: '100%' },
  '.cm-scroller': { fontFamily: 'var(--mono)', lineHeight: '1.6', overflow: 'auto' },
  '.cm-content': { caretColor: 'var(--text)', padding: '6px 0' },
  '.cm-gutters': { backgroundColor: 'transparent', color: 'var(--text-3)', border: 'none' },
  '.cm-lineNumbers .cm-gutterElement': { padding: '0 8px 0 10px', minWidth: '28px' },
  '.cm-activeLine': { backgroundColor: 'color-mix(in srgb, var(--text) 4%, transparent)' },
  '.cm-activeLineGutter': { backgroundColor: 'transparent', color: 'var(--text-2)' },
  '&.cm-focused': { outline: 'none' },
  '&.cm-focused .cm-cursor': { borderLeftColor: 'var(--text)' },
  '.cm-selectionBackground, &.cm-focused .cm-selectionBackground, ::selection': {
    backgroundColor: 'color-mix(in srgb, var(--accent) 22%, transparent) !important',
  },
  '.cm-foldGutter .cm-gutterElement': { color: 'var(--text-3)', cursor: 'pointer', padding: '0 4px' },
  '.cm-foldPlaceholder': { backgroundColor: 'var(--var-bg)', border: 'none', color: 'var(--text-2)', padding: '0 4px', borderRadius: '3px' },
  '.cm-matchingBracket': { backgroundColor: 'var(--bg-selected)', outline: '1px solid var(--border-strong)' },
  '.cm-searchMatch': { backgroundColor: 'color-mix(in srgb, var(--warn) 30%, transparent)' },
  '.cm-searchMatch.cm-searchMatch-selected': { backgroundColor: 'color-mix(in srgb, var(--warn) 55%, transparent)' },
  '.cm-selectionMatch': { backgroundColor: 'var(--bg-selected)' },
  '.cm-var': { backgroundColor: 'var(--var-bg)', borderRadius: '3px' },
  '.cm-placeholder': { color: 'var(--text-3)' },
  '.cm-panels': { backgroundColor: 'var(--bg-side)', color: 'var(--text)', borderTop: '1px solid var(--border)' },
  '.cm-panels-bottom': { borderTop: '1px solid var(--border)' },
  '.cm-panel input, .cm-panel button': { font: 'inherit', fontSize: 'var(--fs-sm)' },
  '.cm-textfield': { background: 'var(--bg-field)', color: 'var(--text)', border: '1px solid var(--border-strong)', borderRadius: '3px' },
  '.cm-button': { background: 'var(--bg-raised)', color: 'var(--text)', border: '1px solid var(--border-strong)', backgroundImage: 'none', borderRadius: '3px' },
  '.cm-tooltip': { backgroundColor: 'var(--bg-raised)', border: '1px solid var(--border-strong)', color: 'var(--text)' },
  '.cm-tooltip-autocomplete > ul > li[aria-selected]': { backgroundColor: 'var(--bg-selected)', color: 'var(--text)' },
});

/** {{name}} gets a quiet grey box, like everywhere else in the app. */
const variableMarks = ViewPlugin.fromClass(
  class {
    decorations: DecorationSet;
    matcher = new MatchDecorator({ regexp: /\{\{[^{}\n]+\}\}/g, decoration: () => Decoration.mark({ class: 'cm-var' }) });
    constructor(v: EditorView) {
      this.decorations = this.matcher.createDeco(v);
    }
    update(u: ViewUpdate) {
      this.decorations = this.matcher.updateDeco(u, this.decorations);
    }
  },
  { decorations: (v) => v.decorations },
);

const variableContext = inject(VARIABLE_CONTEXT, null);

/** Resting the pointer on a {{variable}} shows the same card as in the URL bar (only inside a request, where the variables are known). */
const variableHover = hoverTooltip(
  (v, pos) => {
    if (!variableContext) return null;
    const line = v.state.doc.lineAt(pos);
    const re = /\{\{([^{}\n]+)\}\}/g;
    let m: RegExpExecArray | null;
    while ((m = re.exec(line.text)) !== null) {
      const from = line.from + m.index;
      const to = from + m[0].length;
      if (pos < from || pos > to) continue;
      const name = m[1].trim();
      return {
        pos: from,
        end: to,
        above: false,
        create() {
          const dom = document.createElement('div');
          dom.style.cssText = 'border:0;background:transparent';
          const app = createApp({
            render: () =>
              h(VariableCard, {
                name,
                info: variableContext.known.value.get(name),
                homes: variableContext.homes.value,
                style: { position: 'static' },
                onClose: () => view?.dispatch({ effects: closeHoverTooltips }),
              }),
          });
          app.mount(dom);
          return { dom, destroy: () => app.unmount() };
        },
      };
    }
    return null;
  },
  { hoverTime: 350 },
);

function variableCompletions(context: CompletionContext) {
  const match = context.matchBefore(/\{\{[\w$.-]*/);
  if (!match) return null;
  return {
    from: match.from + 2,
    options: props.variables.map((name) => ({ label: name, type: name.startsWith('$') ? 'function' : 'variable', apply: `${name}}}` })),
    validFor: /^[\w$.-]*$/,
  };
}

onMounted(() => {
  const extensions: Extension[] = [
    props.lineNumbers ? [lineNumbers(), highlightActiveLineGutter(), foldGutter()] : [],
    history(),
    drawSelection(),
    indentOnInput(),
    bracketMatching(),
    closeBrackets(),
    highlightActiveLine(),
    highlightSelectionMatches(),
    search({ top: false }),
    syntaxHighlighting(highlight),
    variableMarks,
    variableHover,
    autocompletion({ override: [variableCompletions], icons: false }),
    keymap.of([...closeBracketsKeymap, ...defaultKeymap, ...searchKeymap, ...historyKeymap, ...foldKeymap, ...completionKeymap, indentWithTab]),
    languageConf.of(languageExt(props.language)),
    wrapConf.of(props.wrap ? EditorView.lineWrapping : []),
    readonlyConf.of([EditorState.readOnly.of(props.readonly), EditorView.editable.of(!props.readonly)]),
    theme,
    props.placeholder ? placeholderExt(props.placeholder) : [],
    EditorView.contentAttributes.of({ 'aria-label': props.ariaLabel }),
    EditorView.updateListener.of((u) => {
      if (u.docChanged) emit('update:modelValue', u.state.doc.toString());
    }),
  ];
  view = new EditorView({ state: EditorState.create({ doc: props.modelValue, extensions }), parent: host.value! });
});

watch(
  () => props.modelValue,
  (value) => {
    if (view && value !== view.state.doc.toString()) {
      view.dispatch({ changes: { from: 0, to: view.state.doc.length, insert: value } });
    }
  },
);
watch(() => props.language, (lang) => view?.dispatch({ effects: languageConf.reconfigure(languageExt(lang)) }));
watch(() => props.wrap, (w) => view?.dispatch({ effects: wrapConf.reconfigure(w ? EditorView.lineWrapping : []) }));
watch(() => props.readonly, (r) => view?.dispatch({ effects: readonlyConf.reconfigure([EditorState.readOnly.of(r), EditorView.editable.of(!r)]) }));

onBeforeUnmount(() => {
  view?.destroy();
  view = null;
});

defineExpose({
  focus: () => view?.focus(),
  /** Replaces the whole text and keeps it in the undo history (used by Beautify). */
  replaceAll: (text: string) => view?.dispatch({ changes: { from: 0, to: view.state.doc.length, insert: text } }),
});
</script>

<template>
  <div ref="host" class="code" :style="{ minHeight, maxHeight }"></div>
</template>

<style scoped>
.code {
  display: flex;
  flex-direction: column;
  min-width: 0;
  overflow: hidden;
}
.code :deep(.cm-editor) {
  flex: 1;
  min-height: inherit;
  max-height: inherit;
}
</style>
