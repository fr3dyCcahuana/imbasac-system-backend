package com.paulfernandosr.possystembackend.timeactivity.infrastructure;

import com.paulfernandosr.possystembackend.timeactivity.domain.ActivityManagement.*;
import com.paulfernandosr.possystembackend.timeactivity.domain.TimeActivity.Actor;
import com.paulfernandosr.possystembackend.timeactivity.domain.port.ActivityManagementRepository;
import org.springframework.jdbc.core.simple.JdbcClient;
import java.sql.Types;
import java.util.*;

public class ActivityManagementStore implements ActivityManagementRepository {
    private final JdbcClient jdbc;
    public ActivityManagementStore(JdbcClient jdbc) { this.jdbc=jdbc; }
    public Policy policy(Policy fallback) {
        return jdbc.sql("SELECT idle_minutes,version,retention_days,exports_enabled FROM time_activity_policy WHERE id=1")
            .query((r,n)->new Policy(r.getInt(1),r.getInt(2),r.getInt(3),r.getBoolean(4))).optional().orElse(fallback);
    }
    public boolean policy(PolicyInput input) {
        return jdbc.sql("""
            INSERT INTO time_activity_policy(id,idle_minutes,version,retention_days,exports_enabled)
            VALUES(1,:idle,:version+1,:retention,:exports) ON CONFLICT(id) DO UPDATE
            SET idle_minutes=:idle, version=time_activity_policy.version+1,retention_days=:retention,exports_enabled=:exports
            WHERE time_activity_policy.version=:version
            """).param("idle",input.idleMinutes()).param("version",input.expectedVersion()).param("retention",input.retentionDays()).param("exports",input.exportsEnabled()).update()==1;
    }
    public List<Participant> participants(String search,int page) {
        return jdbc.sql("""
            SELECT u.id,u.username,r.name::text role,u.enabled,COALESCE(e.enabled,false) enrolled,e.enabled_since
            FROM users u JOIN roles r ON r.id=u.role_id LEFT JOIN time_activity_enrollment e ON e.user_id=u.id
            WHERE r.name::text IN ('ADMINISTRATOR','CASHIER','WHOLESALER','WAREHOUSE','CLIENTE') AND strpos(lower(u.username),lower(:search))>0
            ORDER BY u.username,u.id LIMIT 50 OFFSET :offset
            """).param("search",search).param("offset",page*50).query((r,n)->new Participant(r.getLong(1),r.getString(2),r.getString(3),r.getBoolean(4),r.getBoolean(5),r.getTimestamp(6)==null?null:r.getTimestamp(6).toInstant())).list();
    }
    public boolean internalUser(long id) {
        return jdbc.sql("SELECT EXISTS(SELECT 1 FROM users u JOIN roles r ON r.id=u.role_id WHERE u.id=:id AND r.name::text IN ('ADMINISTRATOR','CASHIER','WHOLESALER','WAREHOUSE'))")
            .param("id",id).query(Boolean.class).single();
    }
    public void enrollment(long id,boolean enabled) {
        // Serialize changes to this account, including the first enrollment, without locking ERP rows.
        jdbc.sql("SELECT pg_advisory_xact_lock(74192,hashtext(:id))").param("id",String.valueOf(id)).query((r,n)->0).single();
        if(enabled) {
            jdbc.sql("""
                INSERT INTO time_activity_enrollment(user_id,enabled,enabled_since) VALUES(:id,true,clock_timestamp())
                ON CONFLICT(user_id) DO UPDATE SET enabled=true,enabled_since=clock_timestamp(),disabled_at=NULL
                WHERE NOT time_activity_enrollment.enabled
                """).param("id",id).update();
            jdbc.sql("""
                INSERT INTO time_activity_enrollment_period(user_id,started_at)
                SELECT user_id,enabled_since FROM time_activity_enrollment WHERE user_id=:id
                ON CONFLICT(user_id) WHERE ended_at IS NULL DO NOTHING
                """).param("id",id).update();
        } else {
            jdbc.sql("UPDATE time_activity_enrollment SET enabled=false,disabled_at=clock_timestamp() WHERE user_id=:id AND enabled").param("id",id).update();
            jdbc.sql("UPDATE time_activity_enrollment_period SET ended_at=(SELECT disabled_at FROM time_activity_enrollment WHERE user_id=:id) WHERE user_id=:id AND ended_at IS NULL").param("id",id).update();
        }
    }
    public List<TeamLink> teams() {
        return jdbc.sql("SELECT s.viewer_user_id,v.username,s.member_user_id,m.username FROM time_activity_team_scope s JOIN users v ON v.id=s.viewer_user_id JOIN users m ON m.id=s.member_user_id ORDER BY v.username,m.username LIMIT 2501")
            .query((r,n)->new TeamLink(r.getLong(1),r.getString(2),r.getLong(3),r.getString(4))).list();
    }
    public void team(TeamInput input) {
        jdbc.sql("SELECT pg_advisory_xact_lock(74193,hashtext(:id))").param("id",String.valueOf(input.viewerId())).query((r,n)->0).single();
        if(input.enabled()) {
            int count=jdbc.sql("SELECT count(*) FROM time_activity_team_scope WHERE viewer_user_id=:id").param("id",input.viewerId()).query(Integer.class).single();
            boolean exists=jdbc.sql("SELECT EXISTS(SELECT 1 FROM time_activity_team_scope WHERE viewer_user_id=:viewer AND member_user_id=:member)").param("viewer",input.viewerId()).param("member",input.memberId()).query(Boolean.class).single();
            if(count>=50 && !exists) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY);
            jdbc.sql("INSERT INTO time_activity_team_scope(viewer_user_id,member_user_id) VALUES(:viewer,:member) ON CONFLICT DO NOTHING").param("viewer",input.viewerId()).param("member",input.memberId()).update();
        } else jdbc.sql("DELETE FROM time_activity_team_scope WHERE viewer_user_id=:viewer AND member_user_id=:member").param("viewer",input.viewerId()).param("member",input.memberId()).update();
    }
    public void change(String actor,String action,String detail) {
        jdbc.sql("INSERT INTO time_activity_change(actor,action,detail) VALUES(:actor,:action,:detail)").param("actor",actor).param("action",action).param("detail",detail).update();
    }
    public List<Change> changes() {
        return jdbc.sql("SELECT id,actor,action,detail,occurred_at FROM time_activity_change ORDER BY id DESC LIMIT 100")
            .query((r,n)->new Change(r.getLong(1),r.getString(2),r.getString(3),r.getString(4),r.getTimestamp(5).toInstant())).list();
    }
    public List<Note> notes(Scope scope) {
        if(scope.subjects().isEmpty()) return List.of();
        return jdbc.sql("SELECT id,user_id,username,start_ms,end_ms,text FROM time_activity_note WHERE user_id IN (:users) AND start_ms<:until AND end_ms>:from ORDER BY start_ms LIMIT 1001")
            .param("users",scope.subjects()).param("until",scope.until()).param("from",scope.from())
            .query((r,n)->new Note(r.getObject(1,UUID.class),r.getLong(2),r.getString(3),r.getLong(4),r.getLong(5),r.getString(6))).list();
    }
    public void note(Actor actor,NoteInput input) {
        int changed=jdbc.sql("""
            INSERT INTO time_activity_note(id,user_id,username,start_ms,end_ms,text) VALUES(:id,:user,:name,:start,:end,:text)
            ON CONFLICT(id) DO UPDATE SET start_ms=:start,end_ms=:end,text=:text WHERE time_activity_note.user_id=:user
            """).param("id",input.id()).param("user",actor.userId()).param("name",actor.username()).param("start",input.start()).param("end",input.end()).param("text",input.text()).update();
        if(changed!=1) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN);
    }
    public void deleteNote(long owner,UUID id) { jdbc.sql("DELETE FROM time_activity_note WHERE id=:id AND user_id=:owner").param("id",id).param("owner",owner).update(); }
    public boolean event(WorkflowEvent e) {
        int changed=jdbc.sql("""
            INSERT INTO time_activity_operation_event(event_id,operation_id,attempt_id,user_id,username,role,module,kind,phase,time_ms,preparation_ms,wait_ms,reference,source)
            VALUES(:id,:op,:attempt,:user,:name,:role,:module,:kind,:phase,:time,:prep,:wait,:ref,:source) ON CONFLICT(event_id) DO NOTHING
            """).param("id",e.eventId()).param("op",e.operationId()).param("attempt",e.attemptId(),Types.OTHER).param("user",e.userId()).param("name",e.username()).param("role",e.role())
            .param("module",e.module()).param("kind",e.kind()).param("phase",e.phase()).param("time",e.time()).param("prep",e.preparationMs()).param("wait",e.waitMs()).param("ref",e.reference(),Types.VARCHAR).param("source",e.source()).update();
        if(changed==0) {
            boolean same=jdbc.sql("SELECT EXISTS(SELECT 1 FROM time_activity_operation_event WHERE event_id=:id AND user_id=:user AND operation_id=:op AND attempt_id IS NOT DISTINCT FROM :attempt AND kind=:kind AND phase=:phase AND time_ms=:time AND preparation_ms=:prep AND wait_ms=:wait AND source=:source)")
                .param("id",e.eventId()).param("user",e.userId()).param("op",e.operationId()).param("attempt",e.attemptId(),Types.OTHER).param("kind",e.kind()).param("phase",e.phase()).param("time",e.time()).param("prep",e.preparationMs()).param("wait",e.waitMs()).param("source",e.source()).query(Boolean.class).single();
            if(!same) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT);
        }
        return changed==1;
    }
    public List<WorkflowEvent> events(Scope scope) {
        return jdbc.sql("""
            SELECT * FROM time_activity_operation_event WHERE user_id IN (:users) AND time_ms>=:from AND time_ms<:until
            AND (:module IS NULL OR module=:module) AND (:role IS NULL OR role=:role)
            ORDER BY time_ms DESC,event_id LIMIT 10001
            """).param("users",scope.subjects()).param("from",scope.from()).param("until",scope.until()).param("module",scope.module(),Types.VARCHAR).param("role",scope.role(),Types.VARCHAR)
            .query((r,n)->new WorkflowEvent(r.getObject("event_id",UUID.class),r.getObject("operation_id",UUID.class),r.getObject("attempt_id",UUID.class),r.getLong("user_id"),r.getString("username"),r.getString("role"),r.getString("module"),r.getString("kind"),r.getString("phase"),r.getLong("time_ms"),r.getLong("preparation_ms"),r.getLong("wait_ms"),r.getString("reference"),r.getString("source"))).list();
    }
    public int purge(int retentionDays) {
        long cutoff=System.currentTimeMillis()-retentionDays*86400000L;
        int deleted=0;
        for(String[] target:List.of(new String[]{"time_activity_observation","event_id","end_ms"},new String[]{"time_activity_operation_event","event_id","time_ms"},new String[]{"time_activity_note","id","end_ms"})) {
            deleted+=jdbc.sql("DELETE FROM "+target[0]+" WHERE "+target[1]+" IN (SELECT "+target[1]+" FROM "+target[0]+" WHERE "+target[2]+"<:cutoff ORDER BY "+target[2]+" LIMIT 5000)").param("cutoff",cutoff).update();
        }
        // Administrative history and enrollment periods are deliberately retained for accountability.
        return deleted;
    }
}
