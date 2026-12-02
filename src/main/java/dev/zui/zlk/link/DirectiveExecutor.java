package dev.zui.zlk.link;

import com.google.gson.JsonObject;
import com.zenith.Proxy;
import com.zenith.module.impl.AutoReconnect;
import com.zenith.module.impl.SessionTimeLimit;

import java.time.Duration;
import java.time.Instant;

import static com.zenith.Globals.MODULE;
import static com.zenith.Globals.saveConfigAsync;
import static dev.zui.zlk.ZLKPlugin.LOG;
import static dev.zui.zlk.ZLKPlugin.PLUGIN_CONFIG;

/**
 * Executes betterWaking directives locally (architecture §6.6). Every directive expires on its own,
 * so if the panel disappears ZenithProxy simply falls back to its normal behaviour.
 */
public final class DirectiveExecutor {
    /** Longer than 2b2t's reconnect queue-skip window, so a deliberate requeue really requeues. */
    public static final long MIN_OFFLINE_SECONDS = 75;
    public static final long MAX_HOLD_SECONDS = Duration.ofHours(24).toSeconds();

    private static long now() { return Instant.now().getEpochSecond(); }

    private static JsonObject ok(String msg) {
        var o = new JsonObject();
        o.addProperty("ok", true);
        o.addProperty("msg", msg);
        return o;
    }

    private static JsonObject refused(String msg) {
        var o = new JsonObject();
        o.addProperty("ok", false);
        o.addProperty("error", msg);
        return o;
    }

    private static long num(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsLong() : 0;
    }

    public synchronized JsonObject apply(final JsonObject msg) {
        var kind = msg.has("kind") ? msg.get("kind").getAsString() : "";
        var proxy = Proxy.getInstance();
        var d = PLUGIN_CONFIG.directives;
        var t = now();
        if (proxy.isPrio() && !kind.equals("clear") && !kind.equals("connect")) {
            clearAll();
            return refused("account has priority queue; betterWaking does not manage it");
        }
        JsonObject result;
        switch (kind) {
            case "hold" -> {
                long until = Math.min(num(msg, "until"), t + MAX_HOLD_SECONDS);
                d.holdAfterKickUntil = until > t ? until : 0;
                d.expiresAt = Math.max(d.expiresAt, t + Duration.ofHours(36).toSeconds());
                result = ok(d.holdAfterKickUntil == 0 ? "hold cleared" : "hold after session end until " + Instant.ofEpochSecond(until));
            }
            case "holdNow" -> {
                if (proxy.isConnected()) return refused("connected");
                long until = Math.min(num(msg, "until"), t + MAX_HOLD_SECONDS);
                if (until <= t) return refused("hold time is in the past");
                MODULE.get(AutoReconnect.class).cancelAutoReconnect();
                d.connectNotBefore = until;
                d.pendingConnectAt = until;
                d.expiresAt = Math.max(d.expiresAt, until + 3600);
                result = ok("offline until " + Instant.ofEpochSecond(until));
            }
            case "endSessionAt" -> {
                long remaining = num(msg, "remaining");
                if (remaining <= 0) {
                    d.endSessionAtRemaining = 0;
                    result = ok("early session end cleared");
                } else {
                    d.endSessionAtRemaining = remaining;
                    d.endSessionWait = Math.max(MIN_OFFLINE_SECONDS, num(msg, "wait"));
                    d.expiresAt = Math.max(d.expiresAt, t + Duration.ofHours(9).toSeconds());
                    result = ok("session will end with " + remaining + "s left");
                }
            }
            case "requeue" -> {
                long maxInvest = num(msg, "maxInvest");
                if (!proxy.isConnected() || !proxy.isInQueue()) return refused("not in queue");
                if (proxy.hasActivePlayer()) return refused("a player is connected");
                long invested = proxy.getOnlineTimeSeconds();
                if (invested > maxInvest) return refused("queue already has " + invested + "s invested");
                long wait = Math.max(MIN_OFFLINE_SECONDS, Math.min(num(msg, "wait"), MAX_HOLD_SECONDS));
                d.pendingConnectAt = t + wait;
                d.connectNotBefore = t + wait;
                d.expiresAt = Math.max(d.expiresAt, t + wait + 3600);
                proxy.disconnect(DisconnectClassifier.BW_PREFIX + "requeue");
                result = ok("requeue, reconnecting in " + wait + "s");
            }
            case "connect" -> {
                d.pendingConnectAt = 0;
                d.connectNotBefore = 0;
                connectAsync();
                result = ok("connecting");
            }
            case "clear" -> {
                clearAll();
                result = ok("cleared");
            }
            default -> {
                return refused("unknown directive " + kind);
            }
        }
        saveConfigAsync();
        return result;
    }

    public synchronized void clearAll() {
        var d = PLUGIN_CONFIG.directives;
        d.holdAfterKickUntil = 0;
        d.connectNotBefore = 0;
        d.pendingConnectAt = 0;
        d.endSessionAtRemaining = 0;
        d.endSessionWait = 0;
        d.expiresAt = 0;
    }

    /** Called every few seconds by the zenlace scheduler. */
    public synchronized void tick() {
        var d = PLUGIN_CONFIG.directives;
        var proxy = Proxy.getInstance();
        var t = now();
        if (d.expiresAt > 0 && t > d.expiresAt) {
            LOG.info("betterWaking directives expired");
            clearAll();
            saveConfigAsync();
            return;
        }
        if (proxy.isPrio()) {
            if (d.expiresAt > 0) {
                clearAll();
                saveConfigAsync();
            }
            return;
        }
        if (d.pendingConnectAt > 0 && t >= d.pendingConnectAt) {
            d.pendingConnectAt = 0;
            d.connectNotBefore = 0;
            saveConfigAsync();
            if (!proxy.isConnected() && !MODULE.get(AutoReconnect.class).autoReconnectIsInProgress()) {
                LOG.info("betterWaking: scheduled connect");
                connectAsync();
            }
        }
        if (d.endSessionAtRemaining > 0 && proxy.isConnected() && !proxy.isInQueue() && !proxy.hasActivePlayer()) {
            long limit = MODULE.get(SessionTimeLimit.class).getSessionTimeLimit().toSeconds();
            long remaining = limit - proxy.getOnlineTimeSecondsWithQueueSkip();
            if (remaining <= d.endSessionAtRemaining) {
                long wait = Math.max(MIN_OFFLINE_SECONDS, d.endSessionWait);
                d.endSessionAtRemaining = 0;
                d.pendingConnectAt = t + wait;
                d.connectNotBefore = t + wait;
                saveConfigAsync();
                LOG.info("betterWaking: ending session early ({}s left), back to queue in {}s", remaining, wait);
                proxy.disconnect(DisconnectClassifier.BW_PREFIX + "early session end");
            }
        }
    }

    /**
     * Decides whether ZenithProxy's AutoReconnect should run after a disconnect.
     * @return true if the reconnect must be cancelled because Z-LK will reconnect later itself
     */
    public synchronized boolean shouldCancelAutoReconnect(DisconnectClassifier.Kind kind) {
        var d = PLUGIN_CONFIG.directives;
        var t = now();
        if (Proxy.getInstance().isPrio()) return false;
        if (kind == DisconnectClassifier.Kind.BW) return true;
        if (kind == DisconnectClassifier.Kind.SESSION_END && d.holdAfterKickUntil > t) {
            d.pendingConnectAt = Math.min(d.holdAfterKickUntil, t + MAX_HOLD_SECONDS);
            d.connectNotBefore = d.pendingConnectAt;
            d.holdAfterKickUntil = 0;
            saveConfigAsync();
            LOG.info("betterWaking: session ended, staying offline until {}", Instant.ofEpochSecond(d.pendingConnectAt));
            return true;
        }
        if (d.connectNotBefore > t && (kind == DisconnectClassifier.Kind.SESSION_END)) {
            d.pendingConnectAt = d.connectNotBefore;
            return true;
        }
        return false;
    }

    private static void connectAsync() {
        Thread.ofVirtual().name("Z-LK connect").start(() -> {
            var proxy = Proxy.getInstance();
            if (proxy.isConnected()) return;
            proxy.connectAndCatchExceptions();
        });
    }
}
