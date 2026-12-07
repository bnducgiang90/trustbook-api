package org.klkt.klktaccouting.commerce.mail;

import jakarta.mail.MessagingException;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailSendException;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MailSenderTests {
    @Test void errorsWithoutCauseHaveNoSmtpCode() {
        assertNull(MailSender.smtpCode(new MailSendException("down")));
        assertNull(MailSender.smtpCode(new MessagingException("no next")));
        assertFalse(MailSender.addressRejected(new MailSendException("down", new IllegalStateException())));
    }

    @Test void readsTheCodeOfANestedFailedMessage() {
        var smtp = new org.eclipse.angus.mail.smtp.SMTPSendFailedException("DATA", 451, "451 Simulated", null, null, null, null);
        var failed = new MailSendException(Map.of(new Object(), smtp));
        assertEquals(451, MailSender.smtpCode(failed));
        assertFalse(MailSender.addressRejected(failed));
    }
}
