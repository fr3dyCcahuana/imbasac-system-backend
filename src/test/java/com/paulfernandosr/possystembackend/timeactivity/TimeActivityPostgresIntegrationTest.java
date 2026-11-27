package com.paulfernandosr.possystembackend.timeactivity;

import com.paulfernandosr.possystembackend.timeactivity.application.TimeActivityService;
import com.paulfernandosr.possystembackend.timeactivity.application.TimeActivityService.*;
import com.paulfernandosr.possystembackend.timeactivity.domain.TimeActivity.*;
import com.paulfernandosr.possystembackend.timeactivity.infrastructure.TimeActivityStore;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="TIME_ACTIVITY_TEST_JDBC_URL",matches="jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/time_activity_test")
class TimeActivityPostgresIntegrationTest {
    private JdbcTemplate admin,jdbc;
    private TimeActivityStore store;
    private TimeActivityService service;
    private TransactionTemplate transaction;
    private String schema;
    private final Identity ana=new Identity("ana","session-ana",Set.of("VIEW_TIME_SELF","MANAGE_SALES","MANAGE_SALES_LIST","MANAGE_PROFORMAS_LIST"));
    private final Identity manager=new Identity("gestor","session-manager",Set.of("VIEW_TIME_SELF","VIEW_TIME_TEAM","MANAGE_SALES_LIST","MANAGE_PROFORMAS_LIST"));
    @BeforeEach void setup() throws Exception {
        String url=System.getenv("TIME_ACTIVITY_TEST_JDBC_URL"), password=System.getenv("TIME_ACTIVITY_TEST_PASSWORD");
        admin=new JdbcTemplate(new DriverManagerDataSource(url,"postgres",password));
        schema="time_pilot_"+UUID.randomUUID().toString().replace("-",""); admin.execute("CREATE SCHEMA "+schema);
        var data=new DriverManagerDataSource(url+"?currentSchema="+schema,"postgres",password);
        jdbc=new JdbcTemplate(data); transaction=new TransactionTemplate(new DataSourceTransactionManager(data));
        jdbc.execute("CREATE TABLE roles(id BIGINT PRIMARY KEY,name TEXT); CREATE TABLE users(id BIGINT PRIMARY KEY,username TEXT UNIQUE,role_id BIGINT,enabled BOOLEAN); CREATE TABLE permissions(id BIGSERIAL PRIMARY KEY,name TEXT,domain TEXT,description TEXT)");
        jdbc.execute("INSERT INTO roles VALUES(1,'CASHIER'),(2,'ADMINISTRATOR'),(3,'CLIENTE'); INSERT INTO users VALUES(1,'ana',1,true),(2,'bea',1,true),(3,'gestor',2,true),(4,'externo',3,true)");
        migrate();
        jdbc.execute("INSERT INTO time_activity_enrollment(user_id,enabled_since) VALUES(1,CURRENT_TIMESTAMP-interval '1 day'),(2,CURRENT_TIMESTAMP-interval '1 day'),(4,CURRENT_TIMESTAMP-interval '1 day'); INSERT INTO time_activity_team_scope VALUES(3,1)");
        store=new TimeActivityStore(JdbcClient.create(data)); service=new TimeActivityService(store,10,1,false);
    }
    @AfterEach void cleanup() {
        if(schema!=null && schema.matches("time_pilot_[a-f0-9]{32}")) admin.execute("DROP SCHEMA "+schema+" CASCADE");
    }
    private void migrate() throws Exception {
        jdbc.execute(new String(new ClassPathResource("db/scripts/20261118_time_activity_pilot.sql").getInputStream().readAllBytes(),StandardCharsets.UTF_8));
    }
    private Query today(String scope,Long user,String module) { return new Query(LocalDate.now(ZoneId.of("America/Lima")),scope,user,module,null); }
    private Observation observation(UUID id,String module,long start,long end,Long interaction) { return new Observation(id,module,start,end,interaction); }
    private Batch batch(Identity identity,List<Observation> observations) { return new Batch(service.context(identity).contextId(),1,observations); }
    @Test void migrationCanRepeatAndDoesNotEnrollOrGrantPermissionsAutomatically() throws Exception {
        migrate();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM permissions WHERE domain='TIME_ACTIVITY'",Integer.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM time_activity_enrollment WHERE user_id=3",Integer.class)).isZero();
        assertThat(service.context(manager).enrolled()).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM time_activity_enrollment WHERE user_id=3",Integer.class)).isEqualTo(1);
    }
    @Test void duplicatedBatchesAreIdempotentAndTwoTabsDoNotDoubleTheElapsedTime() {
        long end=System.currentTimeMillis()-1000, start=end-30000;
        var one=observation(UUID.randomUUID(),"/sales",start,end,start);
        var other=observation(UUID.randomUUID(),"/sales",start,end,start);
        var input=batch(ana,List.of(one,other));
        BatchReceipt first=transaction.execute(s->service.ingest(ana,input));
        BatchReceipt repeated=transaction.execute(s->service.ingest(ana,input));
        assertThat(first).isEqualTo(new BatchReceipt(2,0));
        assertThat(repeated).isEqualTo(new BatchReceipt(0,2));
        var summary=service.summary(ana,today("self",null,null));
        assertThat(summary.rows()).hasSize(1);
        assertThat(summary.rows().getFirst().recentMs()).isEqualTo(30000);
        assertThat(summary.confirmedResults()).isNull();
    }
    @Test void conflictingUuidAndAnInvalidBatchCannotLeavePartialObservations() {
        long end=System.currentTimeMillis()-1000;
        var saved=observation(UUID.randomUUID(),"/sales",end-2000,end,null);
        transaction.executeWithoutResult(s->service.ingest(ana,batch(ana,List.of(saved))));
        var fresh=observation(UUID.randomUUID(),"/sales",end-3000,end-2000,null);
        var changed=observation(saved.eventId(),"/sales",end-4000,end,null);
        assertThatThrownBy(()->transaction.executeWithoutResult(s->service.ingest(ana,batch(ana,List.of(fresh,changed))))).isInstanceOf(ResponseStatusException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM time_activity_observation",Integer.class)).isEqualTo(1);
    }
    @Test void allRolesAreCapturedAndModulePermissionReadsEveryAccountWithoutAssignments() {
        assertThat(service.context(new Identity("externo","session-external",Set.of("VIEW_TIME_SELF"))).enrolled()).isTrue();
        assertThat(service.summary(ana,today("team",2L,null)).rows()).isEmpty();
        long end=System.currentTimeMillis()-1000;
        transaction.executeWithoutResult(s->service.ingest(ana,batch(ana,List.of(observation(UUID.randomUUID(),"/sales",end-1000,end,null)))));
        assertThat(service.summary(manager,today("team",null,null)).rows()).extracting(Row::userId).containsExactly(1L);
        jdbc.execute("UPDATE time_activity_enrollment SET enabled=false,disabled_at=CURRENT_TIMESTAMP WHERE user_id=1");
        assertThat(service.context(ana).enrolled()).isTrue();
        assertThatThrownBy(()->service.ingest(ana,batch(ana,List.of()))).isInstanceOf(ResponseStatusException.class);
    }
    @Test void confirmedSalesCountOnceAndProformaLocalDatesAreInterpretedInLimaWithoutWritingBusinessRows() {
        createCommercialTables("TIMESTAMP WITHOUT TIME ZONE","TIMESTAMP WITH TIME ZONE");
        LocalDate day=LocalDate.now(ZoneId.of("America/Lima"));
        Instant instant=day.atTime(9,0).atZone(ZoneId.of("America/Lima")).toInstant();
        jdbc.execute("SET TIME ZONE 'UTC'");
        jdbc.update("INSERT INTO sale_create_idempotency VALUES(1,10,CAST(? AS timestamptz),'{\"series\":\"F001\",\"number\":1}'::jsonb),(1,10,CAST(? AS timestamptz),'{\"series\":\"F001\",\"number\":1}'::jsonb),(1,NULL,NULL,NULL)",instant.toString(),instant.toString());
        jdbc.update("INSERT INTO proforma VALUES(1,'P001',1,CAST(? AS timestamp))",day+" 09:00:00");
        var commercial=new TimeActivityService(store,10,1,true);
        var results=commercial.operations(ana,new Query(day,"self",null,null,null));
        assertThat(results.results()).hasSize(2).allSatisfy(r->assertThat(r.time()).isEqualTo(instant.toEpochMilli()));
        assertThat(commercial.summary(ana,new Query(day,"self",null,null,null)).confirmedResults()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sale_create_idempotency",Integer.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM proforma",Integer.class)).isEqualTo(1);
    }
    @Test void unavailableOrUnpermittedCommercialFamiliesDoNotQueryTheirBusinessTables() {
        assertThat(store.hasSaleJournal()).isFalse(); assertThat(store.hasProformas()).isFalse();
        var commercial=new TimeActivityService(store,10,1,true);
        assertThat(commercial.operations(ana,today("self",null,null)).coveredKinds()).isEmpty();
        assertThat(commercial.summary(ana,today("self",null,null)).confirmedResults()).isNull();
        createCommercialTables("TIMESTAMP WITHOUT TIME ZONE","TIMESTAMP WITH TIME ZONE");
        var limited=new Identity("ana","session-ana",Set.of("VIEW_TIME_SELF"));
        assertThat(commercial.operations(limited,today("self",null,null)).coveredKinds()).isEmpty();
        assertThat(commercial.summary(limited,today("self",null,null)).confirmedResults()).isNull();
    }
    @Test void timestampWithTimezoneProformasAndLocalJournalDatesHaveTheSameLimaBoundary() {
        createCommercialTables("TIMESTAMP WITH TIME ZONE","TIMESTAMP WITHOUT TIME ZONE");
        var day=LocalDate.now(ZoneId.of("America/Lima"));
        Instant instant=day.atTime(0,0,1).atZone(ZoneId.of("America/Lima")).toInstant();
        jdbc.update("INSERT INTO proforma VALUES(1,'P001',2,CAST(? AS timestamptz))",instant.toString());
        jdbc.update("INSERT INTO sale_create_idempotency VALUES(1,11,CAST(? AS timestamp),'{\"series\":\"F001\",\"number\":2}'::jsonb)",day+" 00:00:01");
        var results=new TimeActivityService(store,10,1,true).operations(ana,new Query(day,"self",null,null,null));
        assertThat(results.results()).hasSize(2).allSatisfy(r->assertThat(r.time()).isEqualTo(instant.toEpochMilli()));
    }
    private void createCommercialTables(String proformaTimestamp,String journalTimestamp) {
        jdbc.execute("CREATE TABLE proforma(created_by BIGINT,series TEXT,number BIGINT,created_at "+proformaTimestamp+"); CREATE TABLE sale_create_idempotency(user_id BIGINT,sale_id BIGINT,completed_at "+journalTimestamp+",response_json JSONB)");
    }

    @Test void automaticCaptureIncludesNewClientsWithoutGrantingTheReportingPermission() throws Exception {
        jdbc.execute(new String(new ClassPathResource("db/scripts/20261118_time_activity_complete.sql").getInputStream().readAllBytes(),StandardCharsets.UTF_8));
        jdbc.execute("INSERT INTO users VALUES(5,'nuevo-cliente',3,true)");
        var customer=new Identity("nuevo-cliente","new-session",Set.of());
        assertThat(transaction.execute(s->service.context(customer)).enrolled()).isTrue();
        assertThat(transaction.execute(s->service.context(customer)).enrolled()).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM time_activity_enrollment_period WHERE user_id=5 AND ended_at IS NULL",Integer.class)).isEqualTo(1);
        assertThatThrownBy(()->service.overview(customer,today("team",null,null))).isInstanceOf(ResponseStatusException.class);
        var allowed=new Identity("ana","session",Set.of("VIEW_TIME_SELF"));
        assertThat(service.overview(allowed,today("team",null,null)).people()).extracting(PersonActivity::username).contains("nuevo-cliente","externo","gestor","bea");
    }

    @Test void overviewKeepsUnmeasuredAccountsAndDeduplicatesTabsAndConfirmedRetries() throws Exception {
        jdbc.execute(new String(new ClassPathResource("db/scripts/20261118_time_activity_complete.sql").getInputStream().readAllBytes(),StandardCharsets.UTF_8));
        long start=LocalDate.now(ZoneId.of("America/Lima")).atTime(0,10).atZone(ZoneId.of("America/Lima")).toInstant().toEpochMilli();
        var o=new Observation(UUID.randomUUID(),"/sales",start,start+30000,start);
        store.save(new Actor(1,"ana","CASHIER",Instant.EPOCH),o,10,1);
        store.save(new Actor(1,"ana","CASHIER",Instant.EPOCH),new Observation(UUID.randomUUID(),"/sales",start,start+30000,start),10,1);
        UUID operation=UUID.randomUUID();
        for(int i=0;i<2;i++) jdbc.update("INSERT INTO time_activity_operation_event(event_id,operation_id,attempt_id,user_id,username,role,module,kind,phase,time_ms,reference,source) VALUES(?,?,?,1,'ana','CASHIER','/sales','SALE','CONFIRMED',?,'42','SERVER')",UUID.randomUUID(),operation,UUID.randomUUID(),start+15000);
        var page=service.overview(new Identity("externo","client-session",Set.of("VIEW_TIME_SELF")),today("team",null,null));
        assertThat(page.people()).hasSize(4);
        assertThat(page.people().stream().filter(p->p.userId()==1).findFirst().orElseThrow()).satisfies(p->{assertThat(p.recentMs()).isEqualTo(30000);assertThat(p.confirmed()).isEqualTo(1);assertThat(p.firstSeen()).isEqualTo(start);});
        assertThat(page.people().stream().filter(p->p.userId()==2).findFirst().orElseThrow().firstSeen()).isNull();
        assertThat(page.hourly()).hasSize(24);assertThat(page.hourly().getFirst().recentMs()).isEqualTo(30000);
        assertThat(service.overview(ana,new Query(LocalDate.now(ZoneId.of("America/Lima")),"team",null,null,"CLIENTE")).people()).extracting(PersonActivity::username).containsExactly("externo");
    }

    @Test void simultaneousFirstVisitsCreateOnlyOneAutomaticPeriod() throws Exception {
        jdbc.execute(new String(new ClassPathResource("db/scripts/20261118_time_activity_complete.sql").getInputStream().readAllBytes(),StandardCharsets.UTF_8));
        jdbc.execute("INSERT INTO users VALUES(6,'primera-visita',3,true)");
        var identity=new Identity("primera-visita","session",Set.of());
        var one=java.util.concurrent.CompletableFuture.supplyAsync(()->transaction.execute(s->service.context(identity)));
        var two=java.util.concurrent.CompletableFuture.supplyAsync(()->transaction.execute(s->service.context(identity)));
        assertThat(one.get(5,java.util.concurrent.TimeUnit.SECONDS).enrolled()).isTrue();assertThat(two.get(5,java.util.concurrent.TimeUnit.SECONDS).enrolled()).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM time_activity_enrollment_period WHERE user_id=6 AND ended_at IS NULL",Integer.class)).isEqualTo(1);
    }
}
