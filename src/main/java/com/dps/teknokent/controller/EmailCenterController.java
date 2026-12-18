package com.dps.teknokent.controller;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.dps.teknokent.service.MailUnsubscribeService;

import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/email-center")
@RequiredArgsConstructor
@Tag(name = "E-mail")
public class EmailCenterController {

	private final MailUnsubscribeService unsubscribeService;

	/**
	 * Signed out (SecurityConfig): the token from the mail's link is the proof. Only POST, as RFC 8058 asks, so a mail
	 * scanner that opens the link changes nothing. A mail client's one-click request carries the token in the query
	 * and {@code List-Unsubscribe=One-Click} in a form body, which is not needed here.
	 */
	@PostMapping("/unsubscribe")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void unsubscribe(@RequestParam(required = false) @Nullable String token) {
		unsubscribeService.unsubscribe(token);
	}
}
