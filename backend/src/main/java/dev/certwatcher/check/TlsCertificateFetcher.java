package dev.certwatcher.check;

import dev.certwatcher.domain.ResolvedTarget;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.List;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Reads the certificate a server presents. Connects to the pinned address and sends the hostname as SNI.
 *
 * <p>SECURITY NOTE: the trust manager below trusts everything. That is intentional and safe here only because this
 * class never sends application data and never makes a trust decision: it opens a handshake purely to <em>read</em>
 * the certificate (which must work for expired and self-signed certificates, the very cases we want to report).
 * Expiry is judged by {@link StatusRule}, not by the TLS stack.
 */
@Component
public class TlsCertificateFetcher implements CertificateFetcher {

    private static final X509TrustManager TRUST_ALL = new X509TrustManager() {
        @Override public void checkClientTrusted(X509Certificate[] chain, String authType) {}
        @Override public void checkServerTrusted(X509Certificate[] chain, String authType) {}
        @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
    };

    private final int timeoutMillis;
    private final SSLContext context;

    public TlsCertificateFetcher(@Value("${app.check.timeout:PT5S}") Duration timeout) {
        this.timeoutMillis = (int) timeout.toMillis();
        try {
            this.context = SSLContext.getInstance("TLS");
            this.context.init(null, new TrustManager[] {TRUST_ALL}, null);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public CertificateInfo fetch(ResolvedTarget target) throws CertificateFetchException {
        try (Socket plain = new Socket()) {
            plain.connect(new InetSocketAddress(target.address(), target.port()), timeoutMillis);
            plain.setSoTimeout(timeoutMillis);
            try (SSLSocket tls = (SSLSocket) context.getSocketFactory()
                    .createSocket(plain, target.hostname(), target.port(), true)) {
                SSLParameters params = tls.getSSLParameters();
                params.setServerNames(List.of(new SNIHostName(target.hostname())));
                tls.setSSLParameters(params);
                tls.startHandshake();
                X509Certificate leaf = (X509Certificate) tls.getSession().getPeerCertificates()[0];
                return new CertificateInfo(leaf.getNotAfter().toInstant(),
                        leaf.getIssuerX500Principal().getName(), leaf.getSubjectX500Principal().getName());
            }
        } catch (IOException | RuntimeException e) {
            throw new CertificateFetchException("Could not read certificate from " + target.hostname() + ":"
                    + target.port() + " (" + e.getClass().getSimpleName() + ": " + e.getMessage() + ")", e);
        }
    }
}
