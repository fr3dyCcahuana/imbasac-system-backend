package com.paulfernandosr.possystembackend.proformav2.application;

import com.paulfernandosr.possystembackend.proformav2.domain.*;
import com.paulfernandosr.possystembackend.proformav2.domain.model.ProformaStatus;
import com.paulfernandosr.possystembackend.proformav2.domain.port.output.*;
import com.paulfernandosr.possystembackend.proformav2.infrastructure.adapter.input.dto.*;
import com.paulfernandosr.possystembackend.proformav2.infrastructure.adapter.output.model.*;
import com.paulfernandosr.possystembackend.salev2.application.*;
import com.paulfernandosr.possystembackend.salev2.domain.model.*;
import com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.input.dto.*;
import com.paulfernandosr.possystembackend.stockreservation.domain.port.output.ProductStockReservationRepository;
import com.paulfernandosr.possystembackend.user.domain.User;
import com.paulfernandosr.possystembackend.user.domain.port.output.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import java.math.BigDecimal;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AmazonProformaFlowTest {
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"170101,CONTADO,NO_GRAVADA,false", "210308,CONTADO,NO_GRAVADA,false",
            "210308,CREDITO,NO_GRAVADA,true", "170101,CREDITO,GRAVADA,true", "170101,CONTADO,GRAVADA,true"})
    void savesGiftsWithDeclarationAndExistingReservations(String deliveryUbigeo, PaymentType paymentType,
                                                         TaxStatus taxStatus, boolean mixed) throws Exception {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "seller",null,List.of(new SimpleGrantedAuthority("MANAGE_SALES"))));
        try {
            Map<Class<?>,Object> deps = new HashMap<>();
            var constructor = CreateProformaV2Service.class.getDeclaredConstructors()[0];
            Object[] args = Arrays.stream(constructor.getParameterTypes()).map(type -> deps.computeIfAbsent(type,
                t -> t == ProformaGiftValidation.class ? new ProformaGiftValidation(new FiscalGiftPolicy(true, true, code -> java.util.Set.of("170101", "250101", "210308").contains(code))) : mock(t))).toArray();
            var service = (CreateProformaV2Service)constructor.newInstance(args);
            when(((UserRepository)deps.get(UserRepository.class)).findByUsername("seller")).thenReturn(Optional.of(new User(7L)));
            when(((DocumentSeriesRepositoryV2)deps.get(DocumentSeriesRepositoryV2.class)).lock("PROFORMA","PF"))
                .thenReturn(com.paulfernandosr.possystembackend.proformav2.infrastructure.adapter.output.model.LockedDocumentSeries.builder().id(1L).nextNumber(10L).build());
            when(((com.paulfernandosr.possystembackend.proformav2.domain.port.output.ProductSnapshotRepository)deps.get(
                com.paulfernandosr.possystembackend.proformav2.domain.port.output.ProductSnapshotRepository.class)).getById(10L))
                .thenReturn(com.paulfernandosr.possystembackend.proformav2.infrastructure.adapter.output.model.ProductSnapshot.builder()
                    .id(10L).sku("G10").name("Panetón").facturableSunat(true).affectsStock(true).manageBySerial(false).giftAllowed(true).build());
            var repository = (ProformaRepository)deps.get(ProformaRepository.class);
            when(((com.paulfernandosr.possystembackend.proformav2.domain.port.output.ProductSnapshotRepository)deps.get(
                com.paulfernandosr.possystembackend.proformav2.domain.port.output.ProductSnapshotRepository.class)).getById(20L))
                .thenReturn(com.paulfernandosr.possystembackend.proformav2.infrastructure.adapter.output.model.ProductSnapshot.builder()
                    .id(20L).sku("N20").name("Repuesto").priceA(new BigDecimal("100")).facturableSunat(true).affectsStock(true).manageBySerial(false).build());
            when(repository.create(any())).thenAnswer(call -> { Proforma p=call.getArgument(0);p.setId(20L);return p; });
            var context=FiscalGiftContext.builder().affectationCode(taxStatus == TaxStatus.GRAVADA ? "31" : "21").amazonConfirmed(true)
                .deliveryUbigeo(deliveryUbigeo).deliveryAddress("Dirección real de entrega confirmada").build();
            var request=CreateProformaV2Request.builder().stationId(1L).createdBy(7L).series("PF").priceList('A')
                .issueDate("2026-11-28").customerId(80L).customerName("Cliente").taxStatus(taxStatus).igvRate(new BigDecimal("18"))
                .paymentType(paymentType).creditDays(paymentType == PaymentType.CREDITO ? 15 : null)
                .dueDate(paymentType == PaymentType.CREDITO ? "2026-12-13" : null).giftContext(context).items(new ArrayList<>(List.of(CreateProformaV2Request.Item.builder()
                    .productId(10L).quantity("2").lineKind(LineKind.OBSEQUIO).giftReason("Entrega gratuita")
                    .giftReferenceUnitValue(new BigDecimal("30")).build()))).build();
            if (mixed) request.getItems().add(CreateProformaV2Request.Item.builder().productId(20L).quantity("1")
                    .lineKind(LineKind.VENDIDO).unitPriceOverride(new BigDecimal("100")).build());
            var response=service.create(request,"seller");
            assertThat(response.getTotal()).isEqualByComparingTo(mixed ? (taxStatus == TaxStatus.GRAVADA ? "118" : "100") : "0");
            assertThat(response.getGiftContext()).isEqualTo(context);
            assertThat(response.getItems().getFirst().getUnitPrice()).isEqualByComparingTo("0");
            verify((ProductStockReservationRepository)deps.get(ProductStockReservationRepository.class)).replaceActiveForProforma(20L,7L);
        } finally { SecurityContextHolder.clearContext(); }
    }

    @Test void conversionInheritsTheSavedDeclarationWithoutChoosingAnotherFiscalCode() {
        var proformas=mock(ProformaRepository.class);
        var items=mock(ProformaItemRepository.class);
        var products=mock(com.paulfernandosr.possystembackend.proformav2.domain.port.output.ProductSnapshotRepository.class);
        var sales=mock(CreateSaleV2Service.class);
        var context=FiscalGiftContext.builder().affectationCode("21").amazonConfirmed(true)
                .deliveryUbigeo("210308").deliveryAddress("Dirección de entrega en Ollachea").build();
        var p=Proforma.builder().id(20L).number(100L).status(ProformaStatus.PENDIENTE).priceList('A').currency("PEN")
                .taxStatus("NO_GRAVADA").paymentType(PaymentType.CONTADO).total(BigDecimal.ZERO).giftContext(context).build();
        when(proformas.lockByNumber(100L)).thenReturn(Optional.of(p));
        when(items.findByProformaId(20L)).thenReturn(List.of(ProformaItem.builder().productId(10L).lineNumber(1)
            .quantity(BigDecimal.ONE).unitPrice(BigDecimal.ZERO).lineKind(LineKind.OBSEQUIO).facturableSunat(true)
            .giftReason("Entrega").giftReferenceUnitValue(BigDecimal.TEN).build()));
        when(products.getById(10L)).thenReturn(com.paulfernandosr.possystembackend.proformav2.infrastructure.adapter.output.model.ProductSnapshot.builder().id(10L).manageBySerial(false).build());
        when(sales.create(any(),eq("seller"))).thenReturn(SaleV2DocumentResponse.builder().saleId(50L).build());
        new ConvertProformaToSaleV2Service(proformas,items,products,sales).convert(100L,
            ConvertProformaV2Request.builder().docType(DocType.BOLETA).series("B001").build(),"seller");
        verify(sales).create(argThat(r -> context.equals(r.getGiftContext()) && r.getTaxStatus()==TaxStatus.NO_GRAVADA
            && r.getPayment() == null && r.getItems().getFirst().getGiftReferenceUnitValue().compareTo(BigDecimal.TEN)==0),eq("seller"));
    }
}
