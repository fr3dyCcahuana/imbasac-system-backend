package com.paulfernandosr.possystembackend.product.infrastructure.adapter.input;

import com.paulfernandosr.possystembackend.product.domain.*;
import com.paulfernandosr.possystembackend.product.domain.port.input.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.sql.SQLException;
import java.util.List;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.hamcrest.Matchers.*;

class ProductWriteWebTest {
    CreateNewProductUseCase create=mock(CreateNewProductUseCase.class);
    UpdateProductInfoUseCase update=mock(UpdateProductInfoUseCase.class);
    MockMvc mvc;
    UsernamePasswordAuthenticationToken manager=new UsernamePasswordAuthenticationToken("operador","unused",List.of(new SimpleGrantedAuthority("MANAGE_PRODUCTS")));
    String body="{\"sku\":\"NEW-03-04\",\"expectedSku\":\"OLD\",\"productType\":\"BIEN\"}";
    @BeforeEach void setup() {
        var controller=new ProductRestController(create,mock(GetPageOfProductsUseCase.class),mock(GetProductInfoUseCase.class),update,
                mock(GetProductSalesDetailPageUseCase.class),mock(ValidateProductStockUseCase.class),mock(ProductImagePublicUrlService.class));
        mvc=MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new ProductWriteExceptionHandler()).build();
    }
    @Test void anonymousAndUsersWithoutTheExistingPrivilegeCannotWrite() throws Exception {
        mvc.perform(put("/products/1").contentType("application/json").content(body)).andExpect(status().isUnauthorized());
        var other=new UsernamePasswordAuthenticationToken("otro","unused",List.of(new SimpleGrantedAuthority("VIEW_PRODUCTS")));
        mvc.perform(put("/products/1").principal(other).contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(post("/products").principal(other).contentType("application/json").content(body)).andExpect(status().isForbidden());
        verifyNoInteractions(create,update);
    }
    @Test void managerCanUpdateAndTheOriginalCodeReachesTheService() throws Exception {
        mvc.perform(put("/products/1").principal(manager).contentType("application/json").content(body)).andExpect(status().isNoContent());
        verify(update).updateProductInfoById(eq(1L),argThat(p->"OLD".equals(p.getExpectedSku()) && "NEW-03-04".equals(p.getSku())));
    }
    @ParameterizedTest @ValueSource(strings={"product_sku_key","product_barcode_key","uq_product_factory_code"})
    void duplicatesAreExplainedWithoutReturningSql(String constraint) throws Exception {
        doThrow(new DataIntegrityViolationException("INSERT secret SQL",new SQLException("duplicate key violates unique constraint \""+constraint+"\" SQL secret","23505")))
                .when(update).updateProductInfoById(eq(1L),any());
        mvc.perform(put("/products/1").principal(manager).contentType("application/json").content(body))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DUPLICATE_PRODUCT_CODE"))
                .andExpect(content().string(not(containsString("secret"))));
    }
    @Test void oldDatabaseLengthReturnsAnActionableErrorWithoutSql() throws Exception {
        doThrow(new DataIntegrityViolationException("SQL secret",new SQLException("value too long for type character varying(20)","22001")))
                .when(update).updateProductInfoById(eq(1L),any());
        mvc.perform(put("/products/1").principal(manager).contentType("application/json").content(body))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("PRODUCT_STORAGE_LIMIT"))
                .andExpect(content().string(not(containsString("character varying"))));
    }
    @Test void duplicateNamesContainingTheWordSkuAreNotMisreportedAsCodeCollisions() throws Exception {
        doThrow(new DataIntegrityViolationException("SQL",new SQLException("duplicate key violates unique constraint \"product_name_key\"; value is SKU example","23505")))
                .when(update).updateProductInfoById(eq(1L),any());
        mvc.perform(put("/products/1").principal(manager).contentType("application/json").content(body))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DUPLICATE_PRODUCT_NAME"));
    }
    @Test void malformedRequestDoesNotCallTheService() throws Exception {
        mvc.perform(put("/products/1").principal(manager).contentType("application/json").content("{"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("INVALID_PRODUCT_REQUEST"));
        verifyNoInteractions(update);
    }
    @Test void unexpectedWriteErrorsAreSanitizedWithoutChangingReadExceptionHandling() throws Exception {
        doThrow(new RuntimeException("private SQL secret")).when(update).updateProductInfoById(eq(1L),any());
        mvc.perform(put("/products/1").principal(manager).contentType("application/json").content(body))
                .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("PRODUCT_OPERATION_UNCONFIRMED"))
                .andExpect(content().string(not(containsString("secret"))));
    }
    @Test void confirmationMetadataIsAcceptedButNeverExposed() throws Exception {
        var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
        Product product=mapper.readValue(body,Product.class);
        org.assertj.core.api.Assertions.assertThat(product.getExpectedSku()).isEqualTo("OLD");
        org.assertj.core.api.Assertions.assertThat(mapper.writeValueAsString(product)).doesNotContain("expectedSku");
    }
}
