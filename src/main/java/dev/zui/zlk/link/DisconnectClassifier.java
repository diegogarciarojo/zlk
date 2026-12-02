package dev.zui.zlk.link;

import java.time.Duration;
import java.util.Locale;

/**
 * Classifies a ZenithProxy disconnect so the panel can tell betterWaking's own actions,
 * the normal session-limit kick and unexpected events apart (architecture §6.7).
 */
public final class DisconnectClassifier {
    public static final String BW_PREFIX = "[betterWaking] ";
    public static final String ACTIVE_HOURS_PREFIX = "[Active Hours] ";

    /** SYSTEM = ZenithProxy's own modules (reconnect command, AutoDisconnect, max playtime). */
    public enum Kind { BW, SESSION_END, MANUAL, SYSTEM, ACTIVE_HOURS, RESTART, SHUTDOWN, LOGIN_FAILED, UNEXPECTED }

    private DisconnectClassifier() { }

    /**
     * @param reason              disconnect reason string
     * @param wasInQueue          whether the client was in the queue when it disconnected
     * @param onlineWithSkip      in-game session duration, including 2b2t queue skips
     * @param sessionLimit        current non-prio session limit (8h today)
     * @param recentLimitWarning  a SessionTimeLimitWarningEvent was seen in the last 15 minutes
     * @param recentRestart       a ServerRestartingEvent was seen in the last 10 minutes
     */
    public static Kind classify(String reason, boolean wasInQueue, Duration onlineWithSkip, Duration sessionLimit,
                                boolean recentLimitWarning, boolean recentRestart) {
        var r = reason == null ? "" : reason;
        if (r.startsWith(BW_PREFIX)) return Kind.BW;
        if (r.startsWith(ACTIVE_HOURS_PREFIX)) return Kind.ACTIVE_HOURS;
        switch (r) {
            case "Manual Disconnect": return Kind.MANUAL;
            case "Login Failed": return Kind.LOGIN_FAILED;
            case "Server closed.": return Kind.SHUTDOWN;
            case "System Disconnect", "Max Playtime Disconnect": return Kind.SYSTEM;
            default: break;
        }
        var lower = r.toLowerCase(Locale.ROOT);
        if (!wasInQueue) {
            var nearLimit = onlineWithSkip != null && sessionLimit != null
                && onlineWithSkip.compareTo(sessionLimit.minus(Duration.ofMinutes(10))) >= 0;
            if (nearLimit || recentLimitWarning) return Kind.SESSION_END;
        }
        if (recentRestart || lower.contains("restart")) return Kind.RESTART;
        return Kind.UNEXPECTED;
    }
}
