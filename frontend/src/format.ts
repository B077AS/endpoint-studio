// Pretty printing for bodies (request Beautify and the response's Pretty view). Never changes the data, only whitespace between nodes.

/** Indents JSON. {{variables}} outside strings are protected so templates can be formatted too. Throws on invalid JSON. */
export function prettyJson(text: string): string {
  const protectedText = text.replace(/\{\{([^{}]+)\}\}/g, (m) => `"__ES_VAR__${encodeURIComponent(m)}"`);
  return JSON.stringify(JSON.parse(protectedText), null, 2).replace(/"__ES_VAR__([^"]+)"/g, (_, v) => decodeURIComponent(v));
}

/** Indents XML through the browser's parser: elements, attributes, comments, CDATA and processing instructions are kept. */
export function prettyXml(text: string): string {
  const doc = new DOMParser().parseFromString(text.trim(), 'application/xml');
  const error = doc.querySelector('parsererror');
  if (error) throw new Error('The XML is not well-formed: ' + (error.textContent ?? '').split('\n')[0]);
  const decl = /^\s*<\?xml[^?]*\?>/.exec(text)?.[0].trim();
  const lines: string[] = [];
  if (decl) lines.push(decl);
  for (const node of Array.from(doc.childNodes)) write(node, 0, lines);
  return lines.join('\n');
}

function escapeText(s: string): string {
  return s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
}

function escapeAttr(s: string): string {
  return escapeText(s).replace(/"/g, '&quot;');
}

function write(node: Node, depth: number, lines: string[]): void {
  const pad = '  '.repeat(depth);
  switch (node.nodeType) {
    case Node.ELEMENT_NODE: {
      const el = node as Element;
      const attrs = Array.from(el.attributes).map((a) => ` ${a.name}="${escapeAttr(a.value)}"`).join('');
      const children = Array.from(el.childNodes).filter((c) => !(c.nodeType === Node.TEXT_NODE && !c.textContent?.trim()));
      if (!children.length) {
        lines.push(`${pad}<${el.tagName}${attrs}/>`);
      } else if (children.length === 1 && children[0].nodeType === Node.TEXT_NODE) {
        lines.push(`${pad}<${el.tagName}${attrs}>${escapeText(children[0].textContent ?? '')}</${el.tagName}>`);
      } else {
        lines.push(`${pad}<${el.tagName}${attrs}>`);
        for (const c of children) write(c, depth + 1, lines);
        lines.push(`${pad}</${el.tagName}>`);
      }
      break;
    }
    case Node.TEXT_NODE: {
      const t = node.textContent?.trim();
      if (t) lines.push(pad + escapeText(t));
      break;
    }
    case Node.CDATA_SECTION_NODE:
      lines.push(`${pad}<![CDATA[${node.textContent}]]>`);
      break;
    case Node.COMMENT_NODE:
      lines.push(`${pad}<!--${node.textContent}-->`);
      break;
    case Node.PROCESSING_INSTRUCTION_NODE: {
      const pi = node as ProcessingInstruction;
      lines.push(`${pad}<?${pi.target} ${pi.data}?>`);
      break;
    }
    default:
      break;
  }
}

/** Pretty text for a response body by format; the original when it cannot be parsed. */
export function pretty(text: string, format: string): { text: string; error?: string } {
  try {
    if (format === 'json') return { text: prettyJson(text) };
    if (format === 'xml') return { text: prettyXml(text) };
  } catch (e) {
    return { text, error: e instanceof Error ? e.message : String(e) };
  }
  return { text };
}

/** A classic hex dump: offset, 16 bytes, ASCII. */
export function hexDump(bytes: Uint8Array, offset = 0): string {
  const lines: string[] = [];
  for (let i = 0; i < bytes.length; i += 16) {
    const chunk = bytes.subarray(i, i + 16);
    const hex = Array.from(chunk).map((b) => b.toString(16).padStart(2, '0')).join(' ');
    const ascii = Array.from(chunk).map((b) => (b >= 32 && b < 127 ? String.fromCharCode(b) : '.')).join('');
    lines.push(`${(offset + i).toString(16).padStart(8, '0')}  ${hex.padEnd(47, ' ')}  ${ascii}`);
  }
  return lines.join('\n');
}

export function base64ToBytes(b64: string): Uint8Array {
  const bin = atob(b64);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}
