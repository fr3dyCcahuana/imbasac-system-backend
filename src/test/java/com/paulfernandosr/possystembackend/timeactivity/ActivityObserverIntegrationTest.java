package com.paulfernandosr.possystembackend.timeactivity;

import com.paulfernandosr.possystembackend.common.infrastructure.response.SuccessResponse;
import com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.input.dto.SaleV2DocumentResponse;
import com.paulfernandosr.possystembackend.timeactivity.infrastructure.ActivityOperationObserver;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.*;
import org.springframework.mock.web.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.BooleanSupplier;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named="TIME_ACTIVITY_TEST_JDBC_URL",matches="jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/time_activity_test")
class ActivityObserverIntegrationTest {
    JdbcTemplate admin,jdbc;String schema;ActivityOperationObserver observer;MockMvc mvc;
    @RestController public static class SaleEndpoint {
        @PostMapping("/sales/v2") public ResponseEntity<?> create() { return ResponseEntity.status(201).body(SuccessResponse.created(SaleV2DocumentResponse.builder().saleId(42L).build())); }
    }
    @BeforeEach void setup() throws Exception {
        String url=System.getenv("TIME_ACTIVITY_TEST_JDBC_URL"),password=System.getenv("TIME_ACTIVITY_TEST_PASSWORD");
        admin=new JdbcTemplate(new DriverManagerDataSource(url,"postgres",password));schema="activity_observer_"+UUID.randomUUID().toString().replace("-","");admin.execute("CREATE SCHEMA "+schema);
        var data=new DriverManagerDataSource(url+"?currentSchema="+schema,"postgres",password);jdbc=new JdbcTemplate(data);
        jdbc.execute("CREATE TABLE roles(id BIGINT PRIMARY KEY,name TEXT); CREATE TABLE users(id BIGINT PRIMARY KEY,username TEXT,role_id BIGINT,enabled BOOLEAN); CREATE TABLE permissions(id BIGSERIAL PRIMARY KEY,name TEXT,domain TEXT,description TEXT)");
        jdbc.execute("INSERT INTO roles VALUES(1,'CASHIER'),(2,'CLIENTE'); INSERT INTO users VALUES(1,'ana',1,true),(2,'externo',2,true)");
        for(String name:List.of("20261118_time_activity_pilot.sql","20261118_time_activity_complete.sql")) jdbc.execute(new String(new ClassPathResource("db/scripts/"+name).getInputStream().readAllBytes(),StandardCharsets.UTF_8));
        jdbc.execute("INSERT INTO time_activity_enrollment(user_id,enabled_since) VALUES(1,clock_timestamp()-interval '1 day'),(2,clock_timestamp()-interval '1 day')");
        observer=new ActivityOperationObserver(JdbcClient.create(data),new DataSourceTransactionManager(data));
        mvc=MockMvcBuilders.standaloneSetup(new SaleEndpoint()).addInterceptors(observer).setControllerAdvice(observer).build();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("ana","unused",List.of()));
    }
    @AfterEach void cleanup() {
        SecurityContextHolder.clearContext();if(observer!=null) observer.close();
        if(schema!=null && schema.matches("activity_observer_[a-f0-9]{32}")) admin.execute("DROP SCHEMA "+schema+" CASCADE");
    }
    void await(BooleanSupplier condition) throws InterruptedException {
        long until=System.nanoTime()+3_000_000_000L;
        while(!condition.getAsBoolean()&&System.nanoTime()<until) Thread.sleep(10);
        assertThat(condition.getAsBoolean()).isTrue();
    }
    @Test void controllerResultAndRetriesAreObservedWithoutSerializingTheFormOrCountingAnotherSale() throws Exception {
        String op=UUID.randomUUID().toString();
        for(int i=0;i<2;i++) mvc.perform(post("/sales/v2").requestAttr("imbasac.authenticatedUsername","ana").requestAttr("imbasac.accessSessionKey","verified-session")
            .header("X-Imbasac-Activity-Operation",op).header("X-Imbasac-Activity-Attempt",UUID.randomUUID()).contentType("application/json").content("{\"password\":\"DO_NOT_COLLECT\"}"))
            .andExpect(status().isCreated()).andExpect(jsonPath("payload.saleId").value(42));
        await(()->observer.health().get("saved")==2);
        assertThat(jdbc.queryForObject("SELECT count(DISTINCT reference) FROM time_activity_operation_event WHERE phase='CONFIRMED'",Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(DISTINCT operation_id) FROM time_activity_operation_event",Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT string_agg(row_to_json(e)::text,'') FROM time_activity_operation_event e",String.class)).doesNotContain("DO_NOT_COLLECT","verified-session","password");
    }
    @Test void unavailableMeasurementStorageCannotFailOrDelayTheSuccessfulBusinessResponse() throws Exception {
        jdbc.execute("DROP TABLE time_activity_operation_event");long start=System.nanoTime();
        mvc.perform(post("/sales/v2").requestAttr("imbasac.authenticatedUsername","ana").requestAttr("imbasac.accessSessionKey","verified-session"))
            .andExpect(status().isCreated()).andExpect(jsonPath("payload.saleId").value(42));
        assertThat((System.nanoTime()-start)/1000000).isLessThan(1000);
        await(()->observer.health().get("failed")==1);
    }
    @Test void unverifiedHeadersCannotCreateAnAuthoritativeActor() throws Exception {
        mvc.perform(post("/sales/v2").header("X-Username","ana")).andExpect(status().isCreated());
        assertThat(observer.health().get("saved")).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM time_activity_operation_event",Integer.class)).isZero();
    }
    @Test void firstOperationOfAnExternalClientIsAutomaticallyObservedWithoutManualEnrollment() throws Exception {
        jdbc.execute("DELETE FROM time_activity_enrollment WHERE user_id=2");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("externo","unused",List.of()));
        mvc.perform(post("/sales/v2").requestAttr("imbasac.authenticatedUsername","externo").requestAttr("imbasac.accessSessionKey","verified-session"))
            .andExpect(status().isCreated());
        await(()->observer.health().get("saved")==1);
        assertThat(jdbc.queryForObject("SELECT role FROM time_activity_operation_event WHERE user_id=2",String.class)).isEqualTo("CLIENTE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM time_activity_enrollment_period WHERE user_id=2 AND ended_at IS NULL",Integer.class)).isEqualTo(1);
    }
    @Test void aLostHttpResponseCannotChangeAnAlreadyCommittedResultToRejected() throws Exception {
        var request=new MockHttpServletRequest("POST","/sales/v2");request.setAttribute("imbasac.authenticatedUsername","ana");request.setAttribute("imbasac.accessSessionKey","verified-session");
        var response=new MockHttpServletResponse();observer.preHandle(request,response,new Object());
        observer.beforeBodyWrite(SuccessResponse.created(SaleV2DocumentResponse.builder().saleId(42L).build()),null,null,null,
            new org.springframework.http.server.ServletServerHttpRequest(request),new org.springframework.http.server.ServletServerHttpResponse(response));
        observer.afterCompletion(request,response,new Object(),new java.io.IOException("connection closed"));
        await(()->observer.health().get("saved")==1);
        assertThat(jdbc.queryForObject("SELECT phase FROM time_activity_operation_event",String.class)).isEqualTo("CONFIRMED");
    }
}
