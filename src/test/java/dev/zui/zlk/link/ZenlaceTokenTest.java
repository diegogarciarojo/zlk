package dev.zui.zlk.link;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class ZenlaceTokenTest {
    private static String token(String json) {
        return "zlk1." + Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void parsesPanelUrlAndAddsTrailingSlash() {
        var t = ZenlaceToken.parse(token("{\"u\":\"https://panel.example.org:2053/abc\",\"i\":\"7\",\"s\":\"sec\",\"p\":\"\"}"));
        assertEquals("https://panel.example.org:2053/abc/", t.panelUrl());
        assertEquals("7", t.tokenId());
        assertEquals("sec", t.secret());
        assertEquals("", t.certPin());
    }

    @Test
    void normalisesColonSeparatedPin() {
        var pin = "AB:".repeat(31) + "AB";
        var t = ZenlaceToken.parse(token("{\"u\":\"https://1.2.3.4:2053/\",\"i\":\"1\",\"s\":\"x\",\"p\":\"" + pin + "\"}"));
        assertEquals("ab".repeat(32), t.certPin());
    }

    @Test
    void rejectsPlainHttpToRemoteHosts() {
        var e = assertThrows(IllegalArgumentException.class,
            () -> ZenlaceToken.parse(token("{\"u\":\"http://panel.example.org/\",\"i\":\"1\",\"s\":\"x\"}")));
        assertTrue(e.getMessage().contains("https"), e.getMessage());
    }

    @Test
    void acceptsPlainHttpToLocalhostForDevelopment() {
        var t = ZenlaceToken.parse(token("{\"u\":\"http://localhost:2053/\",\"i\":\"1\",\"s\":\"x\"}"));
        assertEquals("http://localhost:2053/", t.panelUrl());
    }

    @Test
    void rejectsForeignStrings() {
        assertThrows(IllegalArgumentException.class, () -> ZenlaceToken.parse("hello"));
        assertThrows(IllegalArgumentException.class, () -> ZenlaceToken.parse("zlk1.%%%"));
        assertThrows(IllegalArgumentException.class, () -> ZenlaceToken.parse(token("{\"u\":\"https://a/\",\"i\":\"\",\"s\":\"x\"}")));
    }
}
