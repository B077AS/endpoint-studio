<h1 align="center">
  <img src=".github/assets/icon.png" alt="Endpoint Studio icon" width="96" height="96"><br>
  Endpoint Studio
</h1>

<p align="center">
  <b>A free, local-first desktop client for REST and SOAP APIs.</b><br>
  REST | SOAP | WSDL | OpenAPI | HTTP/1.1 | HTTP/2
</p>

<p align="center">
  <img alt="Java 25" src="https://img.shields.io/badge/Java-25-orange?logo=openjdk&logoColor=white">
  <a href="https://github.com/B077AS/jolt"><img alt="Built on Jolt" src="https://img.shields.io/badge/built%20on-Jolt-C71A36"></a>
  <img alt="Windows | Linux" src="https://img.shields.io/badge/Windows%20%7C%20Linux-4CAF50">
  <img alt="License: MIT" src="https://img.shields.io/badge/License-MIT-blue">
</p>

<p align="center">
  <img src=".github/assets/editor.png" alt="Endpoint Studio: a request with its checks, and the response" width="900">
</p>

---

<p align="center">
  <a href="https://github.com/B077AS/endpoint-studio/releases/latest"><b>Download for Windows or Linux</b></a>
</p>

**Send a request, see exactly what happened.** Endpoint Studio puts REST and SOAP in one calm window: build requests with forms
instead of code, keep them in collections, check the answers without writing scripts. No account, no subscription, no cloud sync:
everything stays on your computer.

## What you can do

### Build requests without fuss

- One page per request: query, path variables, headers, authorization, body and checks are sections you open when you need them
- Tables with **Bulk edit** for parameters and headers, with header names suggested as you type
- Bodies as JSON, XML, text, HTML, URL-encoded or multipart forms (with files), a single file, or GraphQL
- Paste a **cURL command** into the URL bar and it becomes a request
- `{{variables}}` everywhere, from environments, collections and globals, plus built-ins like `{{$guid}}` and `{{$timestamp}}`
- Authorization handled for you: Basic, Bearer, API key, Digest, OAuth 1.0a, **OAuth 2.0** (client credentials, password,
  authorization code with PKCE, refresh) and **AWS Signature v4**, set once on a collection or folder and inherited

<p align="center">
  <img src=".github/assets/editor-post.png" alt="A POST request with a JSON body and its passing checks" width="900">
</p>

### Check the answer, no code needed

- **Checks**: status, headers, cookies, response time, size, JSONPath, XPath and JSON Schema, with plain conditions such as
  *equals*, *contains* or *is less than*
- **Save values** from a response into a variable (a token, a new id) for the next request
- The response as formatted text, raw, hex, a table or a preview, with a filter that takes JSONPath or XPath
- See the **exact bytes that were sent**, the timing of each phase (DNS, connect, TLS, waiting, download), redirects and cookies
- Compare a response with the previous one

### SOAP that starts from the WSDL

- Import a WSDL from a file or a URL, schemas it imports included: every operation becomes a request with a ready envelope
- SOAP 1.1 and 1.2, the SOAPAction set for you, WS-Security UsernameToken (text or digest)
- SOAP faults shown in plain words above the response

<p align="center">
  <img src=".github/assets/soap.png" alt="A SOAP request generated from a WSDL, and its response" width="900">
</p>

### Keep your work organised

- Workspaces, collections and folders, with drag and drop; open requests stay in the sidebar, not in tabs
- Environments with their own colour, and **protected environments** that ask before anything is sent to them
- Secret values are kept in your system's credential store, never in the database or in exports
- History of everything you sent, and a command palette on `Ctrl K`
- **Import** Postman (v2.0, v2.1 and environments), Insomnia, OpenAPI 3 and Swagger 2 (JSON or YAML), HAR, cURL and WSDL;
  **export** to Endpoint Studio's own format or Postman v2.1
- Turn any request into code: cURL, PowerShell, wget, HTTPie, JavaScript, Python, Java, C#, Go, PHP, Ruby, Rust and more

### Talk to real-world servers

- Endpoint Studio's own HTTP/1.1 client sends exactly what you wrote: header case and order, a body on GET, any method
- HTTP/2 when you want it
- Proxies (HTTP, SOCKS4, SOCKS5, or the system's), host overrides like `curl --resolve`
- Your own certificate authorities, client certificates (PKCS#12 or PEM) for mutual TLS, and TLS versions to choose from
- A cookie jar, redirect rules and timeouts, as defaults or per request

### Make it yours

Graphite (dark), Paper (light) or follow the system, black and white or one of eight accent colours, two densities and the text
size you like.

<table>
  <tr>
    <td width="50%"><img src=".github/assets/editor-light.png" alt="The Paper theme" width="100%"></td>
    <td width="50%"><img src=".github/assets/settings.png" alt="Appearance settings with the accent colours" width="100%"></td>
  </tr>
</table>

## Get started

Grab the latest build from the [Releases page](https://github.com/B077AS/endpoint-studio/releases/latest):

| Download | How to run it |
|---|---|
| **Windows:** `EndpointStudio-Setup.exe` | Run the installer (per user, no admin rights needed) |
| **Linux:** `EndpointStudio.AppImage` | `chmod +x EndpointStudio.AppImage`, then run it |

Java is included and the app **updates itself**. You can ignore the other files on the release page.

- The Windows installer is not code-signed, so SmartScreen may warn you on first run.
- Linux needs WebKitGTK and libsecret from your system, and has had less testing than Windows.

## Where your data lives

On your computer, in `%LOCALAPPDATA%\io.github.b077as.endpointstudio` (Windows) or `~/.local/share/io.github.b077as.endpointstudio` (Linux): one
SQLite database with your workspaces, collections, environments and history, and your settings. Secret values (tokens, passwords,
client certificate passphrases) are in the system's credential store instead.

## FAQ

**Is it really free?** Yes. MIT-licensed, with no ads, no paid tiers and no telemetry.

**Do I need an account?** No. There is nothing to sign in to and nothing is synced. Share collections by exporting them.

**Why not Electron?** Endpoint Studio uses the system's own web view, so there is no bundled browser: a smaller download and less
memory.

## For developers

Java 25 handles networking, storage and the logic (requests, auth, checks, imports). The interface is Vue 3 and TypeScript
(CodeMirror 6, Reka UI), shown in a native window by [Jolt](https://github.com/B077AS/jolt), all in a single process with no
local HTTP server. Installs and updates are built with [jpack](https://github.com/B077AS/jpack).

<details>
<summary><b>Build, run and test</b></summary>

<br>

You need **JDK 25** (with `JAVA_HOME` pointing to it), Maven and Node.js.

```bash
git clone https://github.com/B077AS/endpoint-studio
cd endpoint-studio

# build the interface (type-checks, then writes it to src/main/resources/ui)
cd frontend
npm install
npm run build
cd ..

mvn compile exec:exec   # run the app
mvn test                # run the tests
mvn clean package       # build target/endpoint-studio-<version>.jar
```

- **UI hot reload:** run `npm run dev` in `frontend/`, then `mvn compile exec:exec -Dstudio.dev=true` in another terminal.
- **Keep your real data safe:** add `-Dstudio.data=<folder>` to use a separate data folder.
- **The installer:** `mvn -f launcher/pom.xml clean package`, then `mvn clean package -Pjpack -DskipTests`.

</details>

<details>
<summary><b>Project layout</b></summary>

<br>

| Part | Responsibility |
|---|---|
| `frontend/` | The page: sidebar, request page, response, dialogs |
| `http/` | The HTTP/1.1 client, HTTP/2, URLs, bodies, TLS |
| `auth/` | Basic, Digest, OAuth 1.0a and 2.0, AWS Signature v4 |
| `checks/` | JSONPath, XPath, JSON Schema, checks and saved values |
| `soap/` | WSDL reading, sample envelopes, WS-Security |
| `transfer/` | Import, export and code generation |
| `exec/` | The send pipeline, from request to result |
| `store/`, `settings/`, `secrets/` | The database, settings and the credential store |
| `launcher/` | The update window that runs before the app |

</details>

## Contributing

Bug reports and pull requests are welcome. Fork the repository, create a branch and open a pull request.

## Acknowledgments

[Jolt](https://github.com/B077AS/jolt) | [jpack](https://github.com/B077AS/jpack) | [Vue](https://vuejs.org/) |
[CodeMirror](https://codemirror.net/) | [Reka UI](https://reka-ui.com/) | [Material Design Icons](https://pictogrammers.com/library/mdi/) |
[Public Suffix List](https://publicsuffix.org/)

## License

[MIT](LICENSE)
