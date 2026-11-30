package com.dps.teknokent.domain;

/** How the e-mail of an intern's last team announcement went. */
public enum IskurAnnouncementMail {
	/** None was sent: mail was off, the address is a test one, or a team change's bell message told them. */
	NONE,
	/** Waiting to be sent, or to be tried again. */
	WAITING,
	/** The mail server took it; a bounce reported later is not seen here. */
	SENT,
	/** Given up on after every retry, or dropped because the intern was moved before it went. */
	FAILED
}
