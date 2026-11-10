package dev.certwatcher.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TargetValidatorTest {

    private static InetAddress ip(String literal) {
        try {
            return InetAddress.getByName(literal);
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }

    private static TargetValidator validatorResolvingTo(String... addresses) {
        InetAddress[] resolved = java.util.Arrays.stream(addresses).map(TargetValidatorTest::ip).toArray(InetAddress[]::new);
        Function<String, InetAddress[]> resolver = host -> resolved;
        return new TargetValidator(resolver, List.of(443));
    }

    @Test
    void normalizesCaseAndTrailingDot() {
        assertThat(validatorResolvingTo("93.184.216.34").normalizeHostname("Example.COM.")).isEqualTo("example.com");
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://example.com/x", " example.com", "1.2.3.4", "[::1]", "a..b", "localhost", "bad_host.com", ""})
    void rejectsMalformedHostnames(String hostname) {
        assertThatThrownBy(() -> validatorResolvingTo("93.184.216.34").validate(hostname, 443))
                .isInstanceOf(InvalidTargetException.class);
    }

    @Test
    void rejectsOverlongLabelAndOverlongName() {
        TargetValidator v = validatorResolvingTo("93.184.216.34");
        assertThatThrownBy(() -> v.validate("a".repeat(64) + ".com", 443)).isInstanceOf(InvalidTargetException.class);
        String tooLong = ("a".repeat(60) + ".").repeat(4) + "com";
        assertThatThrownBy(() -> v.validate(tooLong + ".example".repeat(2), 443)).isInstanceOf(InvalidTargetException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"10.0.0.5", "192.168.1.1", "172.16.0.1", "169.254.169.254", "0.0.0.0", "100.64.0.1",
            "127.0.0.1", "::1", "fe80::1", "fc00::1", "::ffff:127.0.0.1", "::ffff:10.0.0.1", "224.0.0.1", "198.18.0.1"})
    void rejectsNonPublicAddresses(String address) {
        assertThatThrownBy(() -> validatorResolvingTo(address).validate("example.com", 443))
                .isInstanceOf(InvalidTargetException.class);
    }

    @Test
    void rejectsWhenAnyAnswerIsNonPublic() {
        assertThatThrownBy(() -> validatorResolvingTo("93.184.216.34", "10.0.0.5").validate("example.com", 443))
                .isInstanceOf(InvalidTargetException.class);
    }

    @Test
    void acceptsPublicAddressAndReturnsItPinned() {
        ResolvedTarget target = validatorResolvingTo("93.184.216.34").validate("Example.com", null);
        assertThat(target.hostname()).isEqualTo("example.com");
        assertThat(target.address()).isEqualTo(ip("93.184.216.34"));
        assertThat(target.port()).isEqualTo(443);
    }

    @ParameterizedTest
    @ValueSource(ints = {22, 0, 70000, -1, 8443})
    void rejectsPortsOutsideTheAllowlist(int port) {
        assertThatThrownBy(() -> validatorResolvingTo("93.184.216.34").validate("example.com", port))
                .isInstanceOf(InvalidTargetException.class);
    }

    @Test
    void rejectsUnresolvableHosts() {
        Function<String, InetAddress[]> failing = host -> {
            throw new RuntimeException(new UnknownHostException(host));
        };
        assertThatThrownBy(() -> new TargetValidator(failing, List.of(443)).validate("nope.example.com", 443))
                .isInstanceOf(InvalidTargetException.class);
    }
}
