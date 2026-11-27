package com.paulfernandosr.possystembackend.product.application;

import com.paulfernandosr.possystembackend.product.domain.*;
import com.paulfernandosr.possystembackend.product.domain.exception.*;
import com.paulfernandosr.possystembackend.product.domain.port.output.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Optional;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProductCodeUpdateTest {
    ProductRepository repository = mock(ProductRepository.class);
    ProductVehicleSpecsRepository specs = mock(ProductVehicleSpecsRepository.class);
    UpdateProductInfoService service = new UpdateProductInfoService(repository, specs);

    @BeforeEach void setup() { when(repository.findByIdForUpdate(1L)).thenReturn(Optional.of(product("OLD"))); }
    static Product product(String sku) {
        return Product.builder().id(1L).sku(sku).name("Producto de prueba").productType("BIEN")
                .category("REPUESTOS").existenceTypeCode("01").manageBySerial(false).build();
    }

    @Test void writesThreeEqualCodesWithoutLosingHyphensOrChangingTheProductId() {
        Product request=product("  XGP0201-03-04-BRAZUKA  ");
        request.setExpectedSku("OLD");request.setBarcode("OTHER");request.setFactoryCode("DIFFERENT");
        service.updateProductInfoById(1L,request);
        verify(repository).updateById(1L,request);
        assertThat(request.getSku()).isEqualTo("XGP0201-03-04-BRAZUKA");
        assertThat(request.getBarcode()).isEqualTo(request.getSku());
        assertThat(request.getFactoryCode()).isEqualTo(request.getSku());
        verifyNoInteractions(specs);
    }

    @Test void rejectsAnEditorWhoseExpectedCodeWasChangedByAnotherWriter() {
        Product request=product("NEW");request.setExpectedSku("OLDER");
        assertThatThrownBy(()->service.updateProductInfoById(1L,request)).isInstanceOfSatisfying(ProductWriteException.class,
                error->{assertThat(error.getStatus()).isEqualTo(409);assertThat(error.getCode()).isEqualTo("PRODUCT_CODE_CHANGED");});
        verify(repository,never()).updateById(anyLong(),any());
    }

    @Test void requiresTheOriginalCodeForARenameFromAnOldClient() {
        assertThatThrownBy(()->service.updateProductInfoById(1L,product("NEW")))
                .isInstanceOfSatisfying(ProductWriteException.class,error->assertThat(error.getCode()).isEqualTo("PRODUCT_CODE_CONFIRMATION_REQUIRED"));
        verify(repository,never()).updateById(anyLong(),any());
    }

    @Test void stillAllowsAnOldClientToSaveAnUnchangedCode() {
        Product request=product("OLD");service.updateProductInfoById(1L,request);verify(repository).updateById(1L,request);
    }

    @Test void rejectsOtherConcurrentChangesEvenWhenTheSkuStayedTheSame() {
        Product existing=product("OLD");existing.setUpdatedAt(java.time.LocalDateTime.of(2026,11,25,8,10));
        when(repository.findByIdForUpdate(1L)).thenReturn(Optional.of(existing));
        Product request=product("OLD");request.setExpectedSku("OLD");request.setExpectedUpdatedAt(existing.getUpdatedAt().minusMinutes(1));
        assertThatThrownBy(()->service.updateProductInfoById(1L,request)).isInstanceOfSatisfying(ProductWriteException.class,
                error->assertThat(error.getCode()).isEqualTo("PRODUCT_CHANGED"));
        verify(repository,never()).updateById(anyLong(),any());
    }

    @ParameterizedTest @ValueSource(strings={"", "   ", "TEST\nCODE", "TEST\tCODE"})
    void rejectsBlankOrControlCharactersBeforeTakingALock(String code) {
        assertThatThrownBy(()->service.updateProductInfoById(1L,product(code))).isInstanceOf(ProductWriteException.class);
        verifyNoInteractions(repository);
    }

    @Test void acceptsOneHundredCharactersAndRejectsOneHundredAndOneWithoutTruncating() {
        Product valid=product("X".repeat(100));valid.setExpectedSku("OLD");service.updateProductInfoById(1L,valid);
        assertThat(valid.getBarcode()).hasSize(100);
        reset(repository);
        Product invalid=product("X".repeat(101));invalid.setExpectedSku("OLD");
        assertThatThrownBy(()->service.updateProductInfoById(1L,invalid)).isInstanceOfSatisfying(ProductWriteException.class,
                error->assertThat(error.getCode()).isEqualTo("PRODUCT_CODE_TOO_LONG"));
        assertThat(invalid.getSku()).hasSize(101);verifyNoInteractions(repository);
    }

    @Test void preservesServiceSemanticsWithoutAddingBarcodes() {
        Product existing=product("OLD");existing.setProductType("SERVICIO");
        when(repository.findByIdForUpdate(1L)).thenReturn(Optional.of(existing));
        Product request=product("NEW-SERVICE");request.setExpectedSku("OLD");request.setProductType("SERVICIO");
        service.updateProductInfoById(1L,request);
        assertThat(request.getBarcode()).isNull();assertThat(request.getFactoryCode()).isNull();
    }

    @Test void missingProductDoesNotWrite() {
        when(repository.findByIdForUpdate(1L)).thenReturn(Optional.empty());
        assertThatThrownBy(()->service.updateProductInfoById(1L,product("OLD"))).isInstanceOf(ProductNotFoundException.class);
        verify(repository,never()).updateById(anyLong(),any());
    }

    @Test void aCodeUsedInAnotherProductsBarcodeOrFactoryCodeCannotBeAssigned() {
        Product request=product("LEGACY-FACTORY");request.setExpectedSku("OLD");
        when(repository.codeInUse("LEGACY-FACTORY",1L)).thenReturn(true);
        assertThatThrownBy(()->service.updateProductInfoById(1L,request)).isInstanceOfSatisfying(ProductWriteException.class,
                error->assertThat(error.getCode()).isEqualTo("DUPLICATE_PRODUCT_CODE"));
        verify(repository,never()).updateById(anyLong(),any());
    }

    @Test void creationUsesTheSameCodeValidationAndSynchronization() {
        var create=new CreateNewProductService(repository,specs);Product request=product("NEW-03-04");
        when(repository.create(request)).thenReturn(request);create.createNewProduct(request);
        assertThat(request.getBarcode()).isEqualTo("NEW-03-04");assertThat(request.getFactoryCode()).isEqualTo("NEW-03-04");
    }

    @ParameterizedTest @ValueSource(strings={"", "UNKNOWN", "  "})
    void anInvalidTypeCannotBypassCodeSynchronization(String type) {
        Product request=product("NEW");request.setExpectedSku("OLD");request.setProductType(type);
        assertThatThrownBy(()->service.updateProductInfoById(1L,request)).isInstanceOfSatisfying(ProductWriteException.class,
                error->assertThat(error.getCode()).isEqualTo("INVALID_PRODUCT_TYPE"));
        verifyNoInteractions(repository);
    }
}
