package com.playslot.notification.infrastructure;

import com.playslot.notification.application.port.out.NotificationChannel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

@Component
class SmtpNotificationChannel implements NotificationChannel {
    private final JavaMailSender mail;
    private final String from;

    SmtpNotificationChannel(JavaMailSender mail, @Value("${playslot.mail.from}") String from) {
        this.mail = mail;
        this.from = from;
    }

    @Override
    public Channel channel() {
        return Channel.EMAIL;
    }

    @Override
    public void send(Message message) {
        var email = new SimpleMailMessage();
        email.setFrom(from);
        email.setTo(message.destination());
        email.setSubject(message.subject());
        email.setText(message.body());
        try {
            mail.send(email);
        } catch (MailException failure) {
            throw new Unavailable();
        }
    }
}
