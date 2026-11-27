package com.paulfernandosr.possystembackend.timeactivity;

import com.paulfernandosr.possystembackend.timeactivity.application.TimeActivityService;
import com.paulfernandosr.possystembackend.timeactivity.domain.TimeActivity.*;
import com.paulfernandosr.possystembackend.timeactivity.infrastructure.TimeActivityController;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.List;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.hamcrest.Matchers.*;

class TimeActivityWebTest {
    private final TimeActivityService service=mock(TimeActivityService.class);
    private MockMvc mvc;
    private final UsernamePasswordAuthenticationToken auth=new UsernamePasswordAuthenticationToken("ana",null,
            List.of(new SimpleGrantedAuthority("VIEW_TIME_SELF")));
    @BeforeEach void setup() { mvc=MockMvcBuilders.standaloneSetup(new TimeActivityController(service)).build(); }
    @Test void aPrincipalOrForwardedHeaderCannotReplaceTheExactVerifiedSession() throws Exception {
        mvc.perform(get("/time-activity/context").principal(auth).header("X-Username","ana"))
                .andExpect(status().isUnauthorized()).andExpect(header().string("Cache-Control","no-store"));
        verifyNoInteractions(service);
    }
    @Test void mismatchedVerifiedUsernameIsRejectedWithoutCallingTheService() throws Exception {
        mvc.perform(get("/time-activity/context").principal(auth).requestAttr("imbasac.accessSessionKey","a".repeat(64))
                .requestAttr("imbasac.authenticatedUsername","otro"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }
    @Test void overviewCannotExposeTheGlobalRosterWithoutAnExactVerifiedSession() throws Exception {
        mvc.perform(get("/time-activity/overview").principal(auth).param("date","2026-11-25").header("X-Username","ana"))
                .andExpect(status().isUnauthorized()).andExpect(header().string("Cache-Control","no-store"));
        verifyNoInteractions(service);
    }
    @Test void missingOrMalformedDateIsAClientErrorInThisModule() throws Exception {
        mvc.perform(get("/time-activity/summary").principal(auth)).andExpect(status().isBadRequest());
        mvc.perform(get("/time-activity/summary").principal(auth).param("date","not-a-date"))
                .andExpect(status().isBadRequest()).andExpect(header().string("Cache-Control","no-store"));
        verifyNoInteractions(service);
    }
    @Test void oversizedBatchIsBoundedBeforeItCanReachTheDatabase() throws Exception {
        mvc.perform(post("/time-activity/events/batch").principal(auth)
                .requestAttr("imbasac.accessSessionKey","a".repeat(64)).requestAttr("imbasac.authenticatedUsername","ana")
                .contentType("application/json").content(" ".repeat(65537)))
                .andExpect(status().isPayloadTooLarge());
        verifyNoInteractions(service);
    }
    @Test void unexpectedSensitiveFieldsAndMalformedJsonAreRejectedWithoutLoggingOrStoringTheBody() throws Exception {
        for(String body:List.of("{not-json}","{\"contextId\":\"ctx\",\"policyVersion\":1,\"observations\":[],\"password\":\"MUST_NOT_APPEAR\"}")) {
            mvc.perform(post("/time-activity/events/batch").principal(auth)
                    .requestAttr("imbasac.accessSessionKey","a".repeat(64)).requestAttr("imbasac.authenticatedUsername","ana")
                    .contentType("application/json").content(body))
                    .andExpect(status().isBadRequest()).andExpect(content().string(not(containsString("MUST_NOT_APPEAR"))));
        }
        verifyNoInteractions(service);
    }
    @Test void storageFailureIsSanitizedAndDoesNotBecomeAFalseEmptyReport() throws Exception {
        when(service.context(any())).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("SECRET_CONNECTION"));
        mvc.perform(get("/time-activity/context").principal(auth).requestAttr("imbasac.accessSessionKey","a".repeat(64))
                .requestAttr("imbasac.authenticatedUsername","ana"))
                .andExpect(status().isServiceUnavailable()).andExpect(content().string(not(containsString("SECRET_CONNECTION"))));
    }
    @Test void aValidBatchUsesOnlyTheCurrentVerifiedIdentityAndPreservesTheFrontendContract() throws Exception {
        when(service.ingest(any(),any())).thenReturn(new BatchReceipt(1,0));
        mvc.perform(post("/time-activity/events/batch").principal(auth)
                .requestAttr("imbasac.accessSessionKey","a".repeat(64)).requestAttr("imbasac.authenticatedUsername","ana")
                .contentType("application/json").content("{\"contextId\":\"ctx\",\"policyVersion\":1,\"observations\":[{\"eventId\":\"00000000-0000-4000-8000-000000000001\",\"module\":\"/sales\",\"start\":100,\"end\":200,\"lastInteraction\":null}]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("accepted").value(1)).andExpect(jsonPath("repeated").value(0));
        verify(service).ingest(eq(new TimeActivityService.Identity("ana","a".repeat(64),java.util.Set.of("VIEW_TIME_SELF"))),any());
    }
    @Test void exportAuthorizationErrorsStayJsonWithTheirOriginalStatusInsteadOfTryingToWriteCsv() throws Exception {
        mvc.perform(get("/time-activity/export").principal(auth).param("date",java.time.LocalDate.now().toString()))
            .andExpect(status().isUnauthorized()).andExpect(content().contentTypeCompatibleWith("application/json"))
            .andExpect(jsonPath("status").value(401));
    }
}
