package io.github.b077as.endpointstudio;

import io.github.b077as.endpointstudio.auth.LoopbackAuthorizationUi;
import io.github.b077as.endpointstudio.install.OnScreen;
import io.github.b077as.endpointstudio.install.ReleaseNotes;
import io.github.b077as.endpointstudio.install.Updates;
import io.github.b077as.endpointstudio.secrets.SecretStore;
import io.github.b077as.endpointstudio.settings.Settings;
import io.github.b077as.endpointstudio.settings.SettingsStore;
import io.github.b077as.endpointstudio.settings.ThemeRequest;
import io.github.b077as.endpointstudio.store.Json;
import io.github.b077as.jolt.AppOptions;
import io.github.b077as.jolt.AppResources;
import io.github.b077as.jolt.Application;
import io.github.b077as.jolt.ColorScheme;
import io.github.b077as.jolt.CrashEvent;
import io.github.b077as.jolt.FileDialogOptions;
import io.github.b077as.jolt.LoadFailure;
import io.github.b077as.jolt.Rpc;
import io.github.b077as.jolt.SecurityPolicy;
import io.github.b077as.jolt.WebWindow;
import io.github.b077as.jolt.WindowOptions;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Endpoint Studio: a REST and SOAP API client. Java owns networking, storage and logic; the Vue page in {@code frontend/} is the UI.
 *
 * <p>System properties: {@code -Dstudio.dev=true} loads the Vite dev server ({@code npm run dev} in {@code frontend/}) and turns on
 * DevTools; {@code -Dstudio.data=<folder>} keeps everything (database, settings, web view data) in that folder instead of the real
 * profile; {@code -Dstudio.smoke=true} opens the window, prints what rendered and exits.
 */
public final class App {

    private static final System.Logger LOG = System.getLogger(App.class.getName());
    static final String APP_ID = "io.github.b077as.endpointstudio";
    private static final String BOOT_SCRIPT = "studio.boot";
    private static final String DEV_SERVER = "http://127.0.0.1:5174";
    private static final int WINDOW_WIDTH = 1280;
    private static final int WINDOW_HEIGHT = 760;
    private static final Duration SHOW_ANYWAY_AFTER = Duration.ofSeconds(10);
    private static final Duration SMOKE_WAIT = Duration.ofSeconds(25);

    private final Application app;
    private final SettingsStore settings;
    private final Studio studio;
    private final Path dataDir;
    private final boolean dev;
    private final boolean smoke;
    private volatile WebWindow main;
    private volatile Rpc mainRpc;
    private final Updates updates;
    private final ReleaseNotes releaseNotes = new ReleaseNotes();

    private App(Application app, SettingsStore settings, Studio studio, Path dataDir, boolean dev, boolean smoke) {
        this.app = app;
        this.settings = settings;
        this.studio = studio;
        this.dataDir = dataDir;
        this.updates = new Updates(dataDir);
        this.dev = dev;
        this.smoke = smoke;
    }

    public static void main(String[] args) {
        // Before anything loads java.net.http: lets HTTP/2 requests set Host, Content-Length, Expect and the other restricted headers.
        if (System.getProperty("jdk.httpclient.allowRestrictedHeaders") == null) {
            System.setProperty("jdk.httpclient.allowRestrictedHeaders", "host,connection,content-length,expect,upgrade");
        }
        boolean dev = Boolean.getBoolean("studio.dev");
        boolean smoke = Boolean.getBoolean("studio.smoke");
        WindowsTaskbar.setAppId(APP_ID);

        // Keeps DLLs other programs inject (audio effects, overlays) out of the process (Windows; no-op elsewhere).
        // Every process sharing the web view data folder must use the same setting: only this one does.
        AppOptions options = AppOptions.of(APP_ID).withQuietNativeLogs(true).withRefuseInjectedCode(true);
        String dataOverride = System.getProperty("studio.data", "");
        if (!dataOverride.isBlank()) {
            options = options.withDataDirectory(Path.of(dataOverride));
        }
        Path dataDir = options.dataDirectory();
        SettingsStore settings = new SettingsStore(dataDir.resolve("settings.json"));
        SecretStore secrets = smoke ? SecretStore.inMemory() : SecretStore.open(SecretStore.SERVICE);
        Studio studio = new Studio(dataDir, settings, secrets);

        Application app = Application.create(options);
        App instance = new App(app, settings, studio, dataDir, dev, smoke);
        studio.setAuthorizationUi(new LoopbackAuthorizationUi(instance::openInBrowser, Duration.ofMinutes(5)));
        try {
            app.run(instance::start);
        } finally {
            studio.close();
            app.close();
        }
    }

    /** UI thread. */
    private void start() {
        settings.onChange(s -> {
            studio.executor.resetConnections();
            WebWindow w = main;
            if (w != null) {
                w.setInitScript(BOOT_SCRIPT, bootScript(s));
            }
        });
        openMainWindow();
    }

    private void openMainWindow() {
        Settings saved = settings.get();
        WindowOptions options = WindowOptions.defaults()
                .withTitle("Endpoint Studio")
                .withSize(WINDOW_WIDTH, WINDOW_HEIGHT)
                .withMinSize(900, 560)
                .withMaximized(true)
                .withDevTools(dev)
                .withSecurity(security(dev))
                .withVisible(false);
        byte[] icon = readIcon();
        if (icon != null) {
            options = options.withIcon(icon);
        }
        if (saved.scheme() != null) {
            options = options.withTitleBarScheme("dark".equals(saved.scheme()) ? ColorScheme.DARK : ColorScheme.LIGHT)
                    .withBackgroundColor(saved.backgroundRgb());
        }
        // The window appears at once with the shell's outline drawn by the OS; window.ready (show()) puts the page in its place.
        options = options.withPlaceholder(Skeleton.of(saved, SHOW_ANYWAY_AFTER));
        WebWindow window = app.createWindow(options);
        main = window;
        if (window.isShowingPlaceholder()) {
            OnScreen.announce(app);
        }
        Thread.ofVirtual().start(io.github.b077as.endpointstudio.install.AppsFeatures::syncVersion);
        AtomicBoolean shown = new AtomicBoolean();
        showAnywayLater(window, shown);
        window.setInitScript(BOOT_SCRIPT, bootScript(saved));

        Rpc rpc = StudioRpc.create(dev).attach(window);
        mainRpc = rpc;
        CompletableFuture<Void> ready = new CompletableFuture<>();
        registerWindow(rpc, window, shown, ready);
        Handlers.register(rpc, studio, files(window));
        window.onFileDrop(drop -> rpc.emit("files.dropped", Map.of("files", drop.files().stream().map(Path::toString).toList(),
                "zone", drop.zone() == null ? "" : drop.zone())));

        window.setReloadOnCrash(true);
        window.onCrash(event -> onCrash(window, event));
        window.onLoadFailed(failure -> {
            onLoadFailed(window, failure);
            ready.completeExceptionally(new IllegalStateException("The page failed to load: " + failure));
        });
        window.onBlocked(event -> LOG.log(System.Logger.Level.WARNING, "Blocked " + event.kind() + ": " + event.url()));
        if (smoke) {
            window.addInitScript("window.__cspViolations = []; document.addEventListener('securitypolicyviolation',"
                    + " (e) => window.__cspViolations.push(e.violatedDirective + ' ' + e.blockedURI));");
        }
        if (dev) {
            window.loadUrl(DEV_SERVER);
        } else {
            window.loadResources(AppResources.classpath("ui"));
        }
        if (smoke) {
            startSmokeCheck(window, ready);
        }
    }

    /**
     * Jolt's secure defaults. The default CSP already allows {@code blob:} and {@code data:} images, media and frames (response previews)
     * and blob workers (scripts); the dev server is another origin, so it must be trusted in dev mode.
     */
    static SecurityPolicy security(boolean dev) {
        SecurityPolicy policy = SecurityPolicy.standard();
        return dev ? policy.withTrustedOrigins(DEV_SERVER) : policy;
    }

    private void registerWindow(Rpc rpc, WebWindow window, AtomicBoolean shown, CompletableFuture<Void> ready) {
        rpc.on("app.info", call -> Map.of("os", System.getProperty("os.name") + " " + System.getProperty("os.version"),
                "java", System.getProperty("java.version") + " (" + System.getProperty("java.vendor", "") + ")",
                "version", appVersion(), "jolt", joltVersion(), "dataDir", dataDir.toAbsolutePath().toString()));
        rpc.on("window.ready", call -> {
            if (shown.compareAndSet(false, true)) {
                OnScreen.show(app, window);
            }
            ready.complete(null);
            return Handlers.OK;
        });
        // Updating through the jpack stub: the page checks (after start-up, or on request), the user downloads, and restarting closes this
        // window so that the stub can swap the new release in. The page asks about unsaved work before it calls update.restart.
        updates.sendEventsTo(rpc::emit);
        rpc.on("update.status", call -> updates.status());
        rpc.on("update.check", call -> updates.check());
        rpc.on("update.download", call -> updates.download());
        rpc.on("update.notes", Refresh.class, p -> Map.of("releases", releaseNotes.releases(p.refresh())));
        rpc.on("update.restart", call -> {
            updates.restartAfterExit();
            app.dispatch(window::close);
            return Handlers.OK;
        });
        rpc.on("window.setTheme", ThemeRequest.Wire.class, wire -> {
            ThemeRequest theme = ThemeRequest.parse(wire);
            window.setTitleBarScheme(theme.scheme());
            window.setTitleBarColors(theme.background(), theme.text());
            window.setBackgroundColor(theme.background());
            settings.save(settings.get().withTheme(theme.preference(), theme.accent(),
                    theme.scheme() == ColorScheme.DARK ? "dark" : "light", theme.background(), theme.text()));
            return Handlers.OK;
        });
        rpc.on("window.setLayout", Layout.class, p -> {
            settings.save(settings.get().withLayout(p.sidebarWidth(), p.splitPercent()));
            return Handlers.OK;
        });
        rpc.on("app.openExternal", Link.class, p -> {
            try {
                URI uri = new URI(p.url());
                if (!app.openExternal(uri).get()) {
                    throw new UserFacingException("The system could not open this link.");
                }
            } catch (java.net.URISyntaxException e) {
                throw new UserFacingException("This is not a link that can be opened.", e);
            } catch (IllegalArgumentException e) {
                throw new UserFacingException("Only web links can be opened.", e);
            } catch (InterruptedException | ExecutionException e) {
                throw new UserFacingException("The system could not open this link.", e);
            }
            return Handlers.OK;
        });
        rpc.on("clipboard.readText", call -> {
            try {
                return Map.of("text", app.clipboard().readText().get().orElse(""));
            } catch (ExecutionException e) {
                throw new UserFacingException("The clipboard could not be read. Use Ctrl+V to paste.", e.getCause());
            }
        });
        rpc.on("clipboard.writeText", Text.class, p -> {
            try {
                app.clipboard().writeText(p.text()).get();
            } catch (ExecutionException e) {
                throw new UserFacingException("Could not copy to the clipboard.", e.getCause());
            }
            return Handlers.OK;
        });
    }

    record Refresh(boolean refresh) {}

    record Layout(int sidebarWidth, int splitPercent) {}

    record Link(String url) {
        Link { Handlers.required(url, "url"); }
    }

    record Text(String text) {
        Text { Handlers.required(text, "text"); }
    }

    private void openInBrowser(URI uri) {
        try {
            app.openExternal(uri).get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new UserFacingException("The browser could not be opened for signing in: " + e.getMessage(), e);
        }
    }

    private Handlers.Files2 files(WebWindow window) {
        return new Handlers.Files2() {
            @Override
            public Optional<Path> saveFile(String title, String suggestedName) {
                return await(window.dialogs().saveFile(FileDialogOptions.defaults().withTitle(title).withFileName(suggestedName)));
            }

            @Override
            public List<Path> openFiles(String title, boolean multiple) {
                if (multiple) {
                    return await(window.dialogs().openFiles(FileDialogOptions.defaults().withTitle(title)));
                }
                return await(window.dialogs().openFile(FileDialogOptions.defaults().withTitle(title))).map(List::of).orElse(List.of());
            }
        };
    }

    private static <T> T await(CompletableFuture<T> future) {
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UserFacingException("Interrupted while waiting for the file dialog", e);
        } catch (ExecutionException e) {
            throw new UserFacingException("The file dialog failed: " + e.getCause().getMessage(), e.getCause());
        }
    }

    /** What the page reads before its first paint ({@code window.__STUDIO__}). Every value was validated when it was saved. */
    private String bootScript(Settings s) {
        return "window.__STUDIO__ = " + Json.GSON.toJson(Map.of("settings", s, "dev", dev, "smoke", smoke,
                "platform", System.getProperty("os.name").toLowerCase().contains("win") ? "windows" : "linux")) + ";";
    }

    private void showAnywayLater(WebWindow window, AtomicBoolean shown) {
        Thread.ofVirtual().start(() -> {
            try {
                Thread.sleep(SHOW_ANYWAY_AFTER);
            } catch (InterruptedException e) {
                return;
            }
            if (shown.compareAndSet(false, true)) {
                OnScreen.show(app, window);
            }
        });
    }

    private void onCrash(WebWindow window, CrashEvent event) {
        if (event.reason() == CrashEvent.Reason.UNRESPONSIVE) {
            return;
        }
        LOG.log(System.Logger.Level.ERROR, "The page crashed: " + event.reason() + " (reloading: " + event.reloading() + ")");
        if (!event.reloading()) {
            showError(window, "The interface keeps crashing", "Close the window and start Endpoint Studio again.", null);
        }
    }

    private void onLoadFailed(WebWindow window, LoadFailure failure) {
        LOG.log(System.Logger.Level.ERROR, "Could not load the page " + failure.url() + ": " + failure.reason() + " (" + failure.detail() + ")");
        String text = dev ? "Nothing usable answers at " + DEV_SERVER + ". Run \"npm run dev\" in frontend/."
                : "The page could not be loaded (" + failure.detail() + "). Reinstall Endpoint Studio.";
        showError(window, "Endpoint Studio could not open its interface", text, dev ? failure.url() : null);
    }

    private void showError(WebWindow window, String title, String text, String retryUrl) {
        boolean dark = !"light".equals(settings.get().scheme());
        window.loadHtml(ErrorPage.html(dark, title, text, retryUrl));
        OnScreen.show(app, window);
    }

    /** The window icon: icon.ico holds the logo drawn at 16 to 256 px (tools/AppIcon.java), so Windows never scales it. */
    private static byte[] readIcon() {
        try (InputStream in = App.class.getResourceAsStream("/icon.ico")) {
            return in == null ? null : in.readAllBytes();
        } catch (IOException e) {
            return null;
        }
    }

    /** Jolt's version, from the Maven metadata the jar carries (the shaded jar keeps it). */
    private static String joltVersion() {
        try (InputStream in = App.class.getResourceAsStream("/META-INF/maven/io.github.b077as/jolt-core/pom.properties")) {
            if (in == null) {
                return "unknown";
            }
            java.util.Properties p = new java.util.Properties();
            p.load(in);
            return p.getProperty("version", "unknown");
        } catch (IOException e) {
            return "unknown";
        }
    }

    private static String appVersion() {
        String installed = System.getenv("JPACK_VERSION"); // set by the jpack stub: the release that is really running
        if (installed != null && !installed.isBlank()) {
            return installed;
        }
        String v = App.class.getPackage().getImplementationVersion();
        return v == null ? "dev" : v;
    }

    /** Waits for the page, prints what it rendered and closes the window. */
    private void startSmokeCheck(WebWindow window, CompletableFuture<Void> ready) {
        Thread.ofVirtual().start(() -> {
            try {
                ready.get(SMOKE_WAIT.toMillis(), TimeUnit.MILLISECONDS);
                Thread.sleep(1_000);
                String script = "JSON.stringify({title: document.title, theme: document.documentElement.dataset.theme,"
                        + " sidebar: !!document.querySelector('[data-sidebar]'), editor: !!document.querySelector('[data-request-page]'),"
                        + " csp: window.__cspViolations})";
                System.out.println("SMOKE " + window.eval(script).get());
            } catch (Exception e) {
                System.out.println("SMOKE failed: " + e);
            } finally {
                app.dispatch(window::close);
            }
        });
    }
}
