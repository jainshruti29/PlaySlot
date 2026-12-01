package com.playslot.identity.infrastructure.mail;

import java.time.Duration;
import com.playslot.identity.application.port.in.AccountRecovery.Purpose;
import com.playslot.identity.application.port.out.RecoveryMail;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

@Component
class SmtpRecoveryMail implements RecoveryMail {
    private final JavaMailSender sender;
    private final String from;

    SmtpRecoveryMail(JavaMailSender sender, @Value("${playslot.mail.from}") String from) {
        this.sender = sender;
        this.from = from;
    }

    @Override
    public void send(Purpose purpose, String email, String token, Duration lifetime) {
        var message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(email);
        message.setSubject(purpose == Purpose.RESET_PASSWORD ? "PlaySlot password reset" : "PlaySlot email verification");
        message.setText("PlaySlot code: " + token + "\n\nThis code expires in " + lifetime.toMinutes()
            + " minutes and can be used once. If you did not request it, ignore this email.");
        sender.send(message);
    }
}
