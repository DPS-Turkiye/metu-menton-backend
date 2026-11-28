package com.dps.teknokent.service;

import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import com.dps.teknokent.dto.requests.MeetingNoteDocumentMessage;
import com.dps.teknokent.dto.responses.MeetingNoteDocumentResponse;
import com.dps.teknokent.dto.responses.MeetingRoomEvent;
import com.dps.teknokent.exception.ResourceNotFoundException;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class MeetingNoteDocumentService {

	private final MeetingRoomAccessService meetingRoomAccessService;
	private final DomainLookupService domainLookupService;
	private final MeetingNoteDocumentStore documentStore;
	private final MeetingRealtimePublisher realtimePublisher;

	/**
	 * The collaborative note's stored state, and whether this reader should seed it from the last snapshot.
	 */
	public MeetingNoteDocumentResponse findDocument(UUID meetingId, @Nullable UUID organizationId, UUID callerId) {
		// The caller may leave the startup out; they must still be in the meeting.
		UUID scope = organizationId != null
				? organizationId
				: domainLookupService.requireMeeting(meetingId).getOrganization().getId();
		if (!meetingRoomAccessService.isMeetingVisibleTo(meetingId, scope, callerId)) {
			throw new ResourceNotFoundException("Meeting not found: " + meetingId);
		}

		Optional<String> state = documentStore.findState(meetingId);
		boolean seedFromSnapshot = state.isEmpty() && documentStore.claimSeed(meetingId);
		return new MeetingNoteDocumentResponse(state.orElse(null), seedFromSnapshot);
	}

	public void applyUpdate(UUID meetingId, MeetingNoteDocumentMessage message) {
		if (message.fullState()) {
			documentStore.saveState(meetingId, message.update());
			return;
		}
		realtimePublisher.publish(meetingId, MeetingRoomEvent.documentUpdated(message.update()));
	}
}
