package com.paulfernandosr.possystembackend.timeactivity.application;

import com.paulfernandosr.possystembackend.timeactivity.domain.ActivityManagement.*;
import com.paulfernandosr.possystembackend.timeactivity.domain.OperationCatalog;
import com.paulfernandosr.possystembackend.timeactivity.domain.TimeActivity.*;
import com.paulfernandosr.possystembackend.timeactivity.domain.port.*;
import com.paulfernandosr.possystembackend.timeactivity.application.TimeActivityService.*;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;

public class ActivityManagementService {
    private final TimeActivityService activity;
    private final TimeActivityRepository actors;
    private final ActivityManagementRepository store;
    private final Policy defaults;
    public ActivityManagementService(TimeActivityService activity, TimeActivityRepository actors, ActivityManagementRepository store, Policy defaults) {
        this.activity=activity; this.actors=actors; this.store=store; this.defaults=defaults;
    }
    @Transactional(readOnly=true, timeout=4)
    public AdminState admin(Identity who, String search, int page) {
        require(who,"MANAGE_TIME_SETTINGS");
        if(search==null || search.length()>80 || page<0 || page>10000) bad();
        return new AdminState(store.policy(defaults),store.participants(search,page),store.teams(),store.changes());
    }
    @Transactional(timeout=4)
    public void policy(Identity who, PolicyInput input) {
        require(who,"MANAGE_TIME_SETTINGS");
        if(input==null || input.idleMinutes()<1 || input.idleMinutes()>60 || input.retentionDays()<31 || input.retentionDays()>365) bad();
        reason(input.reason());
        if(input.expectedVersion()!=store.policy(defaults).version()) throw new ResponseStatusException(HttpStatus.CONFLICT);
        if(!store.policy(input)) throw new ResponseStatusException(HttpStatus.CONFLICT);
        store.change(who.username(),"POLICY_CHANGED","idle="+input.idleMinutes()+";retention="+input.retentionDays()+";exports="+input.exportsEnabled()+"; "+input.reason().strip());
    }
    @Transactional(timeout=4)
    public void enroll(Identity who, long userId, EnrollmentInput input) {
        require(who,"MANAGE_TIME_SETTINGS");
        throw new ResponseStatusException(HttpStatus.GONE,"La captura es automática para todas las cuentas. No requiere inclusión individual.");
    }
    @Transactional(timeout=4)
    public void team(Identity who, TeamInput input) {
        require(who,"MANAGE_TIME_SETTINGS");
        throw new ResponseStatusException(HttpStatus.GONE,"El permiso de acceso al módulo permite consultar a todas las cuentas. No requiere asignación individual.");
    }
    @Transactional(readOnly=true, timeout=4)
    public List<Note> notes(Identity who, Query query) { return store.notes(activity.accessScope(who,query)); }
    @Transactional(timeout=4)
    public void note(Identity who, NoteInput input) {
        Actor actor=require(who,"VIEW_TIME_SELF");
        if(input==null || input.id()==null || actor.enrolledSince()==null || input.start()<actor.enrolledSince().toEpochMilli()
            || input.end()>System.currentTimeMillis()+5000 || input.end()<=input.start() || input.end()-input.start()>86400000
            || input.start()<System.currentTimeMillis()-30L*86400000 || input.text()==null || input.text().isBlank() || input.text().length()>240
            || input.text().chars().anyMatch(c -> Character.isISOControl(c))) bad();
        store.note(actor,new NoteInput(input.id(),input.start(),input.end(),input.text().strip()));
    }
    @Transactional(timeout=4)
    public void deleteNote(Identity who, UUID id) { store.deleteNote(require(who,"VIEW_TIME_SELF").userId(),id); }
    @Transactional(timeout=4)
    public BatchReceipt workflow(Identity who, WorkflowBatch batch) {
        Context context=activity.context(who);
        Actor actor=require(who,null);
        if(batch==null || !context.enrolled() || !Objects.equals(batch.contextId(),context.contextId())) forbidden();
        if(batch.policyVersion()!=context.policyVersion()) throw new ResponseStatusException(HttpStatus.CONFLICT);
        if(batch.events()==null || batch.events().isEmpty() || batch.events().size()>60) bad();
        int accepted=0;
        for(WorkflowInput e: batch.events()) {
            if(e==null || e.eventId()==null || e.operationId()==null || e.attemptId()==null) bad();
            var op=OperationCatalog.kind(e.kind()).orElseThrow(()->new ResponseStatusException(HttpStatus.BAD_REQUEST));
            if(e.phase()==null || !Set.of("SENT","RECEIVED","UNKNOWN","REJECTED").contains(e.phase()) || !who.permissions().contains(TimeActivityService.modulePermission(op.module()))
                || e.time()<Math.max(System.currentTimeMillis()-3600000,actor.enrolledSince().toEpochMilli())
                || e.time()>System.currentTimeMillis()+5000 || e.preparationMs()<0 || e.preparationMs()>3600000 || e.waitMs()<0 || e.waitMs()>3600000) bad();
            if(store.event(new WorkflowEvent(e.eventId(),e.operationId(),e.attemptId(),actor.userId(),actor.username(),actor.role(),op.module(),op.kind(),e.phase(),e.time(),e.preparationMs(),e.waitMs(),null,"BROWSER"))) accepted++;
        }
        return new BatchReceipt(accepted,batch.events().size()-accepted);
    }
    @Transactional(readOnly=true, timeout=5)
    public WorkflowPage workflows(Identity who, Query query) {
        Scope scope=activity.accessScope(who,query);
        var allowed=OperationCatalog.ENTRIES.stream()
            .filter(e->scope.module()==null || scope.module().equals(e.module())).map(OperationCatalog.Entry::kind).toList();
        var all=scope.subjects().isEmpty()?List.<WorkflowEvent>of():store.events(scope).stream().filter(e->allowed.contains(e.kind())).toList();
        if(all.size()>10000) throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY);
        long confirmed=all.stream().filter(e->e.source().equals("SERVER")&&e.phase().equals("CONFIRMED"))
            .map(e->e.kind()+"/"+e.reference()).distinct().count();
        return new WorkflowPage(all, false, confirmed, allowed);
    }
    @Transactional(readOnly=true, timeout=5)
    public String export(Identity who, Query query) {
        require(who,"EXPORT_TIME_ACTIVITY");
        if(!store.policy(defaults).exportsEnabled()) forbidden();
        var summary=activity.summary(who,query);
        StringBuilder csv=new StringBuilder("\uFEFFFecha Lima,Usuario,Rol,Módulo,Interacción reciente ms,Sin interacción ms,Sin señal ms\r\n");
        for(Row row:summary.rows()) csv.append(cell(query.date().toString())).append(',').append(cell(row.username())).append(',').append(cell(row.role())).append(',')
            .append(cell(row.module())).append(',').append(row.recentMs()).append(',').append(row.quietMs()).append(',').append(row.unclassifiedMs()).append("\r\n");
        return csv.toString();
    }
    @Transactional(timeout=5)
    public int purge(Identity who, String reason) {
        require(who,"MANAGE_TIME_SETTINGS"); reason(reason);
        int count=store.purge(store.policy(defaults).retentionDays());
        store.change(who.username(),"RETENTION_APPLIED","deleted="+count+"; "+reason.strip()); return count;
    }
    private Actor require(Identity who,String permission) {
        Actor actor=actors.actor(who.username()).orElseThrow(()->new ResponseStatusException(HttpStatus.FORBIDDEN));
        if(!Set.of("ADMINISTRATOR","CASHIER","WHOLESALER","WAREHOUSE","CLIENTE").contains(actor.role()) || (permission!=null&&!who.permissions().contains(permission))) forbidden();
        return actor;
    }
    private static String cell(String value) {
        if(value.stripLeading().matches("^[=+@\\-].*")) value="'"+value;
        return "\""+value.replace("\"","\"\"")+"\"";
    }
    private static void reason(String reason) { if(reason==null || reason.strip().length()<10 || reason.length()>300 || reason.chars().anyMatch(Character::isISOControl)) bad(); }
    private static void bad() { throw new ResponseStatusException(HttpStatus.BAD_REQUEST); }
    private static void forbidden() { throw new ResponseStatusException(HttpStatus.FORBIDDEN); }
}
