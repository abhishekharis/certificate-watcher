package dev.certwatcher.support;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.function.Function;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Replaces real DNS in integration tests: every hostname resolves to the public address 93.184.216.34. */
@TestConfiguration
public class StubResolverConfig {

    @Bean
    @Primary
    Function<String, InetAddress[]> stubHostResolver() {
        return host -> {
            try {
                return new InetAddress[] {InetAddress.getByAddress(new byte[] {93, (byte) 184, (byte) 216, 34})};
            } catch (UnknownHostException e) {
                throw new IllegalStateException(e);
            }
        };
    }
}
