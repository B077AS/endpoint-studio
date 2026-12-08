// Drives the real Endpoint Studio window over the Chrome DevTools Protocol (WebView2 is Chromium).
// Start the app with:  WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS=--remote-debugging-port=9333
// Then:
//   node tools/cdp.mjs eval "document.title"
//   node tools/cdp.mjs evalfile script.js          (the same, with the expression read from a file)
//   node tools/cdp.mjs shot out.png [width height]
//   node tools/cdp.mjs click "<css selector>"
//   node tools/cdp.mjs type "<css selector>" "text"
//   node tools/cdp.mjs key "Enter" [ctrl]
//   node tools/cdp.mjs drag x1 y1 x2 y2          (a real mouse drag, in CSS pixels)
//   node tools/cdp.mjs hover x y                 (moves the real mouse pointer there, in CSS pixels)
//   node tools/cdp.mjs rclick "<css selector>"   (a real right click on the element's centre)
import { readFileSync, writeFileSync } from 'node:fs';

const port = process.env.CDP_PORT ?? '9333';
const targets = await (await fetch(`http://127.0.0.1:${port}/json`)).json();
const page = targets.find((t) => t.type === 'page' && !t.url.startsWith('devtools://'));
if (!page) throw new Error('No page target on port ' + port);
const ws = new WebSocket(page.webSocketDebuggerUrl);
await new Promise((resolve, reject) => {
  ws.onopen = resolve;
  ws.onerror = reject;
});
let id = 0;
const pending = new Map();
ws.onmessage = (event) => {
  const msg = JSON.parse(event.data);
  if (msg.id && pending.has(msg.id)) {
    pending.get(msg.id)(msg);
    pending.delete(msg.id);
  }
};
function send(method, params = {}) {
  return new Promise((resolve, reject) => {
    const n = ++id;
    pending.set(n, (msg) => (msg.error ? reject(new Error(JSON.stringify(msg.error))) : resolve(msg.result)));
    ws.send(JSON.stringify({ id: n, method, params }));
  });
}
async function evaluate(expression) {
  const r = await send('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true });
  if (r.exceptionDetails) throw new Error(r.exceptionDetails.exception?.description ?? JSON.stringify(r.exceptionDetails));
  return r.result.value;
}

const [cmd, ...args] = process.argv.slice(2);
try {
  if (cmd === 'eval' || cmd === 'evalfile') {
    // evalfile reads the expression from a file: for scripts too long for a command line
    const v = await evaluate(cmd === 'evalfile' ? readFileSync(args[0], 'utf8') : args[0]);
    console.log(typeof v === 'string' ? v : JSON.stringify(v, null, 2));
  } else if (cmd === 'shot') {
    if (args[1]) {
      await send('Emulation.setDeviceMetricsOverride', { width: Number(args[1]), height: Number(args[2]), deviceScaleFactor: 1, mobile: false });
    }
    await new Promise((r) => setTimeout(r, 300));
    const { data } = await send('Page.captureScreenshot', { format: 'png' });
    writeFileSync(args[0], Buffer.from(data, 'base64'));
    if (args[1]) await send('Emulation.clearDeviceMetricsOverride');
    console.log('saved ' + args[0]);
  } else if (cmd === 'click') {
    const ok = await evaluate(`(() => { const el = document.querySelector(${JSON.stringify(args[0])}); if (!el) return false; el.click(); return true; })()`);
    console.log(ok ? 'clicked' : 'not found: ' + args[0]);
  } else if (cmd === 'type') {
    await evaluate(`document.querySelector(${JSON.stringify(args[0])}).focus()`);
    await send('Input.insertText', { text: args[1] });
    console.log('typed');
  } else if (cmd === 'key') {
    const modifiers = args[1] === 'ctrl' ? 2 : args[1] === 'alt' ? 1 : 0;
    const key = args[0];
    const code = key.length === 1 ? 'Key' + key.toUpperCase() : key;
    // Enter carries its character, like a real keyboard: without it a form is never submitted by Enter
    const text = key === 'Enter' && !modifiers ? '\r' : undefined;
    const vk = { Enter: 13, Escape: 27, Tab: 9, ArrowDown: 40, ArrowUp: 38, ArrowLeft: 37, ArrowRight: 39, Backspace: 8, Delete: 46 }[key]
      ?? key.toUpperCase().charCodeAt(0);
    await send('Input.dispatchKeyEvent', { type: 'keyDown', key, code, modifiers, windowsVirtualKeyCode: vk, text });
    await send('Input.dispatchKeyEvent', { type: 'keyUp', key, code, modifiers });
    console.log('pressed ' + key);
  } else if (cmd === 'drag') {
    const [x1, y1, x2, y2] = args.map(Number);
    await send('Input.dispatchMouseEvent', { type: 'mouseMoved', x: x1, y: y1 });
    await send('Input.dispatchMouseEvent', { type: 'mousePressed', x: x1, y: y1, button: 'left', buttons: 1, clickCount: 1 });
    const steps = 12;
    for (let i = 1; i <= steps; i++) {
      const x = x1 + ((x2 - x1) * i) / steps;
      const y = y1 + ((y2 - y1) * i) / steps;
      await send('Input.dispatchMouseEvent', { type: 'mouseMoved', x, y, button: 'left', buttons: 1 });
    }
    await send('Input.dispatchMouseEvent', { type: 'mouseReleased', x: x2, y: y2, button: 'left', buttons: 0, clickCount: 1 });
    console.log(`dragged ${x1},${y1} -> ${x2},${y2}`);
  } else if (cmd === 'hover') {
    const [x, y] = args.map(Number);
    await send('Input.dispatchMouseEvent', { type: 'mouseMoved', x, y });
    console.log('moved to ' + x + ',' + y);
  } else if (cmd === 'rclick') {
    const r = await evaluate(`(() => {
      const e = document.querySelector(${JSON.stringify(args[0])});
      if (!e) return null;
      const b = e.getBoundingClientRect();
      return { x: b.left + b.width / 2, y: b.top + b.height / 2 };
    })()`);
    if (!r) {
      console.log('not found: ' + args[0]);
    } else {
      await send('Input.dispatchMouseEvent', { type: 'mouseMoved', x: r.x, y: r.y });
      await send('Input.dispatchMouseEvent', { type: 'mousePressed', x: r.x, y: r.y, button: 'right', buttons: 2, clickCount: 1 });
      await send('Input.dispatchMouseEvent', { type: 'mouseReleased', x: r.x, y: r.y, button: 'right', buttons: 0, clickCount: 1 });
      console.log('right-clicked');
    }
  } else {
    console.log('commands: eval, shot, click, type, key, drag, rclick');
  }
} finally {
  ws.close();
}
