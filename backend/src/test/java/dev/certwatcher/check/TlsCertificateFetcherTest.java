package dev.certwatcher.check;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.certwatcher.domain.ResolvedTarget;
import dev.certwatcher.support.TestCertificates;
import dev.certwatcher.support.TlsTestServer;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;

/** Targets are built directly (loopback), which deliberately bypasses the SSRF guard: that lives in TargetValidator. */
class TlsCertificateFetcherTest {

    private static ResolvedTarget local(int port) {
        return new ResolvedTarget("localhost", InetAddress.getLoopbackAddress(), port);
    }

    private final TlsCertificateFetcher fetcher = new TlsCertificateFetcher(Duration.ofMillis(500));

    @Test
    void readsNotAfterAndSubjectFromASelfSignedCertificate() throws Exception {
        Instant notAfter = Instant.now().plus(40, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        try (TlsTestServer server = TlsTestServer.serving(
                TestCertificates.selfSigned("localhost", Instant.now().minus(1, ChronoUnit.DAYS), notAfter))) {
            CertificateInfo info = fetcher.fetch(local(server.port()));
            assertThat(info.notAfter()).isEqualTo(notAfter);
            assertThat(info.subject()).contains("CN=localhost");
        }
    }

    @Test
    void stillReadsAnAlreadyExpiredCertificate() throws Exception {
        Instant notAfter = Instant.now().minus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        try (TlsTestServer server = TlsTestServer.serving(
                TestCertificates.selfSigned("localhost", Instant.now().minus(30, ChronoUnit.DAYS), notAfter))) {
            assertThat(fetcher.fetch(local(server.port())).notAfter()).isEqualTo(notAfter);
        }
    }

    @Test
    void aServerThatNeverCompletesTheHandshakeFailsWithinTheTimeout() throws Exception {
        try (TlsTestServer server = TlsTestServer.hanging()) {
            long start = System.nanoTime();
            assertThatThrownBy(() -> fetcher.fetch(local(server.port()))).isInstanceOf(CertificateFetchException.class);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
        }
    }

    @Test
    void aClosedPortFails() throws Exception {
        int closedPort;
        try (ServerSocket s = new ServerSocket(0)) {
            closedPort = s.getLocalPort();
        }
        assertThatThrownBy(() -> fetcher.fetch(local(closedPort))).isInstanceOf(CertificateFetchException.class);
    }
}
