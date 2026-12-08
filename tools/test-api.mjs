// A local API to try Endpoint Studio against (and to drive UI checks): JSON, XML, SOAP, images, redirects, cookies, auth, slow and
// broken responses. Run: node tools/test-api.mjs   → http://127.0.0.1:8787
import { createServer } from 'node:http';
import { gzipSync } from 'node:zlib';

const PORT = Number(process.env.PORT ?? 8787);
const users = [
  { id: 1, name: 'Ana Ferreira', email: 'ana@example.com', tier: 'gold', seats: 12 },
  { id: 2, name: 'Kofi Mensah', email: 'kofi@example.com', tier: 'silver', seats: 3 },
  { id: 3, name: 'Lena Novak', email: 'lena@example.com', tier: 'free', seats: 1 },
];
// a 2x2 PNG (red, green, blue, white)
const PNG = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAIAAAACCAIAAAD91JpzAAAAFklEQVR4nGP4z8DwHwmgAhgiQgEAKtcP8YeaRlkAAAAASUVORK5CYII=', 'base64');

function json(res, status, body, extra = {}) {
  const text = JSON.stringify(body, null, 2);
  res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8', ...extra });
  res.end(text);
}

const server = createServer((req, res) => {
  const url = new URL(req.url, `http://${req.headers.host}`);
  let raw = '';
  req.on('data', (c) => (raw += c));
  req.on('end', () => {
    const p = url.pathname;
    if (p === '/' || p === '/v1') return json(res, 200, { service: 'test-api', endpoints: ['/v1/users', '/v1/users/:id', '/echo', '/xml', '/soap', '/image.png', '/redirect/:n', '/cookies/set', '/basic', '/slow?ms=', '/gzip', '/status/:code', '/html'] });
    if (p === '/v1/users' && req.method === 'GET') {
      const limit = Number(url.searchParams.get('limit') ?? 10);
      return json(res, 200, { data: users.slice(0, limit), total: users.length }, { 'X-Request-Id': 'r-' + Date.now() });
    }
    if (p === '/v1/users' && req.method === 'POST') {
      let body = {};
      try { body = JSON.parse(raw || '{}'); } catch { return json(res, 400, { error: 'invalid JSON' }); }
      return json(res, 201, { id: 4, ...body, created: Math.floor(Date.now() / 1000) }, { Location: '/v1/users/4' });
    }
    const m = /^\/v1\/users\/(\d+)$/.exec(p);
    if (m) {
      const u = users.find((x) => x.id === Number(m[1]));
      if (!u) return json(res, 404, { error: 'not_found', message: `No user ${m[1]}` });
      if (req.method === 'PATCH' || req.method === 'PUT') {
        try { Object.assign(u, JSON.parse(raw || '{}')); } catch { return json(res, 400, { error: 'invalid JSON' }); }
      }
      if (req.method === 'DELETE') return res.writeHead(204).end();
      return json(res, 200, u);
    }
    if (p === '/echo') return json(res, 200, { method: req.method, path: p, query: Object.fromEntries(url.searchParams), headers: req.headers, body: raw });
    if (p === '/xml') {
      res.writeHead(200, { 'Content-Type': 'application/xml' });
      return res.end('<?xml version="1.0" encoding="UTF-8"?><catalog xmlns="urn:books"><book id="1"><title>Sayings of the Century</title><price>8.95</price></book><book id="2"><title>Moby Dick</title><price>8.99</price></book></catalog>');
    }
    if (p === '/ledger' && url.search.toLowerCase() === '?wsdl') {
      res.writeHead(200, { 'Content-Type': 'text/xml' });
      return res.end(`<wsdl:definitions name="LedgerService" targetNamespace="urn:ledger" xmlns:tns="urn:ledger"
  xmlns:wsdl="http://schemas.xmlsoap.org/wsdl/" xmlns:soap="http://schemas.xmlsoap.org/wsdl/soap/" xmlns:xs="http://www.w3.org/2001/XMLSchema">
  <wsdl:types><xs:schema targetNamespace="urn:ledger" elementFormDefault="qualified">
    <xs:element name="PostJournalEntry"><xs:complexType><xs:sequence>
      <xs:element name="entryDate" type="xs:date"/><xs:element name="reference" type="xs:string"/>
      <xs:element name="line" maxOccurs="unbounded"><xs:complexType><xs:sequence>
        <xs:element name="account" type="xs:string"/><xs:element name="amount" type="xs:decimal"/></xs:sequence></xs:complexType></xs:element>
    </xs:sequence></xs:complexType></xs:element>
    <xs:element name="GetBalance"><xs:complexType><xs:sequence><xs:element name="account" type="xs:string"/></xs:sequence></xs:complexType></xs:element>
  </xs:schema></wsdl:types>
  <wsdl:message name="PostIn"><wsdl:part name="parameters" element="tns:PostJournalEntry"/></wsdl:message>
  <wsdl:message name="BalanceIn"><wsdl:part name="parameters" element="tns:GetBalance"/></wsdl:message>
  <wsdl:portType name="LedgerPort">
    <wsdl:operation name="PostJournalEntry"><wsdl:input message="tns:PostIn"/></wsdl:operation>
    <wsdl:operation name="GetBalance"><wsdl:input message="tns:BalanceIn"/></wsdl:operation>
  </wsdl:portType>
  <wsdl:binding name="LedgerSoap" type="tns:LedgerPort"><soap:binding transport="http://schemas.xmlsoap.org/soap/http" style="document"/>
    <wsdl:operation name="PostJournalEntry"><soap:operation soapAction="urn:ledger/PostJournalEntry"/><wsdl:input><soap:body use="literal"/></wsdl:input></wsdl:operation>
    <wsdl:operation name="GetBalance"><soap:operation soapAction="urn:ledger/GetBalance"/><wsdl:input><soap:body use="literal"/></wsdl:input></wsdl:operation>
  </wsdl:binding>
  <wsdl:service name="LedgerService"><wsdl:port name="LedgerSoap" binding="tns:LedgerSoap"><soap:address location="http://127.0.0.1:${PORT}/soap"/></wsdl:port></wsdl:service>
</wsdl:definitions>`);
    }
    if (p === '/soap') {
      const fault = raw.includes('<fail') || raw.includes('Unbalanced');
      res.writeHead(fault ? 500 : 200, { 'Content-Type': 'text/xml; charset=utf-8' });
      return res.end(fault
        ? '<soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/"><soap:Body><soap:Fault><faultcode>soap:Client</faultcode><faultstring>Journal entry is not balanced</faultstring><detail><Imbalance debit="500.00" credit="499.00"/></detail></soap:Fault></soap:Body></soap:Envelope>'
        : '<soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/"><soap:Body><PostJournalEntryResponse xmlns="urn:ledger"><EntryId>JE-20431</EntryId><Status>posted</Status></PostJournalEntryResponse></soap:Body></soap:Envelope>');
    }
    if (p === '/image.png') {
      res.writeHead(200, { 'Content-Type': 'image/png', 'Content-Length': PNG.length });
      return res.end(PNG);
    }
    const r = /^\/redirect\/(\d+)$/.exec(p);
    if (r) {
      const n = Number(r[1]);
      res.writeHead(302, { Location: n > 1 ? `/redirect/${n - 1}` : '/echo' });
      return res.end();
    }
    if (p === '/cookies/set') {
      res.writeHead(200, { 'Set-Cookie': ['session=abc123; Path=/; HttpOnly', 'theme=dark; Max-Age=3600'], 'Content-Type': 'text/plain' });
      return res.end('cookies set');
    }
    if (p === '/basic') {
      const auth = req.headers.authorization ?? '';
      if (auth !== 'Basic ' + Buffer.from('demo:secret').toString('base64')) {
        res.writeHead(401, { 'WWW-Authenticate': 'Basic realm="test"' });
        return res.end('unauthorized');
      }
      return json(res, 200, { authenticated: true });
    }
    if (p === '/slow') return setTimeout(() => json(res, 200, { waited: Number(url.searchParams.get('ms') ?? 2000) }), Number(url.searchParams.get('ms') ?? 2000));
    if (p === '/gzip') {
      const body = gzipSync(JSON.stringify({ compressed: true, items: users }));
      res.writeHead(200, { 'Content-Type': 'application/json', 'Content-Encoding': 'gzip', 'Content-Length': body.length });
      return res.end(body);
    }
    const s = /^\/status\/(\d{3})$/.exec(p);
    if (s) return json(res, Number(s[1]), { status: Number(s[1]) });
    if (p === '/html') {
      res.writeHead(200, { 'Content-Type': 'text/html' });
      return res.end('<!doctype html><html><body style="font-family:sans-serif"><h1>Hello</h1><p>An HTML response.</p><script>document.body.append("script ran")</script></body></html>');
    }
    json(res, 404, { error: 'not_found', path: p });
  });
});
server.listen(PORT, '127.0.0.1', () => console.log(`test API on http://127.0.0.1:${PORT}`));
