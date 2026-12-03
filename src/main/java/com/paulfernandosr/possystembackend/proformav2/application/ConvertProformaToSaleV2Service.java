package com.paulfernandosr.possystembackend.proformav2.application;

import com.paulfernandosr.possystembackend.proformav2.domain.Proforma;
import com.paulfernandosr.possystembackend.proformav2.domain.ProformaItem;
import com.paulfernandosr.possystembackend.proformav2.domain.exception.InvalidProformaV2Exception;
import com.paulfernandosr.possystembackend.proformav2.domain.model.ProformaStatus;
import com.paulfernandosr.possystembackend.proformav2.domain.port.input.ConvertProformaToSaleV2UseCase;
import com.paulfernandosr.possystembackend.proformav2.domain.port.output.ProformaItemRepository;
import com.paulfernandosr.possystembackend.proformav2.domain.port.output.ProformaRepository;
import com.paulfernandosr.possystembackend.proformav2.domain.port.output.ProductSnapshotRepository;
import com.paulfernandosr.possystembackend.proformav2.infrastructure.adapter.input.dto.ConvertProformaV2Request;
import com.paulfernandosr.possystembackend.proformav2.infrastructure.adapter.input.dto.ConvertProformaV2Response;
import com.paulfernandosr.possystembackend.proformav2.infrastructure.adapter.output.model.ProductSnapshot;
import com.paulfernandosr.possystembackend.salev2.application.CreateSaleV2Service;
import com.paulfernandosr.possystembackend.salev2.domain.model.*;
import com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.input.dto.SaleV2CreateRequest;
import com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.input.dto.SaleV2DocumentResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;

@Service
@RequiredArgsConstructor
public class ConvertProformaToSaleV2Service implements ConvertProformaToSaleV2UseCase {

    private final ProformaRepository proformaRepository;
    private final ProformaItemRepository proformaItemRepository;
    private final ProductSnapshotRepository productSnapshotRepository;
    private final CreateSaleV2Service createSaleV2Service;

    @Override
    @Transactional
    public ConvertProformaV2Response convert(Long proformaNumber, ConvertProformaV2Request request, String username) {

        if (request == null) throw new InvalidProformaV2Exception("Request requerido");
        if (request.getDocType() == null) throw new InvalidProformaV2Exception("docType requerido");
        if (request.getSeries() == null || request.getSeries().isBlank()) throw new InvalidProformaV2Exception("series requerido");

        Proforma p = proformaRepository.lockByNumber(proformaNumber)
                .orElseThrow(() -> new InvalidProformaV2Exception("Proforma no encontrada con número: " + proformaNumber));

        if (p.getStatus() != ProformaStatus.PENDIENTE) {
            throw new InvalidProformaV2Exception("La proforma no está PENDIENTE. Estado actual: " + p.getStatus());
        }

        List<ProformaItem> items = proformaItemRepository.findByProformaId(p.getId());
        if (items.isEmpty()) {
            throw new InvalidProformaV2Exception("La proforma no tiene items");
        }

        // Heredar impuestos desde PROFORMA
        TaxStatus taxStatus = (p.getTaxStatus() == null || p.getTaxStatus().isBlank())
                ? TaxStatus.NO_GRAVADA
                : TaxStatus.valueOf(p.getTaxStatus());

        BigDecimal igvRate = (p.getIgvRate() == null) ? new BigDecimal("18.00") : p.getIgvRate();

        boolean igvIncluded = Boolean.TRUE.equals(p.getIgvIncluded()) && taxStatus == TaxStatus.GRAVADA;

        // Si el request manda algo distinto, lo rechazamos (coherencia)
        if (request.getTaxStatus() != null && request.getTaxStatus() != taxStatus) {
            throw new InvalidProformaV2Exception("La venta debe heredar taxStatus de la proforma. Proforma=" + taxStatus + ", request=" + request.getTaxStatus());
        }
        if (request.getIgvRate() != null && request.getIgvRate().compareTo(igvRate) != 0) {
            throw new InvalidProformaV2Exception("La venta debe heredar igvRate de la proforma. Proforma=" + igvRate + ", request=" + request.getIgvRate());
        }

        Map<Integer, List<Long>> serialsByLine = new HashMap<>();
        if (request.getSerials() != null) {
            for (ConvertProformaV2Request.LineSerials ls : request.getSerials()) {
                if (ls.getLineNumber() == null) continue;
                serialsByLine.put(ls.getLineNumber(), ls.getSerialUnitIds() == null ? List.of() : ls.getSerialUnitIds());
            }
        }

        // ✅ Validación de seriales: solo MOTOR/MOTOCICLETAS con manage_by_serial=true requieren IDs
        validateSerials(items, serialsByLine);

        PaymentType paymentType = request.getPaymentType() != null
                ? request.getPaymentType()
                : (p.getPaymentType() != null ? p.getPaymentType() : PaymentType.CONTADO);

        Integer creditDays = paymentType == PaymentType.CREDITO
                ? (request.getCreditDays() != null ? request.getCreditDays() : p.getCreditDays())
                : null;

        LocalDate dueDate = null;
        if (paymentType == PaymentType.CREDITO) {
            if (request.getDueDate() != null && !request.getDueDate().isBlank()) {
                dueDate = LocalDate.parse(request.getDueDate());
            } else {
                dueDate = p.getDueDate();
            }
        }

        SaleV2CreateRequest saleReq = SaleV2CreateRequest.builder()
                .stationId(p.getStationId())
                .docType(request.getDocType())
                .series(request.getSeries())
                .issueDate(LocalDate.now()) // emisión real de la venta
                .currency(p.getCurrency())
                .exchangeRate(null)
                .priceList(PriceList.valueOf(String.valueOf(p.getPriceList())))
                .customerId(p.getCustomerId())
                .customerDocType(p.getCustomerDocType())
                .customerDocNumber(p.getCustomerDocNumber())
                .customerName(p.getCustomerName())
                .customerAddress(p.getCustomerAddress())
                .giftContext(p.getGiftContext())
                .taxStatus(taxStatus)
                .taxReason(null)
                .igvRate(igvRate)
                .igvIncluded(igvIncluded)
                .paymentType(paymentType)
                .creditDays(creditDays)
                .dueDate(dueDate)
                .notes(p.getNotes())
                // La venta desde proforma se resuelve por NÚMERO visible.
                // CreateSaleV2Service bloqueará por p.number y guardará relación por p.id.
                .sourceProformaNumber(p.getNumber())
                .stockReservationReassignments(request.getStockReservationReassignments())
                .items(mapItems(items, serialsByLine, request.getDocType()))
                .payment(null)
                .build();

        // Pago CONTADO: se requiere method
        boolean freeTransfer = p.getGiftContext() != null && "21".equals(p.getGiftContext().getAffectationCode())
                && p.getTotal() != null && p.getTotal().signum() == 0
                && items.stream().allMatch(i -> i.getLineKind() == com.paulfernandosr.possystembackend.salev2.domain.model.LineKind.OBSEQUIO);
        if (paymentType == PaymentType.CONTADO && !freeTransfer) {
            PaymentMethod method = request.getMethod() != null ? request.getMethod() : PaymentMethod.EFECTIVO;
            saleReq.setPayment(SaleV2CreateRequest.Payment.builder().method(method).build());
        }

        SaleV2DocumentResponse createdSale = createSaleV2Service.create(saleReq, username);

        // No insertar sale_reference ni cambiar estado aquí.
        // CreateSaleV2Service centraliza la conversión y actualiza:
        // sale.source_proforma_id, sale_reference y proforma.converted_sale_id/status.

        return ConvertProformaV2Response.builder()
                .proformaId(p.getId())
                .proformaStatus(ProformaStatus.CONVERTIDA.name())
                .saleId(createdSale.getSaleId())
                .saleDocType(createdSale.getDocType() != null ? createdSale.getDocType().name() : null)
                .saleSeries(createdSale.getSeries())
                .saleNumber(createdSale.getNumber())
                .build();
    }

    private List<SaleV2CreateRequest.Item> mapItems(
            List<ProformaItem> items,
            Map<Integer, List<Long>> serialsByLine,
            DocType targetDocType
    ) {
        List<SaleV2CreateRequest.Item> result = new ArrayList<>();

        boolean allowDiscount = (targetDocType == DocType.SIMPLE);

        for (ProformaItem it : items) {

            BigDecimal qty = it.getQuantity() == null ? BigDecimal.ZERO : it.getQuantity();

            BigDecimal unitPriceOverride;
            BigDecimal discountPercent;

            if (allowDiscount) {
                // SIMPLE: conserva descuento y precio snapshot
                unitPriceOverride = it.getUnitPrice();
                discountPercent = it.getDiscountPercent();
            } else {
                // BOLETA/FACTURA: descuento debe ser 0.
                discountPercent = BigDecimal.ZERO;

                // Convertir descuento a precio ajustado para mantener coherencia:
                // lineSubtotal es "grossAfterDiscount" en la semántica del unitPrice de la proforma.
                if (qty.compareTo(BigDecimal.ZERO) > 0 && it.getLineSubtotal() != null) {
                    unitPriceOverride = it.getLineSubtotal().divide(qty, 4, RoundingMode.HALF_UP);
                } else {
                    unitPriceOverride = it.getUnitPrice();
                }
            }

            result.add(SaleV2CreateRequest.Item.builder()
                    .productId(it.getProductId())
                    .quantity(it.getQuantity())
                    .discountPercent(discountPercent)
                    .unitPriceOverride(unitPriceOverride)
                    .lineKind(it.getLineKind() == null ? LineKind.VENDIDO : it.getLineKind())
                    .giftReason(it.getGiftReason())
                    .giftReferenceUnitValue(it.getGiftReferenceUnitValue())
                    .serialUnitIds(serialsByLine.getOrDefault(it.getLineNumber(), null))
                    .build());
        }
        return result;
    }

    private void validateSerials(List<ProformaItem> items, Map<Integer, List<Long>> serialsByLine) {
        for (ProformaItem it : items) {

            ProductSnapshot p = productSnapshotRepository.getById(it.getProductId());
            if (p == null) {
                throw new InvalidProformaV2Exception("Producto no encontrado: " + it.getProductId());
            }
            boolean serializable = Boolean.TRUE.equals(p.getManageBySerial());

            List<Long> serialIds = serialsByLine.get(it.getLineNumber());

            // Si NO es serializable, no debe venir serialUnitIds
            if (!serializable) {
                if (serialIds != null && !serialIds.isEmpty()) {
                    throw new InvalidProformaV2Exception(
                            "No se pueden asignar seriales a un producto no serializado. " +
                                    "SKU=" + p.getSku() + ", line=" + it.getLineNumber()
                    );
                }
                continue;
            }

            // Guardrail: solo MOTOR/MOTOCICLETAS pueden ser serializados
            String cat = p.getCategory();
            if (cat == null || (!cat.equalsIgnoreCase("MOTOR") && !cat.equalsIgnoreCase("MOTOCICLETAS"))) {
                throw new InvalidProformaV2Exception(
                        "Producto inválido: manage_by_serial=true solo aplica a categoría MOTOR/MOTOCICLETAS. " +
                                "SKU=" + p.getSku() + ", category=" + cat
                );
            }

            // Cantidad debe ser entera y debe coincidir con la cantidad de seriales
            if (it.getQuantity() == null || it.getQuantity().compareTo(BigDecimal.ZERO) <= 0) {
                throw new InvalidProformaV2Exception("Cantidad inválida en línea " + it.getLineNumber());
            }
            if (it.getQuantity().stripTrailingZeros().scale() > 0) {
                throw new InvalidProformaV2Exception(
                        "Cantidad debe ser entera para productos serializados. SKU=" + p.getSku() + ", line=" + it.getLineNumber()
                );
            }

            int expected;
            try {
                expected = it.getQuantity().intValueExact();
            } catch (ArithmeticException ex) {
                throw new InvalidProformaV2Exception(
                        "Cantidad inválida para producto serializado. SKU=" + p.getSku() + ", line=" + it.getLineNumber()
                );
            }

            if (serialIds == null || serialIds.isEmpty()) {
                throw new InvalidProformaV2Exception(
                        "Debe enviar serialUnitIds para producto serializado. " +
                                "SKU=" + p.getSku() + ", line=" + it.getLineNumber()
                );
            }

            // Duplicados
            Set<Long> uniq = new HashSet<>(serialIds);
            if (uniq.size() != serialIds.size()) {
                throw new InvalidProformaV2Exception(
                        "serialUnitIds contiene duplicados. SKU=" + p.getSku() + ", line=" + it.getLineNumber()
                );
            }

            if (serialIds.size() != expected) {
                throw new InvalidProformaV2Exception(
                        "La cantidad de serialUnitIds no coincide con quantity. " +
                                "SKU=" + p.getSku() + ", line=" + it.getLineNumber() + ", quantity=" + expected + ", serials=" + serialIds.size()
                );
            }
        }
    }
}
