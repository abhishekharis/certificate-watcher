package dev.certwatcher.alert;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

@Component
@Profile("!aws")
public class SmtpAlertSender implements AlertSender {

    private final JavaMailSender mailSender;
    private final String from;

    public SmtpAlertSender(JavaMailSender mailSender, @Value("${app.alert.from:certwatcher@localhost}") String from) {
        this.mailSender = mailSender;
        this.from = from;
    }

    @Override
    public void send(AlertMessage message) throws AlertSendException {
        SimpleMailMessage mail = new SimpleMailMessage();
        mail.setFrom(from);
        mail.setTo(message.to());
        mail.setSubject("Certificate for " + message.hostname() + " expires in " + message.daysRemaining()
                + " days (" + message.thresholdDays() + "-day warning)");
        mail.setText("The TLS certificate for " + message.hostname() + " expires on " + message.notAfter()
                + " (" + message.daysRemaining() + " days from now).\n\nRenew it before then to avoid outages.");
        try {
            mailSender.send(mail);
        } catch (MailException e) {
            throw new AlertSendException("Could not send alert for " + message.hostname(), e);
        }
    }
}
