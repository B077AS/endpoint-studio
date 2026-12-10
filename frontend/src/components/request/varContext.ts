// What a request editor shares with the fields inside it: which {{variables}} exist and where a new one can be saved. Provided by the
// request page; a field outside it (no context) behaves as a plain input.
import type { ComputedRef, InjectionKey } from 'vue';
import type { VariableHome, VisibleVariable } from '../../api';

/** a place where a variable that does not exist yet can be saved */
export interface Home {
  kind: VariableHome;
  id: string;
  label: string;
}

export interface VariableContext {
  known: ComputedRef<Map<string, VisibleVariable>>;
  homes: ComputedRef<Home[]>;
}

export const VARIABLE_CONTEXT: InjectionKey<VariableContext> = Symbol('variable-context');
