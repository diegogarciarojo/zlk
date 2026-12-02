package dev.zui.zlk.link;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.zui.zlk.BuildConstants;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.concurrent.*;

import static com.zenith.Globals.*;
import static dev.zui.zlk.ZLKPlugin.LOG;
import static dev.zui.zlk.ZLKPlugin.PLUGIN_CONFIG;

/**
 * Client side of the zenlace: enrollment with the single panel token, then a persistent,
 * authenticated WebSocket to the panel that reconnects forever until the panel unlinks us.
 */
public final class ZenlaceClient {
    public static final String WS_PATH = "zenlace/ws";
    public static final String ENROLL_PATH = "zenlace/enroll";
    private static final long STATE_INTERVAL_SECONDS = 10;

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        var t = new Thread(r, "Z-LK zenlace");
        t.setDaemon(true);
        return t;
    });
    private final ExecutorService inbound = Executors.newSingleThreadExecutor(r -> {
        var t = new Thread(r, "Z-LK inbound");
        t.setDaemon(true);
        return t;
    });
    private final Object sendLock = new Object();
    private volatile WebSocket socket;
    private volatile boolean connecting;
    private volatile String lastError = "";
    private volatile Instant connectedSince;
    private volatile String publicIp = "";
    private volatile String lastAvatarHash = "";
    private volatile ScheduledFuture<?> reconnectFuture;
    private int failures;
    private HttpClient http;
    private DirectiveExecutor directives;

    public void start(DirectiveExecutor directives) {
        this.directives = directives;
        scheduler.scheduleWithFixedDelay(this::safeTick, 5, STATE_INTERVAL_SECONDS, TimeUnit.SECONDS);
        scheduler.scheduleWithFixedDelay(this::refreshPublicIp, 0, 30, TimeUnit.MINUTES);
        if (isLinked()) scheduleReconnect(2);
    }

    public boolean isLinked() {
        var z = PLUGIN_CONFIG.zenlace;
        return !z.panelUrl.isEmpty() && z.proxyId > 0 && !z.credential.isEmpty();
    }

    public boolean isConnected() {
        return socket != null && !socket.isOutputClosed();
    }

    public String lastError() { return lastError; }
    public Instant connectedSince() { return connectedSince; }
    public String publicIp() { return publicIp; }

    /** Runs `.zLK zenlace <token>`: exchanges the shared token for this proxy's own credential. */
    public String enroll(final ZenlaceToken token) throws Exception {
        var body = new JsonObject();
        body.addProperty("tokenId", token.tokenId());
        body.addProperty("tokenSecret", token.secret());
        body.addProperty("instanceId", PLUGIN_CONFIG.instanceId);
        body.addProperty("username", CONFIG.authentication.username);
        var profile = CACHE.getProfileCache().getProfile();
        body.addProperty("uuid", profile != null && profile.getId() != null ? profile.getId().toString() : "");
        body.addProperty("pluginVersion", BuildConstants.VERSION);
        body.addProperty("zenithVersion", LAUNCH_CONFIG.version);
        body.addProperty("mcVersion", MC_VERSION);
        var client = PanelHttp.client(token.certPin());
        var request = HttpRequest.newBuilder(URI.create(token.panelUrl() + ENROLL_PATH))
            .timeout(Duration.ofSeconds(20))
            .header("Content-Type", "application/json")
            .header("User-Agent", "Z-LK/" + BuildConstants.VERSION)
            .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
            .build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
        JsonObject json;
        try {
            json = JsonParser.parseString(response.body()).getAsJsonObject();
        } catch (Exception e) {
            throw new IllegalStateException("Unexpected answer from the panel (HTTP " + response.statusCode() + ")");
        }
        if (response.statusCode() != 200 || !json.has("credential")) {
            var msg = json.has("msg") ? json.get("msg").getAsString() : "HTTP " + response.statusCode();
            throw new IllegalStateException(msg);
        }
        closeSocket("re-zenlace");
        var z = PLUGIN_CONFIG.zenlace;
        z.panelUrl = token.panelUrl();
        z.certPin = token.certPin();
        z.proxyId = json.get("proxyId").getAsLong();
        z.credential = json.get("credential").getAsString();
        z.panelName = json.has("panelName") ? json.get("panelName").getAsString() : "Z-UI";
        z.linkedAt = Instant.now().getEpochSecond();
        http = null;
        failures = 0;
        saveConfigAsync();
        reconnectNow();
        return z.panelName;
    }

    private synchronized void scheduleReconnect(long delaySeconds) {
        if (reconnectFuture != null && !reconnectFuture.isDone()) return;
        reconnectFuture = scheduler.schedule(this::connect, delaySeconds, TimeUnit.SECONDS);
    }

    /** Drops any pending (possibly long back-off) attempt and connects in a second. */
    private synchronized void reconnectNow() {
        if (reconnectFuture != null) reconnectFuture.cancel(false);
        reconnectFuture = null;
        reconnectFuture = scheduler.schedule(this::connect, 1, TimeUnit.SECONDS);
    }

    /** True when the panel says this credential belongs to a proxy the user unlinked. */
    static boolean isRevoked(int status, java.net.http.HttpHeaders headers, Object body) {
        if (status != 401) return false;
        if (headers != null && headers.firstValue("X-Zenlace").map("revoked"::equalsIgnoreCase).orElse(false)) return true;
        return body != null && body.toString().contains("revoked");
    }

    private long backoffSeconds() {
        long base = Math.min(300, (long) (2 * Math.pow(2, Math.min(failures, 8))));
        return base + ThreadLocalRandom.current().nextLong(0, Math.max(2, base / 4));
    }

    private void connect() {
        // this method runs as reconnectFuture itself: forget it so a failure can schedule the next attempt
        synchronized (this) { reconnectFuture = null; }
        if (!isLinked() || isConnected() || connecting) return;
        connecting = true;
        var z = PLUGIN_CONFIG.zenlace;
        try {
            if (http == null) http = PanelHttp.client(z.certPin);
            var wsUrl = z.panelUrl.replaceFirst("^http", "ws") + WS_PATH;
            var ws = http.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + z.proxyId + "." + z.credential)
                .header("User-Agent", "Z-LK/" + BuildConstants.VERSION)
                .buildAsync(URI.create(wsUrl), new Listener())
                .get(30, TimeUnit.SECONDS);
            socket = ws;
            connectedSince = Instant.now();
            failures = 0;
            lastError = "";
            LOG.info("Zenlace connected to {}", z.panelName.isEmpty() ? z.panelUrl : z.panelName);
            sendHello();
            sendStateNow();
            sendAvatar(true);
        } catch (Exception e) {
            var cause = e instanceof ExecutionException && e.getCause() != null ? e.getCause() : e;
            if (cause instanceof WebSocketHandshakeException hs && hs.getResponse() != null) {
                var status = hs.getResponse().statusCode();
                if (isRevoked(status, hs.getResponse().headers(), hs.getResponse().body())) {
                    LOG.warn("The panel removed this proxy. Zenlace deleted; run `zLK zenlace <token>` to link it again.");
                    wipeLink();
                    connecting = false;
                    return;
                }
                lastError = "HTTP " + status;
            } else {
                lastError = String.valueOf(cause.getMessage());
            }
            failures++;
            long delay = backoffSeconds();
            LOG.debug("Zenlace connection failed ({}), retrying in {}s", lastError, delay);
            connecting = false;
            scheduleReconnect(delay);
            return;
        }
        connecting = false;
    }

    private void onClosed(WebSocket which, String why) {
        synchronized (this) {
            // a late close from a socket we already replaced must not touch the current one
            if (socket != null && socket != which) return;
            socket = null;
        }
        connectedSince = null;
        if (!isLinked()) return;
        lastError = why;
        failures++;
        scheduleReconnect(backoffSeconds());
    }

    private void closeSocket(String reason) {
        var ws = socket;
        socket = null;
        if (ws != null) {
            try {
                ws.sendClose(WebSocket.NORMAL_CLOSURE, reason);
            } catch (Exception ignored) { }
            ws.abort();
        }
    }

    public void shutdown() {
        closeSocket("shutdown");
        scheduler.shutdownNow();
        inbound.shutdownNow();
    }

    private void wipeLink() {
        closeSocket("unlinked");
        var z = PLUGIN_CONFIG.zenlace;
        z.panelUrl = "";
        z.certPin = "";
        z.proxyId = 0;
        z.credential = "";
        z.panelName = "";
        z.linkedAt = 0;
        http = null;
        if (directives != null) directives.clearAll();
        saveConfigAsync();
    }

    // ---------------------------------------------------------------- sending

    public void send(JsonObject msg) {
        var ws = socket;
        if (ws == null) return;
        synchronized (sendLock) {
            try {
                ws.sendText(msg.toString(), true).get(15, TimeUnit.SECONDS);
            } catch (Exception e) {
                LOG.debug("Zenlace send failed", e);
                ws.abort();
                onClosed(ws, "send failed");
            }
        }
    }

    private void sendHello() {
        var m = new JsonObject();
        m.addProperty("t", "hello");
        m.addProperty("instanceId", PLUGIN_CONFIG.instanceId);
        m.addProperty("pluginVersion", BuildConstants.VERSION);
        m.addProperty("zenithVersion", LAUNCH_CONFIG.version);
        m.addProperty("mcVersion", MC_VERSION);
        m.addProperty("treeHash", CommandTreeExporter.export().get("hash").getAsString());
        send(m);
    }

    /** Thread-safe and non-blocking: callable from ZenithProxy event handlers. */
    public void sendState() {
        if (isConnected()) scheduler.execute(this::sendStateNow);
    }

    private void sendStateNow() {
        if (!isConnected()) return;
        var m = new JsonObject();
        m.addProperty("t", "state");
        m.add("state", StateCollector.collect(publicIp));
        send(m);
    }

    /** Thread-safe and non-blocking: callable from ZenithProxy event handlers. */
    public void sendEvent(String kind, JsonObject data) {
        if (isConnected()) scheduler.execute(() -> sendEventNow(kind, data));
    }

    private void sendEventNow(String kind, JsonObject data) {
        var m = new JsonObject();
        m.addProperty("t", "event");
        m.addProperty("kind", kind);
        m.addProperty("at", Instant.now().getEpochSecond());
        m.add("data", data == null ? new JsonObject() : data);
        send(m);
        sendStateNow();
    }

    private void sendAvatar(boolean force) {
        var png = StateCollector.avatarPng();
        if (png.length == 0) return;
        var hash = PanelHttp.sha256Hex(png);
        if (!force && hash.equals(lastAvatarHash)) return;
        var m = new JsonObject();
        m.addProperty("t", "avatar");
        m.addProperty("hash", hash);
        m.addProperty("png", Base64.getEncoder().encodeToString(png));
        send(m);
        lastAvatarHash = hash;
    }

    private void safeTick() {
        try {
            if (directives != null) directives.tick();
            if (isConnected()) {
                sendStateNow();
                sendAvatar(false);
            } else if (isLinked()) {
                scheduleReconnect(backoffSeconds());
            }
        } catch (Throwable e) {
            LOG.debug("Zenlace tick error", e);
        }
    }

    private void refreshPublicIp() {
        try {
            var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
            var req = HttpRequest.newBuilder(URI.create("https://checkip.amazonaws.com")).timeout(Duration.ofSeconds(10)).GET().build();
            var ip = client.send(req, HttpResponse.BodyHandlers.ofString()).body().trim();
            if (ip.matches("[0-9a-fA-F:.]{3,45}")) publicIp = ip;
        } catch (Exception e) {
            LOG.debug("Public IP lookup failed", e);
        }
    }

    // ---------------------------------------------------------------- receiving

    private void handle(final String text) {
        final JsonObject msg;
        try {
            msg = JsonParser.parseString(text).getAsJsonObject();
        } catch (Exception e) {
            return;
        }
        var type = msg.has("t") ? msg.get("t").getAsString() : "";
        var id = msg.has("id") ? msg.get("id").getAsString() : "";
        switch (type) {
            case "welcome" -> {
                if (msg.has("panelName")) PLUGIN_CONFIG.zenlace.panelName = msg.get("panelName").getAsString();
            }
            case "ping" -> {
                var pong = new JsonObject();
                pong.addProperty("t", "pong");
                send(pong);
            }
            case "cmd" -> Thread.ofVirtual().name("Z-LK command").start(() -> {
                var res = CommandRunner.run(msg.has("line") ? msg.get("line").getAsString() : "");
                reply(id, res);
                sendState();
            });
            case "getTree" -> Thread.ofVirtual().name("Z-LK tree").start(() -> {
                var tree = CommandTreeExporter.export();
                var m = new JsonObject();
                m.addProperty("t", "tree");
                m.addProperty("id", id);
                m.addProperty("zenithVersion", LAUNCH_CONFIG.version);
                m.add("tree", tree);
                send(m);
            });
            case "getState" -> sendState();
            case "dir" -> {
                var res = directives.apply(msg);
                reply(id, res);
                sendState();
            }
            case "unlinked" -> {
                LOG.warn("The panel unlinked this proxy. Zenlace deleted.");
                wipeLink();
            }
            default -> { }
        }
    }

    private void reply(String id, JsonObject result) {
        result.addProperty("t", "result");
        result.addProperty("id", id);
        send(result);
    }

    private final class Listener implements WebSocket.Listener {
        private final StringBuilder buffer = new StringBuilder();

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            buffer.append(data);
            if (last) {
                var text = buffer.toString();
                buffer.setLength(0);
                inbound.execute(() -> handle(text));
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            if (statusCode == 4401 && reason != null && reason.contains("revoked") && socket == webSocket) {
                inbound.execute(ZenlaceClient.this::wipeLink);
            } else {
                onClosed(webSocket, "closed " + statusCode + " " + reason);
            }
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            onClosed(webSocket, String.valueOf(error.getMessage()));
        }
    }
}
