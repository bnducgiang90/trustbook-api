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

    /** Without SPRING_MAIL_HOST there is no JavaMailSender bean: the queue waits instead of failing the start. */
    @Test void waitsWithoutSmtpOrSender() {
        var none = new org.springframework.beans.factory.support.StaticListableBeanFactory()
            .<org.springframework.mail.javamail.JavaMailSender>getBeanProvider(org.springframework.mail.javamail.JavaMailSender.class);
        var noSmtp = new MailSender(new org.springframework.jdbc.datasource.DriverManagerDataSource(), none, null, null, null, new org.springframework.jdbc.datasource.DataSourceTransactionManager(),
            "tb@example.test", "TrustBook Cloud", "", 500, "", "smtp.example.test", null);
        assertFalse(noSmtp.configured());
        noSmtp.deliver(1, 2); // returns before touching the database, which has no connection here

        var factory = new org.springframework.beans.factory.support.StaticListableBeanFactory();
        factory.addBean("mailSender", new org.springframework.mail.javamail.JavaMailSenderImpl());
        var some = factory.<org.springframework.mail.javamail.JavaMailSender>getBeanProvider(org.springframework.mail.javamail.JavaMailSender.class);
        assertFalse(new MailSender(new org.springframework.jdbc.datasource.DriverManagerDataSource(), some, null, null, null, new org.springframework.jdbc.datasource.DataSourceTransactionManager(),
            "", "TrustBook Cloud", "", 500, "", "smtp.example.test", null).configured());
        // The yaml placeholder leaves an empty host: Spring still builds a sender, but nothing can be sent.
        assertFalse(new MailSender(new org.springframework.jdbc.datasource.DriverManagerDataSource(), some, null, null, null, new org.springframework.jdbc.datasource.DataSourceTransactionManager(),
            "tb@example.test", "TrustBook Cloud", "", 500, "", "", null).configured());
        assertTrue(new MailSender(new org.springframework.jdbc.datasource.DriverManagerDataSource(), some, null, null, null, new org.springframework.jdbc.datasource.DataSourceTransactionManager(),
            "tb@example.test", "TrustBook Cloud", "", 500, "", "smtp.example.test", null).configured());
    }

    @Test void allowListKeepsSyntheticAddressesLocal() {
        var rules = MailSender.rules(" Owner@Gmail.com, @congty.vn ,");
        assertTrue(MailSender.allowed("owner@gmail.com", rules));
        assertTrue(MailSender.allowed("ke.toan@congty.vn", rules));
        assertFalse(MailSender.allowed("client-a@example.test", rules));
        assertFalse(MailSender.allowed("other@gmail.com", rules));
        assertTrue(MailSender.allowed("anyone@example.test", MailSender.rules("")));
    }

    @Test void inlineImagesHaveContentIdAndFileName() throws Exception {
        var message = new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new java.util.Properties()));
        var rendered = new MailTemplates.Rendered("Tiêu đề", "Xem trước", "<img src=\"cid:logo\"><img src=\"cid:qr\">", "Chữ thuần");
        MailSender.compose(message, "a@example.test", new jakarta.mail.internet.InternetAddress("tb@example.test", "TrustBook Cloud", "UTF-8"),
            "hotro@example.test", rendered, new byte[]{1, 2, 3}, new byte[]{4, 5});
        message.saveChanges();
        var related = (jakarta.mail.internet.MimeMultipart) message.getContent();
        assertTrue(related.getContentType().startsWith("multipart/related"), related.getContentType());
        var images = new java.util.HashMap<String, String>();
        for (int i = 0; i < related.getCount(); i++) {
            var part = (jakarta.mail.internet.MimeBodyPart) related.getBodyPart(i);
            if (part.getContentID() != null) {
                assertEquals("inline", part.getDisposition());
                assertTrue(part.getContentType().startsWith("image/png"), part.getContentType());
                images.put(part.getContentID(), part.getFileName());
            }
        }
        assertEquals(java.util.Map.of("<logo>", "trustbook-logo.png", "<qr>", "ma-qr-chuyen-khoan.png"), images);
        assertTrue(((jakarta.mail.internet.MimeBodyPart) related.getBodyPart(0)).getContentType().startsWith("multipart/alternative"));
    }

    /** Spec P1: the invoice PDF is a real attachment next to the related part with the images. */
    @Test void invoicePdfIsAnAttachment() throws Exception {
        var message = new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new java.util.Properties()));
        var rendered = new MailTemplates.Rendered("Tiêu đề", "Xem trước", "<img src=\"cid:logo\">", "Chữ thuần");
        var pdf = new MailTemplates.Attachment("hoa-don.pdf", "application/pdf", new byte[]{'%', 'P', 'D', 'F', '-'});
        MailSender.compose(message, "a@example.test", new jakarta.mail.internet.InternetAddress("tb@example.test", "TrustBook Cloud", "UTF-8"),
            "", rendered, new byte[]{1, 2, 3}, null, pdf);
        message.saveChanges();
        var mixed = (jakarta.mail.internet.MimeMultipart) message.getContent();
        assertTrue(mixed.getContentType().startsWith("multipart/mixed"), mixed.getContentType());
        var names = new java.util.ArrayList<String>();
        for (int i = 0; i < mixed.getCount(); i++) names.add(mixed.getBodyPart(i).getFileName());
        assertTrue(names.contains("hoa-don.pdf"), names.toString());
    }
}
