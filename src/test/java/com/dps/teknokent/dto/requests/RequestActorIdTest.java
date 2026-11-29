package com.dps.teknokent.dto.requests;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.constraints.NotNull;

/**
 * The browser names nobody: the caller comes from the session, and an {@code actorId} still in a body is only kept
 * so older callers are not refused. A body that required it would be refused with 400 before the controller could
 * ignore it, so no request may.
 */
class RequestActorIdTest {

	@Test
	void noRequestBodyRequiresAnActorId() throws ClassNotFoundException {
		ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
		scanner.addIncludeFilter(new AssignableTypeFilter(Record.class));
		List<String> requiring = new ArrayList<>();
		int withActor = 0;
		for (var candidate : scanner.findCandidateComponents(RequestActorIdTest.class.getPackageName())) {
			Class<?> type = Class.forName(candidate.getBeanClassName());
			RecordComponent[] components = type.getRecordComponents();
			if (components == null) {
				continue;
			}
			for (RecordComponent component : Arrays.asList(components)) {
				if (!"actorId".equals(component.getName())) {
					continue;
				}
				withActor++;
				if (component.isAnnotationPresent(NotNull.class)) {
					requiring.add(type.getSimpleName());
				}
			}
		}
		assertThat(withActor).as("request records with an actorId were found").isPositive();
		assertThat(requiring).isEmpty();
	}

	/** A body that only ever carried the actor is one the browser no longer sends: it must be optional. */
	@Test
	void noEndpointRequiresABodyThatOnlyNamesTheActor() throws ClassNotFoundException {
		ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
		scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
		List<String> requiring = new ArrayList<>();
		for (var candidate : scanner.findCandidateComponents("com.dps.teknokent.controller")) {
			Class<?> controller = Class.forName(candidate.getBeanClassName());
			for (Method method : controller.getDeclaredMethods()) {
				for (Parameter parameter : method.getParameters()) {
					RequestBody body = parameter.getAnnotation(RequestBody.class);
					if (body != null && body.required() && onlyNamesTheActor(parameter.getType())) {
						requiring.add(controller.getSimpleName() + "." + method.getName());
					}
				}
			}
		}
		assertThat(requiring).isEmpty();
	}

	private static boolean onlyNamesTheActor(Class<?> type) {
		RecordComponent[] components = type.getRecordComponents();
		return components != null && components.length == 1 && "actorId".equals(components[0].getName());
	}
}
