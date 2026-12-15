package com.mccprogrammer.extpulse.alerts;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;

import org.springframework.mail.MailPreparationException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

@Component
class EmailAlertSender implements AlertSender {

	private static final String SIGNATURE = "\n\n-- \nExtPulse: daily stats and reviews of your extensions.";

	private final JavaMailSender mail;

	private final AlertProperties properties;

	EmailAlertSender(JavaMailSender mail, AlertProperties properties) {
		this.mail = mail;
		this.properties = properties;
	}

	@Override
	public AlertChannel channel() {
		return AlertChannel.EMAIL;
	}

	@Override
	public void send(String target, AlertMessage message) {
		if (message.html() == null) {
			SimpleMailMessage email = new SimpleMailMessage();
			email.setFrom(this.properties.mailFrom());
			email.setTo(target);
			email.setSubject(message.title());
			email.setText(message.body() + SIGNATURE);
			this.mail.send(email);
			return;
		}
		// Text and HTML of the same message (multipart/alternative): the mail
		// client shows the HTML, or the text when it can't.
		MimeMessage email = this.mail.createMimeMessage();
		try {
			MimeMessageHelper helper = new MimeMessageHelper(email, true, "UTF-8");
			helper.setFrom(this.properties.mailFrom());
			helper.setTo(target);
			helper.setSubject(message.title());
			helper.setText(message.body() + SIGNATURE, message.html());
		}
		catch (MessagingException ex) {
			throw new MailPreparationException("The email could not be put together", ex);
		}
		this.mail.send(email);
	}

}
