package com.mccprogrammer.extpulse.alerts;

/**
 * An alert as it is sent: a one-line title (the email subject), a short plain-text body
 * and, for email only, an optional HTML version of the body.
 */
record AlertMessage(String title, String body, String html) {

	AlertMessage(String title, String body) {
		this(title, body, null);
	}

}
