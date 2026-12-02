package dev.zui.zlk.link;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static dev.zui.zlk.link.DisconnectClassifier.Kind.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

class DisconnectClassifierTest {
    private static final Duration LIMIT = Duration.ofHours(8);

    @Test
    void ownDisconnectsWinOverEverythingElse() {
        assertEquals(BW, DisconnectClassifier.classify("[betterWaking] requeue", false, Duration.ofHours(8), LIMIT, true, true));
        assertEquals(ACTIVE_HOURS, DisconnectClassifier.classify("[Active Hours] Registered Time: 16:00", true, Duration.ZERO, LIMIT, false, false));
    }

    @Test
    void eightHourKickIsSessionEnd() {
        assertEquals(SESSION_END, DisconnectClassifier.classify("You have been kicked", false, Duration.ofMinutes(479), LIMIT, false, false));
    }

    @Test
    void recentWarningMarksSessionEndEvenWithUnknownDuration() {
        assertEquals(SESSION_END, DisconnectClassifier.classify("Kicked", false, Duration.ofMinutes(30), LIMIT, true, false));
    }

    @Test
    void queueDisconnectIsNeverSessionEnd() {
        assertEquals(UNEXPECTED, DisconnectClassifier.classify("Read timed out.", true, Duration.ofHours(9), LIMIT, true, false));
    }

    @Test
    void shortSessionTimeoutIsUnexpected() {
        assertEquals(UNEXPECTED, DisconnectClassifier.classify("Read timed out.", false, Duration.ofHours(3), LIMIT, false, false));
    }

    @Test
    void restartsAreRecognised() {
        assertEquals(RESTART, DisconnectClassifier.classify("Server restarting", true, Duration.ZERO, LIMIT, false, false));
        assertEquals(RESTART, DisconnectClassifier.classify("Connection lost", false, Duration.ofHours(1), LIMIT, false, true));
    }

    @Test
    void zenithReasonsMapToTheirKinds() {
        assertEquals(MANUAL, DisconnectClassifier.classify("Manual Disconnect", false, Duration.ZERO, LIMIT, false, false));
        assertEquals(SYSTEM, DisconnectClassifier.classify("System Disconnect", false, Duration.ZERO, LIMIT, false, false));
        assertEquals(LOGIN_FAILED, DisconnectClassifier.classify("Login Failed", false, Duration.ZERO, LIMIT, false, false));
        assertEquals(SHUTDOWN, DisconnectClassifier.classify("Server closed.", false, Duration.ofHours(8), LIMIT, false, false));
    }
}
