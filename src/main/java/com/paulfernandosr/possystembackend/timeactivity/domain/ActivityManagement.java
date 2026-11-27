package com.paulfernandosr.possystembackend.timeactivity.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Module-owned data. No form contents or authentication credentials are accepted. */
public final class ActivityManagement {
    private ActivityManagement() {}
    public record Policy(int idleMinutes, int version, int retentionDays, boolean exportsEnabled) {}
    public record PolicyInput(int idleMinutes, int retentionDays, boolean exportsEnabled, int expectedVersion, String reason) {}
    public record Participant(long userId, String username, String role, boolean enabled, boolean enrolled, Instant since) {}
    public record EnrollmentInput(boolean enabled, String reason) {}
    public record TeamLink(long viewerId, String viewer, long memberId, String member) {}
    public record TeamInput(long viewerId, long memberId, boolean enabled, String reason) {}
    public record Change(long id, String actor, String action, String detail, Instant time) {}
    public record Note(UUID id, long userId, String username, long start, long end, String text) {}
    public record NoteInput(UUID id, long start, long end, String text) {}
    public record Scope(List<Long> subjects, long from, long until, String module, String role) {}
    public record WorkflowInput(UUID eventId, UUID operationId, UUID attemptId, String kind, String phase,
                                long time, long preparationMs, long waitMs) {}
    public record WorkflowBatch(String contextId, int policyVersion, List<WorkflowInput> events) {}
    public record WorkflowEvent(UUID eventId, UUID operationId, UUID attemptId, long userId, String username,
                                String role, String module, String kind, String phase, long time,
                                long preparationMs, long waitMs, String reference, String source) {}
    public record WorkflowPage(List<WorkflowEvent> events, boolean truncated, long confirmed, List<String> coveredKinds) {}
    public record AdminState(Policy policy, List<Participant> participants, List<TeamLink> teams, List<Change> changes) {}
}
