package com.rfiportal.notify;

import jakarta.mail.internet.MimeMessage;
import java.io.InputStream;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

/** Test double: records every message instead of talking to SMTP; can be told to fail all or some recipients. */
public class RecordingMailSender implements JavaMailSender {

    private final List<SimpleMailMessage> sent = new CopyOnWriteArrayList<>();
    private final Set<String> failingRecipients = ConcurrentHashMap.newKeySet();
    private volatile boolean down;

    public void reset() {
        sent.clear();
        failingRecipients.clear();
        down = false;
    }

    public void setDown(boolean down) { this.down = down; }

    public void failFor(String recipient) { failingRecipients.add(recipient); }

    public List<SimpleMailMessage> sent() { return List.copyOf(sent); }

    public List<String> recipients() {
        return sent.stream().flatMap(m -> java.util.Arrays.stream(m.getTo())).toList();
    }

    public List<SimpleMailMessage> sentTo(String recipient) {
        return sent.stream().filter(m -> m.getTo() != null && List.of(m.getTo()).contains(recipient)).toList();
    }

    @Override
    public void send(SimpleMailMessage message) throws MailException {
        if (down) {
            throw new MailSendException("SMTP down (test)");
        }
        for (String to : message.getTo()) {
            if (failingRecipients.contains(to)) {
                throw new MailSendException("recipient rejected: " + to);
            }
        }
        sent.add(message);
    }

    @Override
    public void send(SimpleMailMessage... messages) throws MailException {
        for (SimpleMailMessage m : messages) {
            send(m);
        }
    }

    @Override
    public MimeMessage createMimeMessage() { throw new UnsupportedOperationException(); }

    @Override
    public MimeMessage createMimeMessage(InputStream contentStream) { throw new UnsupportedOperationException(); }

    @Override
    public void send(MimeMessage mimeMessage) { throw new UnsupportedOperationException(); }

    @Override
    public void send(MimeMessage... mimeMessages) { throw new UnsupportedOperationException(); }
}
