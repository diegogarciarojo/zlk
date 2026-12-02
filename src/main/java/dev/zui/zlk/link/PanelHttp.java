package dev.zui.zlk.link;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedTrustManager;
import java.net.Socket;
import java.net.http.HttpClient;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.HexFormat;

/**
 * Builds the HTTP client used for the zenlace. With an empty pin the JVM's normal
 * certificate validation applies (Let's Encrypt panels). With a pin, only the panel
 * certificate whose SHA-256 matches is accepted (self-signed panels).
 */
public final class PanelHttp {
    private PanelHttp() { }

    public static HttpClient client(final String certPin) {
        var builder = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NEVER)
            .version(HttpClient.Version.HTTP_1_1);
        if (certPin != null && !certPin.isBlank()) {
            try {
                var ctx = SSLContext.getInstance("TLS");
                ctx.init(null, new TrustManager[]{new PinnedTrustManager(certPin)}, null);
                builder.sslContext(ctx);
            } catch (Exception e) {
                throw new IllegalStateException("Unable to set up certificate pinning", e);
            }
        }
        return builder.build();
    }

    public static String sha256Hex(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static final class PinnedTrustManager extends X509ExtendedTrustManager {
        private final String pin;

        PinnedTrustManager(String pin) {
            this.pin = pin.replace(":", "").toLowerCase();
        }

        private void check(X509Certificate[] chain) throws CertificateException {
            if (chain == null || chain.length == 0) throw new CertificateException("Empty certificate chain");
            var actual = sha256Hex(chain[0].getEncoded());
            if (!MessageDigest.isEqual(actual.getBytes(), pin.getBytes())) {
                throw new CertificateException("Panel certificate does not match the zenlace pin");
            }
        }

        @Override public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException { check(chain); }
        @Override public void checkServerTrusted(X509Certificate[] chain, String authType, Socket socket) throws CertificateException { check(chain); }
        @Override public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine) throws CertificateException { check(chain); }
        @Override public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException { throw new CertificateException("not a server"); }
        @Override public void checkClientTrusted(X509Certificate[] chain, String authType, Socket socket) throws CertificateException { throw new CertificateException("not a server"); }
        @Override public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine) throws CertificateException { throw new CertificateException("not a server"); }
        @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
    }
}
