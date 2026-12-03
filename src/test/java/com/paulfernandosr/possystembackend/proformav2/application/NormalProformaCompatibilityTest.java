package com.paulfernandosr.possystembackend.proformav2.application;

import com.paulfernandosr.possystembackend.proformav2.domain.*;
import com.paulfernandosr.possystembackend.proformav2.domain.port.output.*;
import com.paulfernandosr.possystembackend.proformav2.infrastructure.adapter.input.dto.CreateProformaV2Request;
import com.paulfernandosr.possystembackend.proformav2.infrastructure.adapter.output.model.*;
import com.paulfernandosr.possystembackend.salev2.domain.model.PaymentType;
import com.paulfernandosr.possystembackend.salev2.domain.model.TaxStatus;
import com.paulfernandosr.possystembackend.stockreservation.domain.port.output.ProductStockReservationRepository;
import com.paulfernandosr.possystembackend.user.domain.User;
import com.paulfernandosr.possystembackend.user.domain.port.output.UserRepository;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import java.math.BigDecimal;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class NormalProformaCompatibilityTest {
    @ParameterizedTest
    @CsvSource({
        "GRAVADA,false,CONTADO,200,36,236",
        "GRAVADA,true,CONTADO,169.4915,30.5085,200",
        "NO_GRAVADA,false,CONTADO,200,0,200",
        "GRAVADA,false,CREDITO,200,36,236"
    })
    void preservesOrdinaryProformasAndTheirReservations(
            TaxStatus tax, boolean included, PaymentType payment, String base, String igv, String total) throws Exception {
        Map<Class<?>,Object> deps = new HashMap<>();
        var constructor = CreateProformaV2Service.class.getDeclaredConstructors()[0];
        Object[] args = Arrays.stream(constructor.getParameterTypes())
                .map(type -> deps.computeIfAbsent(type, t -> mock(t))).toArray();
        var service = (CreateProformaV2Service)constructor.newInstance(args);
        when(((UserRepository)deps.get(UserRepository.class)).findByUsername("seller")).thenReturn(Optional.of(new User(7L)));
        when(((DocumentSeriesRepositoryV2)deps.get(DocumentSeriesRepositoryV2.class)).lock("PROFORMA","PF"))
                .thenReturn(LockedDocumentSeries.builder().id(1L).nextNumber(10L).build());
        when(((ProductSnapshotRepository)deps.get(ProductSnapshotRepository.class)).getById(10L))
                .thenReturn(com.paulfernandosr.possystembackend.proformav2.infrastructure.adapter.output.model.ProductSnapshot.builder()
                        .id(10L).sku("P10").name("Producto").facturableSunat(true).affectsStock(true)
                        .manageBySerial(false).giftAllowed(false).build());
        var repository = (ProformaRepository)deps.get(ProformaRepository.class);
        when(repository.create(any())).thenAnswer(invocation -> {
            Proforma proforma = invocation.getArgument(0); proforma.setId(20L); return proforma;
        });
        var request = CreateProformaV2Request.builder().stationId(1L).createdBy(7L).series("PF").priceList('A')
                .issueDate("2026-11-27").customerName("Cliente").taxStatus(tax).igvRate(new BigDecimal("18"))
                .igvIncluded(included).paymentType(payment).creditDays(30).dueDate(payment==PaymentType.CREDITO?"2026-12-27":null)
                .items(List.of(CreateProformaV2Request.Item.builder().productId(10L).quantity("2")
                        .unitPriceOverride(new BigDecimal("100")).build())).build();
        var result = service.create(request, "seller");
        assertThat(result.getSubtotal()).isEqualByComparingTo(new BigDecimal(base).setScale(2, java.math.RoundingMode.HALF_UP));
        assertThat(result.getIgvAmount()).isEqualByComparingTo(new BigDecimal(igv).setScale(2, java.math.RoundingMode.HALF_UP));
        assertThat(result.getTotal()).isEqualByComparingTo(total);
        assertThat(result.getItems()).hasSize(1);
        verifyNoInteractions(deps.get(ProformaGiftValidation.class));
        verify((ProductStockReservationRepository)deps.get(ProductStockReservationRepository.class))
                .replaceActiveForProforma(20L,7L);
    }
}
