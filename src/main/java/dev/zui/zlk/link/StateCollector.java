package dev.zui.zlk.link;

import com.google.gson.JsonObject;
import com.zenith.Proxy;
import com.zenith.feature.queue.Queue;
import com.zenith.module.impl.AutoReconnect;
import com.zenith.module.impl.SessionTimeLimit;
import dev.zui.zlk.BuildConstants;
import net.dv8tion.jda.api.OnlineStatus;

import java.time.Instant;

import static com.zenith.Globals.*;
import static dev.zui.zlk.ZLKPlugin.LOG;
import static dev.zui.zlk.ZLKPlugin.PLUGIN_CONFIG;

/** Builds the state snapshot sent to the panel (architecture §2.7). Never includes secrets. */
public final class StateCollector {
    private static final long PROCESS_START = System.currentTimeMillis();

    private StateCollector() { }

    public static JsonObject collect(final String publicIp) {
        var proxy = Proxy.getInstance();
        var o = new JsonObject();
        o.addProperty("username", CONFIG.authentication.username);
        var profile = CACHE.getProfileCache().getProfile();
        o.addProperty("uuid", profile != null && profile.getId() != null ? profile.getId().toString() : "");
        o.addProperty("connected", proxy.isConnected());
        o.addProperty("inQueue", proxy.isConnected() && proxy.isInQueue());
        o.addProperty("online", proxy.isConnected() && !proxy.isInQueue() && proxy.getClient() != null && proxy.getClient().isOnline());
        o.addProperty("queuePosition", proxy.isInQueue() ? proxy.getQueuePosition() : 0);
        var qs = Queue.getQueueStatus();
        o.addProperty("queuePrio", qs.prio());
        o.addProperty("queueRegular", qs.regular());
        o.addProperty("etaSeconds", proxy.isInQueue() && proxy.getQueuePosition() > 0 ? Queue.getQueueWait(proxy.getQueuePosition()) : 0);
        o.addProperty("queueInvestedSeconds", proxy.isConnected() && proxy.isInQueue() ? proxy.getOnlineTimeSeconds() : 0);
        o.addProperty("onlineSeconds", proxy.isConnected() && !proxy.isInQueue() ? proxy.getOnlineTimeSecondsWithQueueSkip() : 0);
        long limit = 8 * 3600;
        try {
            limit = MODULE.get(SessionTimeLimit.class).getSessionTimeLimit().toSeconds();
        } catch (Exception ignored) { }
        o.addProperty("sessionLimitSeconds", limit);
        o.addProperty("prio", proxy.isPrio());
        o.addProperty("prioKnown", proxy.getIsPrio().isPresent());
        boolean reconnecting = false;
        try {
            reconnecting = MODULE.get(AutoReconnect.class).autoReconnectIsInProgress();
        } catch (Exception ignored) { }
        o.addProperty("autoReconnecting", reconnecting);
        o.addProperty("autoReconnectEnabled", CONFIG.client.extra.autoReconnect.enabled);
        o.addProperty("autoConnect", CONFIG.client.autoConnect);
        o.addProperty("activeHoursEnabled", CONFIG.client.extra.utility.actions.activeHours.enabled);
        o.addProperty("playerConnected", proxy.hasActivePlayer());
        o.addProperty("server", CONFIG.client.server.address + ":" + CONFIG.client.server.port);
        o.addProperty("on2b2t", proxy.isOn2b2t());
        o.addProperty("publicIp", publicIp == null ? "" : publicIp);
        o.addProperty("proxyIp", CONFIG.server.getProxyAddress());
        o.addProperty("proxyPort", CONFIG.server.bind.port);
        o.addProperty("zenithVersion", LAUNCH_CONFIG.version);
        o.addProperty("mcVersion", MC_VERSION);
        o.addProperty("pluginVersion", BuildConstants.VERSION);
        o.addProperty("uptimeSeconds", (System.currentTimeMillis() - PROCESS_START) / 1000);
        o.addProperty("serverTime", Instant.now().getEpochSecond());
        var d = PLUGIN_CONFIG.directives;
        o.addProperty("holdAfterKickUntil", d.holdAfterKickUntil);
        o.addProperty("pendingConnectAt", d.pendingConnectAt);
        o.addProperty("endSessionAtRemaining", d.endSessionAtRemaining);
        addDiscord(o, proxy, reconnecting);
        return o;
    }

    private static void addDiscord(JsonObject o, Proxy proxy, boolean reconnecting) {
        String name = CONFIG.authentication.username + " | ZenithProxy";
        String avatarUrl = "";
        String status;
        String activity;
        // Same rules as ZenithProxy's DiscordBot.tickPresence(), used when the bot is off.
        if (reconnecting) {
            status = "idle";
            activity = "AutoReconnecting...";
        } else if (proxy.isConnected() && proxy.isInQueue()) {
            status = "idle";
            activity = Queue.queuePositionStr();
        } else if (proxy.isConnected()) {
            status = "online";
            activity = (proxy.isOn2b2t() ? "2b2t" : CONFIG.client.server.address) + " [" + proxy.getOnlineTimeString() + "]";
        } else {
            status = "dnd";
            activity = "Disconnected";
        }
        boolean botRunning = false;
        try {
            var jda = DISCORD.jda();
            if (DISCORD.isRunning() && jda != null) {
                botRunning = true;
                avatarUrl = jda.getSelfUser().getEffectiveAvatarUrl();
                var channel = CONFIG.discord.channelId.isEmpty() ? null : jda.getTextChannelById(CONFIG.discord.channelId);
                name = channel != null ? channel.getGuild().getSelfMember().getEffectiveName() : jda.getSelfUser().getName();
                var presence = jda.getPresence();
                if (CONFIG.discord.managePresence && presence.getActivity() != null) {
                    var a = presence.getActivity();
                    activity = a.getState() != null && !a.getState().isBlank() ? a.getState() : a.getName();
                    status = statusName(presence.getStatus());
                }
            }
        } catch (Throwable e) {
            LOG.debug("Unable to read Discord presence", e);
        }
        o.addProperty("discordBot", botRunning);
        o.addProperty("discordName", name);
        o.addProperty("discordAvatarUrl", avatarUrl);
        o.addProperty("discordStatus", status);
        o.addProperty("discordActivity", activity);
    }

    private static String statusName(OnlineStatus s) {
        return switch (s) {
            case ONLINE -> "online";
            case IDLE -> "idle";
            case DO_NOT_DISTURB -> "dnd";
            default -> "offline";
        };
    }

    public static byte[] avatarPng() {
        var icon = Proxy.getInstance().getServerIcon();
        return icon == null ? new byte[0] : icon;
    }
}
