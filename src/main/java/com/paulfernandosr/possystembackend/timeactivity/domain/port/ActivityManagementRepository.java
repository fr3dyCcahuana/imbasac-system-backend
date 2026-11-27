package com.paulfernandosr.possystembackend.timeactivity.domain.port;

import com.paulfernandosr.possystembackend.timeactivity.domain.ActivityManagement.*;
import com.paulfernandosr.possystembackend.timeactivity.domain.TimeActivity.Actor;
import java.util.List;
import java.util.UUID;

public interface ActivityManagementRepository {
    Policy policy(Policy fallback);
    boolean policy(PolicyInput input);
    List<Participant> participants(String search, int page);
    boolean internalUser(long id);
    void enrollment(long id, boolean enabled);
    List<TeamLink> teams();
    void team(TeamInput input);
    void change(String actor, String action, String detail);
    List<Change> changes();
    List<Note> notes(Scope scope);
    void note(Actor actor, NoteInput input);
    void deleteNote(long owner, UUID id);
    boolean event(WorkflowEvent event);
    List<WorkflowEvent> events(Scope scope);
    int purge(int retentionDays);
}
