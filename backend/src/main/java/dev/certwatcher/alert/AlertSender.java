package dev.certwatcher.alert;

/** Seam around email delivery: SMTP locally (Mailpit), SES in AWS (Plan 2). */
public interface AlertSender {
    void send(AlertMessage message) throws AlertSendException;
}
