package dev.zui.zlk;

/**
 * Persistent Z-LK configuration, stored by ZenithProxy at plugins/config/z-lk.json.
 * It survives ZenithProxy restarts, EC2 reboots and plugin updates, so the zenlace
 * never needs the original token again.
 */
public class ZLKConfig {
    /** Random id generated on first load; lets the panel recognise this proxy if it is re-zenlaced. */
    public String instanceId = "";

    public final Zenlace zenlace = new Zenlace();
    public static final class Zenlace {
        /** Panel base URL, e.g. https://panel.example.duckdns.org:2053/abc123/ (always ends with '/'). */
        public String panelUrl = "";
        /** Optional SHA-256 fingerprint (hex) of the panel certificate, for self-signed panels. */
        public String certPin = "";
        /** Proxy id assigned by the panel. */
        public long proxyId = 0;
        /** Per-proxy credential issued by the panel at enrollment. Never shown to the user. */
        public String credential = "";
        /** Epoch seconds of the enrollment. */
        public long linkedAt = 0;
        public String panelName = "";
    }

    /** betterWaking directives currently in force. Kept on disk so they survive restarts. */
    public final Directives directives = new Directives();
    public static final class Directives {
        /** On the next session-limit kick, stay offline until this epoch second (0 = none). */
        public long holdAfterKickUntil = 0;
        /** Do not connect before this epoch second; also used for scheduled reconnects (0 = none). */
        public long connectNotBefore = 0;
        /** Connect at this epoch second if still disconnected (0 = none). */
        public long pendingConnectAt = 0;
        /** End the play session early when the remaining session time drops to this many seconds (0 = none). */
        public long endSessionAtRemaining = 0;
        /** Seconds to stay offline after an early session end. */
        public long endSessionWait = 0;
        /** Epoch second after which all directives above are void. */
        public long expiresAt = 0;
    }
}
