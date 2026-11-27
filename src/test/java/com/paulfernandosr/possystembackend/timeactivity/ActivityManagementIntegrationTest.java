package com.paulfernandosr.possystembackend.timeactivity;

import com.paulfernandosr.possystembackend.timeactivity.application.*;
import com.paulfernandosr.possystembackend.timeactivity.application.TimeActivityService.*;
import com.paulfernandosr.possystembackend.timeactivity.domain.ActivityManagement.*;
import com.paulfernandosr.possystembackend.timeactivity.domain.TimeActivity.*;
import com.paulfernandosr.possystembackend.timeactivity.infrastructure.*;
import com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.output.PostgresAccountsReceivablePaymentRepository;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="TIME_ACTIVITY_TEST_JDBC_URL",matches="jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/time_activity_test")
class ActivityManagementIntegrationTest {
    JdbcTemplate admin,jdbc;
    JdbcClient client;
    DataSourceTransactionManager manager;
    TransactionTemplate tx;
    ActivityManagementStore store;
    TimeActivityService activity;
    ActivityManagementService service;
    String schema;
    static final Policy POLICY=new Policy(10,1,90,false);
    final Identity ana=new Identity("ana","ana-session",Set.of("VIEW_TIME_SELF","MANAGE_SALES","MANAGE_SALES_LIST","EXPORT_TIME_ACTIVITY"));
    final Identity boss=new Identity("gestor","boss-session",Set.of("VIEW_TIME_SELF","VIEW_TIME_TEAM","MANAGE_TIME_SETTINGS","EXPORT_TIME_ACTIVITY","MANAGE_SALES_LIST"));
    @BeforeEach void setup() throws Exception {
        String url=System.getenv("TIME_ACTIVITY_TEST_JDBC_URL"),password=System.getenv("TIME_ACTIVITY_TEST_PASSWORD");
        admin=new JdbcTemplate(new DriverManagerDataSource(url,"postgres",password));
        schema="activity_complete_"+UUID.randomUUID().toString().replace("-","");admin.execute("CREATE SCHEMA "+schema);
        var data=new DriverManagerDataSource(url+"?currentSchema="+schema,"postgres",password);
        jdbc=new JdbcTemplate(data);client=JdbcClient.create(data);manager=new DataSourceTransactionManager(data);tx=new TransactionTemplate(manager);
        jdbc.execute("CREATE TABLE roles(id BIGINT PRIMARY KEY,name TEXT); CREATE TABLE users(id BIGINT PRIMARY KEY,username TEXT,role_id BIGINT,enabled BOOLEAN); CREATE TABLE permissions(id BIGSERIAL PRIMARY KEY,name TEXT,domain TEXT,description TEXT)");
        jdbc.execute("INSERT INTO roles VALUES(1,'CASHIER'),(2,'ADMINISTRATOR'),(3,'CLIENTE'); INSERT INTO users VALUES(1,'ana',1,true),(2,'bea',1,true),(3,'gestor',2,true),(4,'externo',3,true)");
        migrate("20261118_time_activity_pilot.sql");migrate("20261118_time_activity_complete.sql");
        store=new ActivityManagementStore(client);var actors=new TimeActivityStore(client);activity=new TimeActivityService(actors,10,1,false);
        activity.usePolicy(()->store.policy(POLICY));service=new ActivityManagementService(activity,actors,store,POLICY);
    }
    void migrate(String name) throws Exception { jdbc.execute(new String(new ClassPathResource("db/scripts/"+name).getInputStream().readAllBytes(),StandardCharsets.UTF_8)); }
    @AfterEach void cleanup() { if(schema!=null && schema.matches("activity_complete_[a-f0-9]{32}")) admin.execute("DROP SCHEMA "+schema+" CASCADE"); }
    Query today(String scope,Long id) { return new Query(LocalDate.now(ZoneId.of("America/Lima")),scope,id,null,null); }
    void enroll(long id,boolean enabled) { tx.executeWithoutResult(s->store.enrollment(id,enabled)); }
    void seedAna() { jdbc.execute("INSERT INTO time_activity_enrollment(user_id,enabled_since) VALUES(1,clock_timestamp()-interval '1 day'); INSERT INTO time_activity_enrollment_period(user_id,started_at) VALUES(1,clock_timestamp()-interval '1 day')"); }
    @Test void migrationsRepeatWithoutEnrollingUsersOrGrantingRoles() throws Exception {
        migrate("20261118_time_activity_pilot.sql");migrate("20261118_time_activity_complete.sql");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM permissions",Integer.class)).isEqualTo(4);
        assertThat(store.participants("",0)).hasSize(4).noneMatch(Participant::enrolled);
        assertThatThrownBy(()->service.enroll(boss,4,new EnrollmentInput(true,"La configuración individual está retirada"))).isInstanceOf(ResponseStatusException.class);
        assertThat(store.teams()).isEmpty();
    }
    @Test void enrollmentPeriodsSurviveStopAndRestartWithoutCreatingDuplicateOpenPeriods() {
        enroll(1,true);enroll(1,true);enroll(1,false);enroll(1,true);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM time_activity_enrollment_period WHERE user_id=1",Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM time_activity_enrollment_period WHERE ended_at IS NULL",Integer.class)).isEqualTo(1);
        assertThat(activity.context(ana).enrolled()).isTrue();
        assertThat(store.changes()).isEmpty();
    }
    @Test void policyUsesOptimisticVersionAndCaptureKeepsTheOriginalThreshold() {
        seedAna();long end=System.currentTimeMillis()-1000;
        var observation=new Observation(UUID.randomUUID(),"/sales",end-2000,end,null);
        tx.executeWithoutResult(s->activity.ingest(ana,new Batch(activity.context(ana).contextId(),1,List.of(observation))));
        tx.executeWithoutResult(s->service.policy(boss,new PolicyInput(15,31,true,1,"Revisar política con el equipo")));
        assertThat(activity.context(ana).policyVersion()).isEqualTo(2);
        assertThat(activity.context(ana).idleMinutes()).isEqualTo(15);
        assertThat(jdbc.queryForObject("SELECT idle_minutes FROM time_activity_observation",Integer.class)).isEqualTo(10);
        assertThatThrownBy(()->tx.executeWithoutResult(s->service.policy(boss,new PolicyInput(5,90,false,1,"Intento con versión anterior")))).isInstanceOf(ResponseStatusException.class);
        assertThat(store.changes()).hasSize(1);
    }
    @Test void globalReportingKeepsExportPermissionAndFormulaEscaping() {
        seedAna();
        assertThat(service.workflows(boss,today("team",1L)).events()).isEmpty();
        assertThatThrownBy(()->service.export(ana,today("self",null))).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.team(boss,new TeamInput(3,1,true,"Ya no requiere asignación individual"))).isInstanceOf(ResponseStatusException.class);
        assertThat(service.workflows(boss,today("team",null)).events()).isEmpty();
        assertThat(service.workflows(ana,today("team",2L)).events()).isEmpty();
        tx.executeWithoutResult(s->service.policy(boss,new PolicyInput(10,90,true,1,"Permitir exportaciones del piloto")));
        jdbc.execute("UPDATE users SET username='=SUM(1)' WHERE id=1");
        long end=System.currentTimeMillis()-1000;
        new TimeActivityStore(client).save(new Actor(1,"=SUM(1)","CASHIER",Instant.EPOCH),new Observation(UUID.randomUUID(),"/sales",end-2000,end,null),10,1);
        String csv=service.export(boss,today("team",null));assertThat(csv).contains("\"'=SUM(1)\"");
    }
    @Test void aNoteCannotOverwriteAnotherPersonOrAlterObservedTimes() {
        seedAna();long now=System.currentTimeMillis()-1000;UUID id=UUID.randomUUID();
        tx.executeWithoutResult(s->service.note(ana,new NoteInput(id,now-60000,now,"Atención presencial")));
        enroll(2,true);
        var other=new Identity("bea","bea-session",Set.of("VIEW_TIME_SELF"));
        assertThatThrownBy(()->tx.executeWithoutResult(s->service.note(other,new NoteInput(id,System.currentTimeMillis()+1000,System.currentTimeMillis()+2000,"Otro texto"))))
            .isInstanceOf(ResponseStatusException.class);
        service.deleteNote(other,id);
        assertThat(service.notes(ana,today("self",null))).extracting(Note::text).containsExactly("Atención presencial");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM time_activity_observation",Integer.class)).isZero();
    }
    @Test void browserCannotConfirmAResultOrReplayAnotherSessionsContext() {
        seedAna();long now=System.currentTimeMillis();UUID op=UUID.randomUUID(),attempt=UUID.randomUUID();
        var context=activity.context(ana);
        var forged=new WorkflowInput(UUID.randomUUID(),op,attempt,"SALE","CONFIRMED",now,0,0);
        assertThatThrownBy(()->tx.executeWithoutResult(s->service.workflow(ana,new WorkflowBatch(context.contextId(),1,List.of(forged))))).isInstanceOf(ResponseStatusException.class);
        var valid=new WorkflowInput(UUID.randomUUID(),op,attempt,"SALE","UNKNOWN",now,3000,100);
        assertThatThrownBy(()->service.workflow(new Identity("ana","new-session",ana.permissions()),new WorkflowBatch(context.contextId(),1,List.of(valid)))).isInstanceOf(ResponseStatusException.class);
        assertThat(service.workflow(ana,new WorkflowBatch(context.contextId(),1,List.of(valid)))).isEqualTo(new BatchReceipt(1,0));
        assertThat(service.workflow(ana,new WorkflowBatch(context.contextId(),1,List.of(valid)))).isEqualTo(new BatchReceipt(0,1));
        var conflicting=new WorkflowInput(valid.eventId(),op,attempt,"SALE","SENT",now,3000,100);
        assertThatThrownBy(()->service.workflow(ana,new WorkflowBatch(context.contextId(),1,List.of(conflicting)))).isInstanceOf(ResponseStatusException.class);
    }
    @Test void twoConfirmedAttemptsForOneSaleCountOnceAndModuleReadersSeeTheirMetadata() {
        seedAna();long now=System.currentTimeMillis();UUID op=UUID.randomUUID();
        for(int i=0;i<2;i++) store.event(new WorkflowEvent(UUID.randomUUID(),op,UUID.randomUUID(),1,"ana","CASHIER","/sales","SALE","CONFIRMED",now,0,200,"123","SERVER"));
        var page=service.workflows(ana,today("self",null));assertThat(page.events()).hasSize(2);assertThat(page.confirmed()).isEqualTo(1);
        var noHistory=new Identity("ana","session",Set.of("VIEW_TIME_SELF"));
        assertThat(service.workflows(noHistory,today("self",null)).events()).hasSize(2);
    }
    @Test void retentionDeletesOnlyOldMeasurementDataAndKeepsAdministrativeHistoryAndBusinessRows() {
        long old=System.currentTimeMillis()-100L*86400000;
        store.event(new WorkflowEvent(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),1,"ana","CASHIER","/sales","SALE","CONFIRMED",old,0,200,"123","SERVER"));
        jdbc.execute("CREATE TABLE sale_sentinel(id BIGINT); INSERT INTO sale_sentinel VALUES(1)");
        int deleted=tx.execute(s->service.purge(boss,"Aplicar retención configurada"));
        assertThat(deleted).isEqualTo(1);assertThat(store.changes()).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sale_sentinel",Integer.class)).isEqualTo(1);
    }
    @Test void paymentsReturnTheActualUniqueMovementIdWithoutChangingTheAmountOrTransaction() {
        jdbc.execute("CREATE TABLE accounts_receivable_payment(id BIGSERIAL PRIMARY KEY,ar_id BIGINT,amount NUMERIC,method TEXT,paid_at TIMESTAMP,note TEXT)");
        var payments=new PostgresAccountsReceivablePaymentRepository(client);
        Long first=tx.execute(s->payments.insert(12L,new java.math.BigDecimal("10.00"),"CASH",LocalDateTime.now(),null));
        Long second=tx.execute(s->payments.insert(12L,new java.math.BigDecimal("20.00"),"CASH",LocalDateTime.now(),null));
        assertThat(first).isNotNull().isNotEqualTo(second);
        assertThat(jdbc.queryForObject("SELECT sum(amount) FROM accounts_receivable_payment",java.math.BigDecimal.class)).isEqualByComparingTo("30");
        assertThatThrownBy(()->tx.executeWithoutResult(s->{ payments.insert(12L,java.math.BigDecimal.ONE,"CASH",LocalDateTime.now(),null);throw new IllegalStateException(); })).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM accounts_receivable_payment",Integer.class)).isEqualTo(2);
    }
    @Test void boundedPilotLoadConsolidatesFiftyUsersWithoutDoubleCountingTabs() {
        long end=System.currentTimeMillis()-1000,start=end-30000;
        jdbc.update("INSERT INTO users SELECT i,concat('staff',i),1,true FROM generate_series(10,59) i");
        jdbc.execute("INSERT INTO time_activity_team_scope SELECT 3,i FROM generate_series(10,59) i");
        jdbc.update("""
            INSERT INTO time_activity_observation(event_id,user_id,username,role,module,start_ms,end_ms,interaction_ms,idle_minutes,policy_version)
            SELECT md5(i::text||'-'||tab)::uuid,i,concat('staff',i),'CASHIER','/sales',?,?,?,10,1
            FROM generate_series(10,59) i CROSS JOIN generate_series(1,20) tab
            """,start,end,start);
        long before=System.nanoTime();var summary=activity.summary(boss,today("team",null));
        long elapsed=(System.nanoTime()-before)/1000000;
        assertThat(summary.rows()).hasSize(50).allSatisfy(row->assertThat(row.recentMs()).isEqualTo(30000));
        assertThat(elapsed).isLessThan(5000);System.out.println("Activity isolated load: 50 users, 1000 overlapping observations; report ms="+elapsed);
    }
    @Test void reportingPermissionDoesNotAuthorizeAdministrationEvenForExternalAccounts() {
        assertThatThrownBy(()->service.admin(ana,"",0)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.enroll(ana,2,new EnrollmentInput(true,"Intento sin permiso de gestión"))).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.admin(new Identity("externo","session",Set.of("VIEW_TIME_SELF")),"",0)).isInstanceOf(ResponseStatusException.class);
        assertThat(store.changes()).isEmpty();
    }
}
