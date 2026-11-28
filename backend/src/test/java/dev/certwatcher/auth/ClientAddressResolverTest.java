package dev.certwatcher.auth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class ClientAddressResolverTest {

    private MockHttpServletRequest request(String remote, String xForwardedFor, String forwarded) {
        MockHttpServletRequest r = new MockHttpServletRequest();
        r.setRemoteAddr(remote);
        if (xForwardedFor != null) r.addHeader("X-Forwarded-For", xForwardedFor);
        if (forwarded != null) r.addHeader("Forwarded", forwarded);
        return r;
    }

    @Test
    void withNoTrustedProxyTheDirectPeerIsUsedAndForwardedHeadersAreIgnored() {
        var resolver = new ClientAddressResolver(0);
        assertThat(resolver.resolve(request("10.0.0.1", "9.9.9.9", "for=8.8.8.8"))).isEqualTo("10.0.0.1");
    }

    @Test
    void withOneTrustedProxyTheLastEntryIsUsedBecauseThatIsTheOneTheProxyAppended() {
        var resolver = new ClientAddressResolver(1);
        // the client claimed to be 6.6.6.6; the trusted proxy appended the real address 1.2.3.4
        assertThat(resolver.resolve(request("10.0.0.1", "6.6.6.6, 1.2.3.4", null))).isEqualTo("1.2.3.4");
    }

    @Test
    void theStandardForwardedHeaderIsNeverTrusted() {
        var resolver = new ClientAddressResolver(1);
        assertThat(resolver.resolve(request("10.0.0.1", "1.2.3.4", "for=6.6.6.6"))).isEqualTo("1.2.3.4");
    }

    @Test
    void aMissingOrTooShortHeaderFallsBackToTheDirectPeer() {
        assertThat(new ClientAddressResolver(1).resolve(request("10.0.0.1", null, null))).isEqualTo("10.0.0.1");
        assertThat(new ClientAddressResolver(2).resolve(request("10.0.0.1", "1.2.3.4", null))).isEqualTo("10.0.0.1");
        assertThat(new ClientAddressResolver(1).resolve(request("10.0.0.1", " , ", null))).isEqualTo("10.0.0.1");
    }

    @Test
    void twoTrustedProxiesTakeTheSecondEntryFromTheRight() {
        assertThat(new ClientAddressResolver(2).resolve(request("10.0.0.1", "6.6.6.6, 1.2.3.4, 10.9.9.9", null))).isEqualTo("1.2.3.4");
    }
}
