package dev.certwatcher.alert;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.model.SendEmailRequest;
import software.amazon.awssdk.services.sesv2.model.SesV2Exception;
import software.amazon.awssdk.services.sesv2.model.TooManyRequestsException;

class SesAlertSenderTest {

    private final SesV2Client client = mock(SesV2Client.class);
    private final SesAlertSender sender = new SesAlertSender(client, "certwatcher@example.com");
    private final AlertMessage message =
            new AlertMessage("admin@example.com", "ses.example.com", Instant.parse("2027-03-01T12:00:00Z"), 29, 30);

    @Test
    void sendsOneEmailWithTheExpectedRecipientSenderSubjectAndBody() throws Exception {
        sender.send(message);

        ArgumentCaptor<SendEmailRequest> captor = ArgumentCaptor.forClass(SendEmailRequest.class);
        verify(client).sendEmail(captor.capture());
        SendEmailRequest request = captor.getValue();
        assertThat(request.destination().toAddresses()).containsExactly("admin@example.com");
        assertThat(request.fromEmailAddress()).isEqualTo("certwatcher@example.com");
        assertThat(request.content().simple().subject().data()).contains("ses.example.com").contains("29");
        assertThat(request.content().simple().body().text().data()).contains("2027-03-01T12:00:00Z");
    }

    @Test
    void anUnverifiedRecipientRejectedBySesBecomesAlertSendException() {
        SesV2Exception rejected = (SesV2Exception) SesV2Exception.builder().message("Email address is not verified").build();
        when(client.sendEmail(any(SendEmailRequest.class))).thenThrow(rejected);

        assertThatThrownBy(() -> sender.send(message)).isInstanceOf(AlertSendException.class).hasCause(rejected);
    }

    @Test
    void missingRegionOrCredentialsBecomeAlertSendException() {
        SdkClientException noRegion = SdkClientException.create("Unable to load region");
        when(client.sendEmail(any(SendEmailRequest.class))).thenThrow(noRegion);

        assertThatThrownBy(() -> sender.send(message)).isInstanceOf(AlertSendException.class).hasCause(noRegion);
    }

    @Test
    void throttlingBecomesAlertSendException() {
        TooManyRequestsException throttled = TooManyRequestsException.builder().message("slow down").build();
        when(client.sendEmail(any(SendEmailRequest.class))).thenThrow(throttled);

        assertThatThrownBy(() -> sender.send(message)).isInstanceOf(AlertSendException.class).hasCause(throttled);
    }
}
