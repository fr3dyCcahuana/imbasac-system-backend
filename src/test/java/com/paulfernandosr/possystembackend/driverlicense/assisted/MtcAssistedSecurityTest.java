package com.paulfernandosr.possystembackend.driverlicense.assisted;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.paulfernandosr.possystembackend.accessaudit.application.AccessAuditService;
import com.paulfernandosr.possystembackend.accessaudit.infrastructure.AccessAuditCaptureFilter;
import com.paulfernandosr.possystembackend.accessaudit.infrastructure.AuditRequestMetadata;
import com.paulfernandosr.possystembackend.deviceaccess.application.DeviceAccessPolicyService;
import com.paulfernandosr.possystembackend.deviceaccess.domain.DevicePolicyException;
import com.paulfernandosr.possystembackend.deviceaccess.infrastructure.DevicePolicyFilter;
import com.paulfernandosr.possystembackend.security.domain.port.output.SessionRepository;
import com.paulfernandosr.possystembackend.security.infrastructure.*;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.*;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.core.userdetails.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class MtcAssistedSecurityTest {
    AnnotationConfigWebApplicationContext context;
    MockMvc mvc;
    @BeforeEach void setup() {
        context=new AnnotationConfigWebApplicationContext(); context.setServletContext(new MockServletContext());
        org.springframework.test.context.support.TestPropertySourceUtils.addInlinedPropertiesToEnvironment(context,
                "security.token.expiration=300", "security.token.secret=test-only-placeholder");
        context.register(SecurityConfig.class, Beans.class); context.refresh();
        mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }
    @AfterEach void close() { context.close(); }

    @Test void onlyGuideOperatorsCanReadOrInteractWithPrivateVerification() throws Exception {
        for (String path : new String[]{"/status", "/sessions/id"}) {
            mvc.perform(get("/driver-licenses/mtc/assisted"+path)).andExpect(status().isUnauthorized());
            mvc.perform(get("/driver-licenses/mtc/assisted"+path).header("Authorization","Bearer unrelated"))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(post("/driver-licenses/mtc/assisted/sessions/id/verification").header("Authorization","Bearer unrelated")
                .contentType(MediaType.APPLICATION_JSON).content("{\"frameId\":\"view\",\"x\":25,\"y\":30}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(context.getBean(MtcAssistedService.class));
        for (String owner : new String[]{"operator","guideReader"}) {
            mvc.perform(get("/driver-licenses/mtc/assisted/sessions/id").header("Authorization","Bearer "+owner))
                    .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"));
            verify(context.getBean(MtcAssistedService.class)).progress(owner,"id");
        }
    }

    @Test void expiredLoginOrRequiredDevicePolicyCannotBeBypassedToSeeTheBrowser() throws Exception {
        var sessions=context.getBean(SessionRepository.class);
        when(sessions.isActive(anyString(),anyString())).thenReturn(false);
        mvc.perform(get("/driver-licenses/mtc/assisted/sessions/id").header("Authorization","Bearer operator"))
                .andExpect(status().isUnauthorized());
        when(sessions.isActive(anyString(),anyString())).thenReturn(true);
        var policy=context.getBean(DeviceAccessPolicyService.class);
        when(policy.isEnabled()).thenReturn(true);
        doThrow(new DevicePolicyException(DevicePolicyException.Code.DEVICE_CERTIFICATE_CHANNEL_NOT_READY))
                .when(policy).checkUsername("operator");
        mvc.perform(get("/driver-licenses/mtc/assisted/sessions/id").header("Authorization","Bearer operator"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(context.getBean(MtcAssistedService.class));
    }

    @Configuration @EnableWebMvc static class Beans {
        @Bean ObjectMapper mapper() { return new ObjectMapper().findAndRegisterModules(); }
        @Bean MtcAssistedService service() { return mock(MtcAssistedService.class); }
        @Bean MtcAssistedController controller(MtcAssistedService service) { return new MtcAssistedController(service); }
        @Bean DeviceAccessPolicyService policy() { return mock(DeviceAccessPolicyService.class); }
        @Bean DevicePolicyFilter devices(DeviceAccessPolicyService policy,ObjectMapper mapper) { return new DevicePolicyFilter(policy,mapper); }
        @Bean AccessAuditService auditService() { return mock(AccessAuditService.class); }
        @Bean AccessAuditCaptureFilter audit(AccessAuditService service) { return new AccessAuditCaptureFilter(service,new AuditRequestMetadata()); }
        @Bean UserDetailsService users() {
            return name -> User.withUsername(name).password("unused").authorities(switch(name) {
                case "operator" -> "MANAGE_GUIDE_REMISSIONS";
                case "guideReader" -> "MANAGE_GUIDE_REMISSIONS_LIST";
                default -> "UNRELATED";
            }).build();
        }
        @Bean JsonWebTokenUtils tokens() {
            var tokens=mock(JsonWebTokenUtils.class);
            for(String name:new String[]{"operator","guideReader","unrelated"})
                when(tokens.parseAccessToken(name)).thenReturn(new JsonWebTokenUtils.AccessTokenIdentity(name,"a".repeat(64)));
            return tokens;
        }
        @Bean SessionRepository sessions() {
            var sessions=mock(SessionRepository.class); when(sessions.isActive(anyString(),anyString())).thenReturn(true); return sessions;
        }
        @Bean SecurityAuthFilter jwt(JsonWebTokenUtils tokens,UserDetailsService users,SessionRepository sessions) { return new SecurityAuthFilter(tokens,users,sessions); }
        @Bean SecurityAuthEntryPoint entry(ObjectMapper mapper) { return new SecurityAuthEntryPoint(mapper); }
        @Bean SecurityAccessDeniedHandler denied(ObjectMapper mapper) { return new SecurityAccessDeniedHandler(mapper); }
    }
}
