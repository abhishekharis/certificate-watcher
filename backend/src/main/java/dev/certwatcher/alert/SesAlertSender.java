package dev.certwatcher.alert;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.model.SendEmailRequest;

/**
 * Sends alerts through the SES API using the EC2 instance role: no SMTP credentials exist anywhere.
 * SES in sandbox mode only delivers to verified addresses; a rejection surfaces as {@link AlertSendException}.
 */
@Component
@Profile("aws")
public class SesAlertSender implements AlertSender {

    private final SesV2Client client;
    private final String from;

    public SesAlertSender(SesV2Client client, @Value("${app.alert.from}") String from) {
        this.client = client;
        this.from = from;
    }

    @Override
    public void send(AlertMessage message) throws AlertSendException {
        String subject = "Certificate for " + message.hostname() + " expires in " + message.daysRemaining()
                + " days (" + message.thresholdDays() + "-day warning)";
        String body = "The TLS certificate for " + message.hostname() + " expires on " + message.notAfter()
                + " (" + message.daysRemaining() + " days from now).\n\nRenew it before then to avoid outages.";
        SendEmailRequest request = SendEmailRequest.builder()
                .fromEmailAddress(from)
                .destination(d -> d.toAddresses(message.to()))
                .content(c -> c.simple(m -> m
                        .subject(s -> s.data(subject))
                        .body(b -> b.text(t -> t.data(body)))))
                .build();
        try {
            client.sendEmail(request);
        } catch (SdkException e) { // service errors, throttling, and client errors (no region/credentials)
            throw new AlertSendException("Could not send alert for " + message.hostname(), e);
        }
    }
}
