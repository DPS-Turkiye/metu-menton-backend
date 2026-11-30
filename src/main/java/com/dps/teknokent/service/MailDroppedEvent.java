package com.dps.teknokent.service;

import java.util.UUID;

/** An e-mail in the outbox failed every attempt and is given up on; published outside any transaction. */
public record MailDroppedEvent(UUID mailId) {
}
