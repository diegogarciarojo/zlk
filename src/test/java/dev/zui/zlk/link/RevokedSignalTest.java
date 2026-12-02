package dev.zui.zlk.link;

import org.junit.jupiter.api.Test;

import java.net.http.HttpHeaders;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The link must only be wiped when the panel explicitly says "revoked", never on a plain 401 or an outage. */
class RevokedSignalTest {
    private static HttpHeaders headers(Map<String, List<String>> map) {
        return HttpHeaders.of(map, (a, b) -> true);
    }

    @Test
    void headerSignalWipes() {
        assertTrue(ZenlaceClient.isRevoked(401, headers(Map.of("X-Zenlace", List.of("revoked"))), null));
    }

    @Test
    void bodySignalWipes() {
        assertTrue(ZenlaceClient.isRevoked(401, headers(Map.of()), "{\"msg\":\"revoked\"}"));
    }

    @Test
    void plainUnauthorisedKeepsTheLink() {
        assertFalse(ZenlaceClient.isRevoked(401, headers(Map.of()), null));
        assertFalse(ZenlaceClient.isRevoked(401, headers(Map.of()), "unauthorized"));
    }

    @Test
    void otherStatusesKeepTheLink() {
        assertFalse(ZenlaceClient.isRevoked(502, headers(Map.of("X-Zenlace", List.of("revoked"))), "revoked"));
        assertFalse(ZenlaceClient.isRevoked(403, null, null));
    }
}
