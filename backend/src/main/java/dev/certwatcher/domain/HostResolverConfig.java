package dev.certwatcher.domain;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.function.Function;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class HostResolverConfig {

    /** Real DNS. Tests replace it with a stub so they never touch the network. */
    @Bean
    Function<String, InetAddress[]> hostResolver() {
        return host -> {
            try {
                return InetAddress.getAllByName(host);
            } catch (UnknownHostException e) {
                throw new IllegalStateException(e);
            }
        };
    }
}
