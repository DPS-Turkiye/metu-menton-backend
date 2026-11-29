package com.dps.teknokent.dto.requests;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;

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
}
