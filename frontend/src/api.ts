// One typed function per Java handler (Handlers.java, App.java), and the types of what goes back and forth. The shapes mirror the
// Java records exactly (Gson leaves nulls out, hence the optional fields): keep both sides in sync by hand.
import { call } from './jolt';

// ------------------------------------------------------------------------------------------------ request documents

export interface KeyValue {
  key: string;
  value: string;
  enabled?: boolean | null;
  description?: string | null;
}

export interface FileRef {
  path: string;
  name?: string | null;
}

export interface MultipartPart {
  key: string;
  kind: 'text' | 'file';
  value: string;
  files: FileRef[];
  contentType?: string | null;
  fileName?: string | null;
  enabled?: boolean | null;
  description?: string | null;
}

export type BodyMode = 'none' | 'json' | 'xml' | 'text' | 'html' | 'javascript' | 'form' | 'multipart' | 'binary' | 'graphql';

export interface Body {
  mode: BodyMode;
  text: string;
  contentType?: string | null;
  form: KeyValue[];
  multipart: MultipartPart[];
  file?: FileRef | null;
  graphql?: { query: string; variables: string; operationName?: string | null } | null;
  formSpaceAsPlus?: boolean | null;
}

export interface Auth {
  type: string;
  fields: Record<string, string>;
}

export interface RequestSettings {
  timeoutMs?: number | null;
  followRedirects?: boolean | null;
  maxRedirects?: number | null;
  verifyTls?: boolean | null;
  httpVersion?: string | null;
  encodeUrl?: boolean | null;
  cookieJar?: boolean | null;
  keepMethodOnRedirect?: boolean | null;
  forwardAuthOnRedirect?: boolean | null;
  autoHeaders?: string | null;
}

export interface Check {
  id: string;
  enabled?: boolean | null;
  source: string;
  path: string;
  op: string;
  expected: string;
}

export interface Capture {
  id: string;
  enabled?: boolean | null;
  source: string;
  path: string;
  variable: string;
  scope: string;
}

export interface SoapSpec {
  version: '1.1' | '1.2';
  action: string;
  wsdlId?: string | null;
  service?: string | null;
  port?: string | null;
  operation?: string | null;
}

export interface WsSecurity {
  type: 'none' | 'usernameToken';
  username: string;
  password: string;
  digest?: boolean | null;
  nonce?: boolean | null;
  created?: boolean | null;
  timestampTtl?: number | null;
  mustUnderstand?: boolean | null;
}

export interface RequestSpec {
  v?: number;
  method: string;
  url: string;
  params: KeyValue[];
  pathVars: KeyValue[];
  headers: KeyValue[];
  body: Body;
  auth: Auth;
  settings: RequestSettings;
  checks: Check[];
  captures: Capture[];
  scripts: { pre: string; post: string };
  description: string;
  soap?: SoapSpec | null;
  wsSecurity?: WsSecurity | null;
}

export interface Variable {
  key: string;
  value: string;
  enabled?: boolean | null;
  secret?: boolean | null;
  description?: string | null;
}

export interface ContainerSpec {
  auth: Auth;
  headers: KeyValue[];
  variables: Variable[];
  scripts: { pre: string; post: string };
  description: string;
}

// ------------------------------------------------------------------------------------------------ store records

export type ItemKind = 'collection' | 'folder' | 'request';

export interface TreeItem {
  id: string;
  parentId?: string | null;
  kind: ItemKind;
  protocol?: string | null;
  name: string;
  method?: string | null;
  sort: number;
  dirty: boolean;
}

export interface Item {
  id: string;
  workspaceId: string;
  parentId?: string | null;
  kind: ItemKind;
  protocol?: string | null;
  name: string;
  sort: number;
  data: unknown;
  draft?: unknown;
  created: number;
  updated: number;
}

export interface Workspace {
  id: string;
  name: string;
  sort: number;
  globals: Variable[];
}

export interface Environment {
  id: string;
  workspaceId: string;
  name: string;
  color?: string | null;
  isProtected: boolean;
  sort: number;
  variables: Variable[];
}

export interface HistorySummary {
  id: string;
  itemId?: string | null;
  protocol: string;
  method: string;
  url: string;
  status: number;
  error?: string | null;
  timeMs: number;
  size: number;
  at: number;
}

export interface Cookie {
  name: string;
  value: string;
  domain: string;
  hostOnly: boolean;
  path: string;
  expires?: number | null;
  secure: boolean;
  httpOnly: boolean;
  sameSite?: string | null;
  created: number;
}

export type VariableHome = 'environment' | 'collection' | 'globals';

export interface VisibleVariable {
  name: string;
  value: string;
  /** display name of the scope: the environment's or collection's name, or "Globals" */
  scope: string;
  kind: VariableHome;
  /** the environment, collection or workspace the variable is stored in */
  ownerId: string;
  secret: boolean;
  shadowed: boolean;
}

// ------------------------------------------------------------------------------------------------ execution results

export interface Header {
  name: string;
  value: string;
}

export interface Timing {
  dns: number;
  connect: number;
  tls: number;
  send: number;
  waiting: number;
  download: number;
  total: number;
}

export interface CertificateInfo {
  subject: string;
  issuer: string;
  notBefore: number;
  notAfter: number;
  names: string[];
  serial: string;
  sha256: string;
  keyAlgorithm: string;
  signatureAlgorithm: string;
}

export interface BodyInfo {
  kind: 'text' | 'binary' | 'empty';
  mediaType?: string | null;
  charset?: string | null;
  charsetSource?: string | null;
  text?: string | null;
  truncated: boolean;
  size: number;
  format: string;
  preview?: 'image' | 'svg' | 'pdf' | 'audio' | 'video' | 'html' | null;
  complete: boolean;
  note?: string | null;
  encodings: string[];
  fileName: string;
}

export interface CheckResult {
  id: string;
  passed: boolean;
  actual?: string | null;
  message?: string | null;
}

export interface CaptureResult {
  id: string;
  variable: string;
  scope: string;
  value?: string | null;
  message?: string | null;
}

export interface Hop {
  method: string;
  url: string;
  status: number;
  reason: string;
  responseHeaders: Header[];
  timing: Timing;
  kind: 'redirect' | 'auth' | 'final';
  note?: string | null;
}

export interface ExecutionResult {
  id: string;
  error?: { phase: string; message: string; hint?: string | null } | null;
  status: number;
  reason: string;
  version: string;
  headers: Header[];
  trailers: Header[];
  interim: { status: number; reason: string; headers: Header[] }[];
  timing: Timing;
  totalMs: number;
  sizes: { headers: number; bodyWire: number; bodyDecoded: number; requestHeaders: number; requestBody: number };
  remoteAddress?: string | null;
  proxy?: string | null;
  tls?: { protocol: string; cipher: string; certificates: CertificateInfo[] } | null;
  body?: BodyInfo | null;
  hops: Hop[];
  sent?: { method: string; url: string; head: string; body?: string | null; bodyBytes: number; bodyIsText: boolean } | null;
  cookies: { name: string; value: string; domain: string; path: string; action: 'stored' | 'deleted' | 'refused'; reason?: string | null }[];
  checks: CheckResult[];
  captures: CaptureResult[];
  unresolved: string[];
  warnings: string[];
  startedAt: number;
}

// ------------------------------------------------------------------------------------------------ settings

export type Preference = 'system' | 'light' | 'dark';

export interface Settings {
  preference: Preference;
  accent: string;
  density: 'compact' | 'comfortable';
  scheme?: 'light' | 'dark' | null;
  backgroundRgb: number;
  textRgb: number;
  fontSize: number;
  codeFont: string;
  wrap: boolean;
  responsePosition: 'auto' | 'right' | 'below';
  openRequests: 'sidebar' | 'tabs';
  coloredMethods: boolean;
  historyKeep: number;
  sidebarWidth: number;
  splitPercent: number;
  requests: {
    timeoutMs: number;
    connectTimeoutMs: number;
    followRedirects: boolean;
    maxRedirects: number;
    keepMethodOnRedirect: boolean;
    forwardAuthOnRedirect: boolean;
    verifyTls: boolean;
    httpVersion: string;
    userAgent?: string | null;
    cookieJar: boolean;
    encodeUrl: boolean;
    reuseConnections: boolean;
    maxBodyMb: number;
    tlsMin?: string | null;
    tlsMax?: string | null;
  };
  network: {
    proxyMode: 'none' | 'system' | 'manual';
    proxyType: 'http' | 'socks5' | 'socks4';
    proxyHost: string;
    proxyPort: number;
    proxyUser: string;
    proxyRemoteDns: boolean;
    noProxy: string[];
    resolve: Record<string, string>;
  };
  updates: { checkAtStartup: boolean };
  certificates: { caFiles: string[]; clients: { host: string; certFile: string; keyFile?: string | null; name?: string | null }[]; caNames: Record<string, string> };
}

export interface PickedFile {
  path: string;
  name: string;
  size?: number;
  exists: boolean;
}

export interface OAuthToken {
  accessToken: string;
  tokenType: string;
  expiresAt?: number | null;
  refreshToken?: string | null;
  scope?: string | null;
}

declare global {
  interface Window {
    __STUDIO__?: { settings: Settings; dev: boolean; smoke: boolean; platform: 'windows' | 'linux' };
  }
}

// ------------------------------------------------------------------------------------------------ calls

export const api = {
  // window and app
  ready: () => call<{ ok: true }>('window.ready'),
  setTheme: (t: { preference: Preference; accent: string; scheme: 'light' | 'dark'; background: string; text: string }) =>
    call<{ ok: true }>('window.setTheme', t),
  setLayout: (sidebarWidth: number, splitPercent: number) => call<{ ok: true }>('window.setLayout', { sidebarWidth, splitPercent }),
  info: () => call<{ os: string; java: string; version: string; jolt: string; dataDir: string }>('app.info'),
  updateStatus: () => call<{ supported: boolean; reason?: string; version?: string; lastChecked?: number; downloaded?: string }>('update.status'),
  updateCheck: () => call<{ available: boolean; version: string; size: number; downloaded: boolean; checkedAt: number }>('update.check'),
  updateDownload: () => call<{ version: string }>('update.download'),
  updateNotes: (refresh: boolean) => call<{ releases: { version: string; date: string; body: string; url: string }[] }>('update.notes', { refresh }),
  updateRestart: () => call<{ ok: true }>('update.restart'),
  openExternal: (url: string) => call<{ ok: true }>('app.openExternal', { url }),
  readClipboard: () => call<{ text: string }>('clipboard.readText'),
  writeClipboard: (text: string) => call<{ ok: true }>('clipboard.writeText', { text }),

  // settings
  settings: () => call<{ settings: Settings; secretsPersistent: boolean; secretsNote: string }>('settings.get'),
  saveSettings: (s: Settings) => call<{ settings: Settings }>('settings.save', s as unknown as Record<string, unknown>),
  setSecret: (key: string, value: string) => call<{ ok: true }>('secret.set', { key, value }),
  getSecret: (key: string) => call<{ value: string }>('secret.get', { key }),
  hasSecret: (key: string) => call<{ has: boolean }>('secret.has', { key }),
  testCert: (certFile: string, keyFile: string | null, passphrase: string) => call<{ ok: boolean; message: string }>('cert.test', { certFile, keyFile, passphrase }),

  // workspaces
  workspaces: () => call<{ workspaces: Workspace[] }>('workspace.list'),
  createWorkspace: (name: string) => call<Workspace>('workspace.create', { name }),
  renameWorkspace: (id: string, name: string) => call<{ ok: true }>('workspace.rename', { id, name }),
  deleteWorkspace: (id: string) => call<{ ok: true }>('workspace.delete', { id }),
  setGlobals: (workspaceId: string, variables: Variable[]) => call<Workspace>('workspace.setGlobals', { workspaceId, variables }),

  // tree
  tree: (workspaceId: string) => call<{ items: TreeItem[] }>('items.tree', { workspaceId }),
  item: (id: string) => call<Item>('items.get', { id }),
  createItem: (p: { workspaceId: string; parentId?: string | null; kind: ItemKind; protocol?: string | null; name: string; data?: unknown; afterId?: string | null }) =>
    call<Item>('items.create', p),
  renameItem: (id: string, name: string) => call<{ ok: true }>('items.rename', { id, name }),
  moveItem: (id: string, parentId: string | null, beforeId: string | null) => call<{ ok: true }>('items.move', { id, parentId, beforeId }),
  duplicateItem: (id: string) => call<Item>('items.duplicate', { id }),
  deleteItem: (id: string) => call<{ ok: true }>('items.delete', { id }),
  saveDraft: (id: string, data: unknown) => call<{ ok: true }>('items.saveDraft', { id, data }),
  commit: (id: string, data?: unknown) => call<Item>('items.commit', { id, data }),
  discard: (id: string) => call<Item>('items.discard', { id }),
  ancestors: (id: string) => call<{ items: Item[] }>('items.ancestors', { id }),
  requestsUnder: (id: string) => call<{ items: Item[] }>('items.requestsUnder', { id }),

  // environments and variables
  environments: (workspaceId: string) => call<{ environments: Environment[] }>('env.list', { workspaceId }),
  createEnvironment: (workspaceId: string, name: string, color: string | null, variables: Variable[] = []) =>
    call<Environment>('env.create', { workspaceId, name, color, variables }),
  updateEnvironment: (e: { id: string; name: string; color?: string | null; isProtected: boolean; variables: Variable[] }) =>
    call<Environment>('env.update', e),
  duplicateEnvironment: (id: string) => call<Environment>('env.duplicate', { id }),
  deleteEnvironment: (id: string) => call<{ ok: true }>('env.delete', { id }),
  visibleVariables: (workspaceId: string, itemId: string | null, environmentId: string | null) =>
    call<{ variables: VisibleVariable[] }>('vars.visible', { workspaceId, itemId, environmentId }),

  // sending
  send: (p: { workspaceId: string; itemId: string | null; request: RequestSpec; environmentId: string | null; locals?: Record<string, string>; sendId: string; saveHistory?: boolean }) =>
    call<{ result: ExecutionResult; locals: Record<string, string> }>('send.execute', p),
  cancel: (sendId: string) => call<{ cancelled: boolean }>('send.cancel', { sendId }),
  oauth2Token: (workspaceId: string, itemId: string | null, auth: Auth, environmentId: string | null, force: boolean) =>
    call<{ token: OAuthToken }>('oauth2.token', { workspaceId, itemId, auth, environmentId, force }),
  oauth2Cached: (workspaceId: string, itemId: string | null, auth: Auth, environmentId: string | null) =>
    call<{ token?: OAuthToken }>('oauth2.cached', { workspaceId, itemId, auth, environmentId }),
  oauth2Clear: (workspaceId: string, itemId: string | null, auth: Auth, environmentId: string | null) =>
    call<{ ok: true }>('oauth2.clear', { workspaceId, itemId, auth, environmentId }),

  // response bodies
  responseBody: (id: string, offset: number, length: number, encoding: 'text' | 'base64', raw = false) =>
    call<{ data: string; size: number; offset: number; length: number }>('response.body', { id, offset, length, encoding, raw }),
  decode: (id: string, charset: string) => call<{ text: string }>('response.decode', { id, charset }),
  saveResponse: (id: string, raw = false) => call<{ saved: boolean; path?: string }>('response.save', { id, raw }),
  filter: (p: { id?: string; text?: string; kind: 'jsonpath' | 'xpath'; expression: string }) =>
    call<{ results: string[]; count: number }>('response.filter', p),

  // history
  history: (workspaceId: string, itemId: string | null, search: string | null, limit = 200, offset = 0) =>
    call<{ entries: HistorySummary[] }>('history.list', { workspaceId, itemId, search, limit, offset }),
  historyEntry: (id: string) => call<{ summary: HistorySummary; request: RequestSpec; response: ExecutionResult }>('history.get', { id }),
  previous: (itemId: string, before: number) =>
    call<{ summary?: HistorySummary; request?: RequestSpec; response?: ExecutionResult }>('history.previous', { itemId, before }),
  deleteHistory: (id: string) => call<{ ok: true }>('history.delete', { id }),
  clearHistory: (workspaceId: string) => call<{ ok: true }>('history.clear', { workspaceId }),

  // cookies
  cookies: (workspaceId: string) => call<{ cookies: Cookie[] }>('cookies.list', { workspaceId }),
  putCookie: (workspaceId: string, cookie: Cookie) => call<{ ok: true }>('cookies.put', { workspaceId, cookie }),
  deleteCookie: (workspaceId: string, domain: string, path: string, name: string) =>
    call<{ ok: true }>('cookies.delete', { workspaceId, domain, path, name }),
  clearCookies: (workspaceId: string, domain: string | null) => call<{ ok: true }>('cookies.clear', { workspaceId, domain }),

  // app state
  getState: <T>(key: string) => call<{ value?: T }>('state.get', { key }),
  putState: (key: string, value: unknown) => call<{ ok: true }>('state.put', { key, value }),

  // import and export
  importData: (p: { workspaceId: string; text: string | null; url: string | null; path: string | null }) =>
    call<{ format: string; summary: string; collectionId?: string; firstRequestId?: string; request?: RequestSpec; name?: string; warnings?: string[] }>('transfer.import', p),
  refreshWsdl: (workspaceId: string, collectionId: string) =>
    call<{ summary: string; added: string[]; missing: string[]; warnings: string[] }>('transfer.refreshWsdl', { workspaceId, collectionId }),
  exportCollection: (p: { workspaceId: string; itemId: string | null; format: 'native' | 'postman'; includeEnvironments: boolean }) =>
    call<{ saved: boolean; path?: string }>('transfer.export', p),
  codegen: (p: { workspaceId: string; itemId: string | null; request: RequestSpec; environmentId: string | null; language: string }) =>
    call<{ code: string; languages: { id: string; label: string }[] }>('transfer.codegen', p),

  // files
  pickFiles: (title: string, multiple = true) => call<{ files: PickedFile[] }>('files.pick', { title, multiple }),
  fileInfo: (paths: string[]) => call<{ files: PickedFile[] }>('files.info', { paths }),
};
