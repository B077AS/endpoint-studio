// Request documents: defaults for missing fields (Gson leaves empty ones out), new requests, and the URL ↔ query table sync.
import type { Body, ContainerSpec, KeyValue, RequestSpec, Variable } from './api';
import { uid } from './util';

export const METHODS = ['GET', 'POST', 'PUT', 'PATCH', 'DELETE', 'HEAD', 'OPTIONS'];

export function emptyBody(): Body {
  return { mode: 'none', text: '', contentType: null, form: [], multipart: [], file: null, graphql: { query: '', variables: '', operationName: '' }, formSpaceAsPlus: true };
}

export function newRequest(method = 'GET', url = ''): RequestSpec {
  return {
    v: 1,
    method,
    url,
    params: [],
    pathVars: [],
    headers: [],
    body: emptyBody(),
    auth: { type: 'inherit', fields: {} },
    settings: {},
    checks: [],
    captures: [],
    scripts: { pre: '', post: '' },
    description: '',
    soap: null,
    wsSecurity: null,
  };
}

export function newSoapRequest(url = ''): RequestSpec {
  const r = newRequest('POST', url);
  r.soap = { version: '1.1', action: '' };
  r.body = {
    ...emptyBody(),
    mode: 'xml',
    text: `<soapenv:Envelope xmlns:soapenv="http://schemas.xmlsoap.org/soap/envelope/">
  <soapenv:Header/>
  <soapenv:Body>

  </soapenv:Body>
</soapenv:Envelope>`,
  };
  r.wsSecurity = { type: 'none', username: '', password: '', digest: true, nonce: true, created: true, timestampTtl: 0, mustUnderstand: true };
  return r;
}

function rows(list: unknown): KeyValue[] {
  if (!Array.isArray(list)) return [];
  return list.map((r) => ({
    key: String(r?.key ?? ''),
    value: String(r?.value ?? ''),
    enabled: r?.enabled ?? true,
    description: r?.description ?? '',
  }));
}

/** A request document with every field present. */
export function normalizeRequest(raw: unknown): RequestSpec {
  const r = (raw ?? {}) as Partial<RequestSpec>;
  const base = newRequest();
  const body = { ...emptyBody(), ...(r.body ?? {}) } as Body;
  body.form = rows(body.form);
  body.multipart = Array.isArray(body.multipart)
    ? body.multipart.map((p) => ({ key: p.key ?? '', kind: p.kind ?? 'text', value: p.value ?? '', files: p.files ?? [], contentType: p.contentType ?? null, fileName: p.fileName ?? null, enabled: p.enabled ?? true, description: p.description ?? '' }))
    : [];
  body.graphql = { query: body.graphql?.query ?? '', variables: body.graphql?.variables ?? '', operationName: body.graphql?.operationName ?? '' };
  return {
    ...base,
    ...r,
    method: r.method || 'GET',
    url: r.url ?? '',
    params: rows(r.params),
    pathVars: rows(r.pathVars),
    headers: rows(r.headers),
    body,
    auth: { type: r.auth?.type || 'inherit', fields: { ...(r.auth?.fields ?? {}) } },
    settings: { ...(r.settings ?? {}) },
    checks: (r.checks ?? []).map((c) => ({ ...c, id: c.id || uid(), enabled: c.enabled ?? true })),
    captures: (r.captures ?? []).map((c) => ({ ...c, id: c.id || uid(), enabled: c.enabled ?? true })),
    scripts: { pre: r.scripts?.pre ?? '', post: r.scripts?.post ?? '' },
    description: r.description ?? '',
    soap: r.soap ? { version: r.soap.version ?? '1.1', action: r.soap.action ?? '', wsdlId: r.soap.wsdlId ?? null, service: r.soap.service ?? null, port: r.soap.port ?? null, operation: r.soap.operation ?? null } : null,
    wsSecurity: r.wsSecurity ? { type: r.wsSecurity.type ?? 'none', username: r.wsSecurity.username ?? '', password: r.wsSecurity.password ?? '', digest: r.wsSecurity.digest ?? true, nonce: r.wsSecurity.nonce ?? true, created: r.wsSecurity.created ?? true, timestampTtl: r.wsSecurity.timestampTtl ?? 0, mustUnderstand: r.wsSecurity.mustUnderstand ?? true } : null,
  };
}

export function normalizeContainer(raw: unknown): ContainerSpec {
  const c = (raw ?? {}) as Partial<ContainerSpec>;
  return {
    auth: { type: c.auth?.type || 'inherit', fields: { ...(c.auth?.fields ?? {}) } },
    headers: rows(c.headers),
    variables: Array.isArray(c.variables)
      ? (c.variables as Variable[]).map((v) => ({ key: v.key ?? '', value: v.value ?? '', enabled: v.enabled ?? true, secret: v.secret ?? false, description: v.description ?? '' }))
      : [],
    scripts: { pre: c.scripts?.pre ?? '', post: c.scripts?.post ?? '' },
    description: c.description ?? '',
  };
}

// ------------------------------------------------------------------------------------------------ URL bar ↔ query table

/** The text shown in the URL bar: the URL plus the enabled query rows. */
export function displayUrl(spec: RequestSpec): string {
  const [base, fragment] = splitFragment(spec.url);
  const pairs = spec.params.filter((p) => p.enabled !== false && (p.key !== '' || p.value !== ''));
  const query = pairs.map((p) => (p.value === '' && !p.key.endsWith('=') ? p.key : `${p.key}=${p.value}`)).join('&');
  return base + (query ? `?${query}` : '') + (fragment ? `#${fragment}` : '');
}

function splitFragment(url: string): [string, string] {
  const hash = indexOutsideVars(url, '#');
  return hash < 0 ? [url, ''] : [url.slice(0, hash), url.slice(hash + 1)];
}

/** The first index of ch that is not inside a {{variable}}. */
function indexOutsideVars(text: string, ch: string): number {
  let depth = 0;
  for (let i = 0; i < text.length; i++) {
    if (text.startsWith('{{', i)) {
      depth++;
      i++;
    } else if (text.startsWith('}}', i) && depth > 0) {
      depth--;
      i++;
    } else if (depth === 0 && text[i] === ch) {
      return i;
    }
  }
  return -1;
}

/**
 * Applies what was typed in the URL bar: the part before "?" becomes the URL, the query becomes rows. Disabled rows are kept, and rows
 * that keep their key keep their description.
 */
export function applyTypedUrl(spec: RequestSpec, typed: string): void {
  const [withoutFragment, fragment] = splitFragment(typed);
  const q = indexOutsideVars(withoutFragment, '?');
  const base = q < 0 ? withoutFragment : withoutFragment.slice(0, q);
  const query = q < 0 ? '' : withoutFragment.slice(q + 1);
  spec.url = base + (fragment ? `#${fragment}` : '');
  const parsed: KeyValue[] = query
    .split('&')
    .filter((p) => p !== '')
    .map((pair) => {
      const eq = pair.indexOf('=');
      return eq < 0 ? { key: pair, value: '', enabled: true, description: '' } : { key: pair.slice(0, eq), value: pair.slice(eq + 1), enabled: true, description: '' };
    });
  const enabledBefore = spec.params.filter((p) => p.enabled !== false);
  parsed.forEach((p, i) => {
    const match = enabledBefore[i];
    if (match && match.key === p.key) p.description = match.description ?? '';
  });
  const disabled = spec.params.filter((p) => p.enabled === false);
  spec.params = [...parsed, ...disabled];
  syncPathVars(spec);
}

/** Path variables follow the :name segments of the URL, keeping the values of names that stay. */
export function syncPathVars(spec: RequestSpec): void {
  const path = spec.url.replace(/^[a-z][a-z0-9+.-]*:\/\/[^/]*/i, '');
  const names: string[] = [];
  const re = /(?<=\/):([A-Za-z_][A-Za-z0-9_-]*)/g;
  let m: RegExpExecArray | null;
  while ((m = re.exec(path)) !== null) {
    if (!names.includes(m[1])) names.push(m[1]);
  }
  const current = new Map(spec.pathVars.map((p) => [p.key, p]));
  const next = names.map((n) => current.get(n) ?? { key: n, value: '', enabled: true, description: '' });
  if (next.length !== spec.pathVars.length || next.some((p, i) => p !== spec.pathVars[i])) spec.pathVars = next;
}

/** Pastes like "curl ..." are imported elsewhere; this only tells whether the text looks like one. */
export function looksLikeCurl(text: string): boolean {
  return /^\s*curl(\.exe)?\s/i.test(text);
}

export const BODY_MODES: { mode: Body['mode']; label: string }[] = [
  { mode: 'none', label: 'None' },
  { mode: 'json', label: 'JSON' },
  { mode: 'xml', label: 'XML' },
  { mode: 'text', label: 'Text' },
  { mode: 'form', label: 'URL-encoded form' },
  { mode: 'multipart', label: 'Multipart form' },
  { mode: 'binary', label: 'File' },
  { mode: 'graphql', label: 'GraphQL' },
  { mode: 'html', label: 'HTML' },
  { mode: 'javascript', label: 'JavaScript' },
];

export const AUTH_TYPES: { type: string; label: string }[] = [
  { type: 'inherit', label: 'Inherit from parent' },
  { type: 'none', label: 'None' },
  { type: 'basic', label: 'Basic' },
  { type: 'bearer', label: 'Bearer token' },
  { type: 'apikey', label: 'API key' },
  { type: 'digest', label: 'Digest' },
  { type: 'oauth2', label: 'OAuth 2.0' },
  { type: 'oauth1', label: 'OAuth 1.0a' },
  { type: 'awsv4', label: 'AWS Signature v4' },
];

export function authLabel(type: string): string {
  return AUTH_TYPES.find((a) => a.type === type)?.label ?? type;
}

export function bodyLabel(mode: string): string {
  return BODY_MODES.find((b) => b.mode === mode)?.label ?? mode;
}

export const COMMON_HEADERS = [
  'Accept', 'Accept-Charset', 'Accept-Encoding', 'Accept-Language', 'Authorization', 'Cache-Control', 'Connection', 'Content-Disposition',
  'Content-Encoding', 'Content-Language', 'Content-Length', 'Content-Type', 'Cookie', 'DNT', 'Expect', 'Forwarded', 'From', 'Host',
  'If-Match', 'If-Modified-Since', 'If-None-Match', 'If-Range', 'If-Unmodified-Since', 'Idempotency-Key', 'Max-Forwards', 'Origin',
  'Pragma', 'Prefer', 'Proxy-Authorization', 'Range', 'Referer', 'SOAPAction', 'TE', 'Transfer-Encoding', 'Upgrade', 'User-Agent', 'Via',
  'X-Api-Key', 'X-Correlation-Id', 'X-Forwarded-For', 'X-Forwarded-Host', 'X-Forwarded-Proto', 'X-HTTP-Method-Override', 'X-Request-Id',
  'X-Requested-With',
];
