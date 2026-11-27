package com.paulfernandosr.possystembackend.purchase.application;

import com.paulfernandosr.possystembackend.purchase.domain.Purchase;
import com.paulfernandosr.possystembackend.purchase.domain.port.input.*;
import com.paulfernandosr.possystembackend.purchase.infrastructure.adapter.input.*;
import com.paulfernandosr.possystembackend.product.infrastructure.adapter.input.ProductImagePublicUrlService;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.List;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PurchaseSerialRecoveryWebTest {
    final RecoverPurchaseSerialsUseCase recovery=mock(RecoverPurchaseSerialsUseCase.class);
    MockMvc mvc;
    @BeforeEach void setup() {
        var controller=new PurchaseRestController(mock(CreatePurchaseUseCase.class),mock(GetPageOfPurchasesUseCase.class),mock(GetPurchaseDetailUseCase.class),
            mock(CancelPurchaseUseCase.class),mock(UpdatePurchaseUseCase.class),recovery,mock(ProductImagePublicUrlService.class));
        mvc=MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new PurchaseExceptionHandler()).build();
    }
    @Test void recoveryRequiresTheExistingPurchasePermissionAndDoesNotTrustAUsernameHeader() throws Exception {
        mvc.perform(post("/purchases/20/items/30/recover-serials").contentType("application/json").content("{}").header("X-Username","admin"))
            .andExpect(status().isUnauthorized());
        var auth=new UsernamePasswordAuthenticationToken("operador",null,List.of(new SimpleGrantedAuthority("MANAGE_SALES")));
        mvc.perform(post("/purchases/20/items/30/recover-serials").principal(auth).contentType("application/json").content("{}"))
            .andExpect(status().isForbidden());verifyNoInteractions(recovery);
    }
    @Test void authorizedRecoveryUsesTheAuthenticatedActorAndReturnsTheExistingPurchasePrivately() throws Exception {
        var auth=new UsernamePasswordAuthenticationToken("operador",null,List.of(new SimpleGrantedAuthority("MANAGE_PURSCHASES")));
        when(recovery.recoverSerials(eq(20L),eq(30L),any(),eq("operador"))).thenReturn(Purchase.builder().id(20L).build());
        mvc.perform(post("/purchases/20/items/30/recover-serials").principal(auth).contentType("application/json")
            .content("{\"reason\":\"Recuperar series\",\"expectedQuantity\":2,\"serialUnits\":[]}"))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("payload.id").value(20));
    }
}
