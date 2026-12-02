package dev.zui.zlk.module;

import com.github.rfresh2.EventConsumer;
import com.google.gson.JsonObject;
import com.zenith.event.client.ClientConnectEvent;
import com.zenith.event.client.ClientDisconnectEvent;
import com.zenith.event.client.ClientLoginFailedEvent;
import com.zenith.event.client.ClientOnlineEvent;
import com.zenith.event.client.PrioStatusUpdateEvent;
import com.zenith.event.module.AutoReconnectDecisionEvent;
import com.zenith.event.module.SessionTimeLimitWarningEvent;
import com.zenith.event.queue.QueueCompleteEvent;
import com.zenith.event.queue.QueuePositionUpdateEvent;
import com.zenith.event.queue.QueueStartEvent;
import com.zenith.event.server.ServerRestartingEvent;
import com.zenith.module.api.Module;
import com.zenith.module.impl.SessionTimeLimit;
import dev.zui.zlk.link.DirectiveExecutor;
import dev.zui.zlk.link.DisconnectClassifier;
import dev.zui.zlk.link.ZenlaceClient;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static com.github.rfresh2.EventConsumer.of;
import static com.zenith.Globals.MODULE;

/** Listens to ZenithProxy events, reports them through the zenlace and applies betterWaking holds. */
public class ZenlaceModule extends Module {
    private final ZenlaceClient client;
    private final DirectiveExecutor directives;
    private volatile Instant lastRestart = Instant.EPOCH;
    private volatile Instant lastLimitWarning = Instant.EPOCH;
    private volatile Instant lastPositionPush = Instant.EPOCH;

    public ZenlaceModule(ZenlaceClient client, DirectiveExecutor directives) {
        this.client = client;
        this.directives = directives;
    }

    @Override
    public boolean enabledSetting() {
        return true;
    }

    @Override
    public List<EventConsumer<?>> registerEvents() {
        return List.of(
            of(AutoReconnectDecisionEvent.class, this::onAutoReconnectDecision),
            of(ClientDisconnectEvent.class, this::onDisconnect),
            of(ClientConnectEvent.class, e -> client.sendEvent("connect", null)),
            of(ClientLoginFailedEvent.class, e -> client.sendEvent("loginFailed", null)),
            of(QueueStartEvent.class, this::onQueueStart),
            of(QueueCompleteEvent.class, e -> {
                var d = new JsonObject();
                d.addProperty("queueSeconds", e.queueDuration().toSeconds());
                client.sendEvent("queueComplete", d);
            }),
            of(ClientOnlineEvent.class, e -> client.sendEvent("online", null)),
            of(PrioStatusUpdateEvent.class, e -> {
                var d = new JsonObject();
                d.addProperty("prio", e.prio());
                if (e.prio()) directives.clearAll();
                client.sendEvent("prio", d);
            }),
            of(ServerRestartingEvent.class, e -> {
                lastRestart = Instant.now();
                var d = new JsonObject();
                d.addProperty("message", e.message());
                client.sendEvent("restart", d);
            }),
            of(SessionTimeLimitWarningEvent.class, e -> {
                lastLimitWarning = Instant.now();
                client.sendEvent("sessionWarning", null);
            }),
            of(QueuePositionUpdateEvent.class, e -> {
                if (lastPositionPush.isBefore(Instant.now().minusSeconds(5))) {
                    lastPositionPush = Instant.now();
                    client.sendState();
                }
            })
        );
    }

    private DisconnectClassifier.Kind classify(ClientDisconnectEvent e) {
        Duration limit = Duration.ofHours(8);
        try {
            limit = MODULE.get(SessionTimeLimit.class).getSessionTimeLimit();
        } catch (Exception ignored) { }
        var now = Instant.now();
        return DisconnectClassifier.classify(
            e.reason(),
            e.wasInQueue(),
            e.onlineDurationWithQueueSkip(),
            limit,
            lastLimitWarning.isAfter(now.minus(Duration.ofMinutes(15))),
            lastRestart.isAfter(now.minus(Duration.ofMinutes(10))));
    }

    private void onAutoReconnectDecision(AutoReconnectDecisionEvent event) {
        var kind = classify(event.getDisconnectEvent());
        if (directives.shouldCancelAutoReconnect(kind)) {
            event.setCancelled(true);
        }
    }

    private void onDisconnect(ClientDisconnectEvent e) {
        var d = new JsonObject();
        d.addProperty("reason", e.reason());
        d.addProperty("class", classify(e).name());
        d.addProperty("wasInQueue", e.wasInQueue());
        d.addProperty("queuePosition", e.queuePosition());
        d.addProperty("onlineSeconds", e.onlineDurationWithQueueSkip() == null ? 0 : e.onlineDurationWithQueueSkip().toSeconds());
        client.sendEvent("disconnect", d);
    }

    private void onQueueStart(QueueStartEvent e) {
        var d = new JsonObject();
        d.addProperty("wasOnline", e.wasOnline());
        client.sendEvent("queueStart", d);
    }
}
