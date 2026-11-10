package dev.certwatcher.common;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import software.amazon.awssdk.services.sesv2.SesV2Client;

@Configuration
@Profile("aws")
public class AwsConfig {

    /** Default credential chain (the EC2 instance role) and region (AWS_REGION). */
    @Bean
    SesV2Client sesV2Client() {
        return SesV2Client.create();
    }
}
