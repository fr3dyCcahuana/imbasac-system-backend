package com.paulfernandosr.possystembackend.proformav2.application;

import com.paulfernandosr.possystembackend.proformav2.domain.ProformaItem;
import com.paulfernandosr.possystembackend.proformav2.domain.exception.InvalidProformaV2Exception;
import com.paulfernandosr.possystembackend.proformav2.infrastructure.adapter.output.model.ProductSnapshot;
import com.paulfernandosr.possystembackend.salev2.application.FiscalGiftPolicy;
import com.paulfernandosr.possystembackend.salev2.domain.exception.InvalidSaleV2Exception;
import com.paulfernandosr.possystembackend.salev2.domain.model.LineKind;
import com.paulfernandosr.possystembackend.salev2.domain.model.PaymentType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import java.math.BigDecimal;
import java.util.List;

@Component
@RequiredArgsConstructor
class ProformaGiftValidation {
    private final FiscalGiftPolicy policy;

    void validate(ProductSnapshot product, BigDecimal quantity, String reason, BigDecimal reference, BigDecimal discount) {
        try {
            policy.validateLine(product.getGiftAllowed(), product.getFacturableSunat(), product.getAffectsStock(),
                    product.getManageBySerial(), reason, reference);
            FiscalGiftPolicy.requireValidQuantityAndBase(quantity, reference);
        } catch (InvalidSaleV2Exception e) {
            throw new InvalidProformaV2Exception(product.getSku() + " · " + e.getMessage());
        }
        if (discount.signum() != 0) {
            throw new InvalidProformaV2Exception(product.getSku() + " · Quita el descuento de la bonificación.");
        }
    }

    void validateDocument(List<ProformaItem> items, PaymentType paymentType,
            com.paulfernandosr.possystembackend.salev2.domain.model.FiscalGiftContext context,
            com.paulfernandosr.possystembackend.salev2.domain.model.TaxStatus taxStatus) {
        boolean gifts = items.stream().anyMatch(i -> i.getLineKind() == LineKind.OBSEQUIO);
        try {
            String code = policy.validateContext(context, taxStatus, gifts);
            if (!gifts) return;
            BigDecimal payable = items.stream().map(ProformaItem::getLineSubtotal).reduce(BigDecimal.ZERO, BigDecimal::add);
            FiscalGiftPolicy.validateDocument(code, paymentType, payable, items.stream().anyMatch(i ->
                    i.getLineKind() != LineKind.OBSEQUIO && Boolean.TRUE.equals(i.getFacturableSunat())
                    && Boolean.TRUE.equals(i.getAffectsStock()) && i.getLineSubtotal().signum() > 0));
            if (FiscalGiftPolicy.AMAZON_EXEMPT_CODE.equals(code) && payable.signum() == 0
                    && items.stream().anyMatch(i -> i.getLineKind() != LineKind.OBSEQUIO)) {
                throw new InvalidSaleV2Exception("Una proforma sin cobro debe contener únicamente obsequios.");
            }
        } catch (InvalidSaleV2Exception e) { throw new InvalidProformaV2Exception(e.getMessage()); }
    }

    static void validateDocument(List<ProformaItem> items, PaymentType paymentType) {
        if (items.stream().noneMatch(i -> i.getLineKind() == LineKind.OBSEQUIO)) return;
        if (paymentType != PaymentType.CONTADO ||
                items.stream().noneMatch(i -> i.getLineKind() != LineKind.OBSEQUIO &&
                        Boolean.TRUE.equals(i.getFacturableSunat()) && Boolean.TRUE.equals(i.getAffectsStock())
                        && i.getLineSubtotal().signum() > 0)) {
            throw new InvalidProformaV2Exception("Selecciona Contado e incluye un bien facturable con importe a cobrar junto al obsequio.");
        }
    }
}
