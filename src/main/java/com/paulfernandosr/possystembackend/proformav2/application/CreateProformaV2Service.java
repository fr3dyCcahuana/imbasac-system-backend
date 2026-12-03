package com.paulfernandosr.possystembackend.proformav2.application;

import com.paulfernandosr.possystembackend.customer.application.CustomerAddressContactGuard;
import com.paulfernandosr.possystembackend.proformav2.domain.CustomerLocationSnapshot;
import com.paulfernandosr.possystembackend.proformav2.domain.Proforma;
import com.paulfernandosr.possystembackend.proformav2.domain.ProformaItem;
import com.paulfernandosr.possystembackend.proformav2.domain.exception.InvalidProformaV2Exception;
import com.paulfernandosr.possystembackend.proformav2.domain.model.ProformaStatus;
import com.paulfernandosr.possystembackend.proformav2.domain.port.input.CreateProformaV2UseCase;
import com.paulfernandosr.possystembackend.proformav2.domain.port.output.DocumentSeriesRepositoryV2;
import com.paulfernandosr.possystembackend.proformav2.domain.port.output.ProductSnapshotRepository;
import com.paulfernandosr.possystembackend.proformav2.domain.port.output.ProformaItemRepository;
import com.paulfernandosr.possystembackend.proformav2.domain.port.output.ProformaRepository;
import com.paulfernandosr.possystembackend.proformav2.infrastructure.adapter.input.dto.CreateProformaV2Request;
import com.paulfernandosr.possystembackend.proformav2.infrastructure.adapter.input.dto.ProformaV2Response;
import com.paulfernandosr.possystembackend.proformav2.infrastructure.adapter.output.model.LockedDocumentSeries;
import com.paulfernandosr.possystembackend.proformav2.infrastructure.adapter.output.model.ProductSnapshot;
import com.paulfernandosr.possystembackend.productoffer.application.ProductBasicOfferPriceResolver;
import com.paulfernandosr.possystembackend.role.domain.RoleName;
import com.paulfernandosr.possystembackend.salev2.domain.model.PaymentType;
import com.paulfernandosr.possystembackend.salev2.domain.model.TaxStatus;
import com.paulfernandosr.possystembackend.stockreservation.domain.port.output.ProductStockReservationRepository;
import com.paulfernandosr.possystembackend.user.domain.User;
import com.paulfernandosr.possystembackend.user.domain.port.output.UserRepository;
import com.paulfernandosr.possystembackend.salev2.domain.model.LineKind;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class CreateProformaV2Service implements CreateProformaV2UseCase {

    private static final BigDecimal PRICE_C_MIN_TOTAL = new BigDecimal("2000.00");

    private final DocumentSeriesRepositoryV2 documentSeriesRepository;
    private final ProformaRepository proformaRepository;
    private final ProformaItemRepository proformaItemRepository;
    private final ProductSnapshotRepository productSnapshotRepository;
    private final UserRepository userRepository;
    private final ProductStockReservationRepository productStockReservationRepository;
    private final ProformaGiftValidation giftValidation;
    private final ProductBasicOfferPriceResolver productBasicOfferPriceResolver;
    private final CustomerAddressContactGuard customerAddressContactGuard;

    @Override
    @Transactional
    public ProformaV2Response create(CreateProformaV2Request request, String actorUsername) {
        validateRequest(request);
        User actor = resolveActor(actorUsername, request.getCreatedBy());
        Long createdBy = actor != null && actor.getId() != null ? actor.getId() : request.getCreatedBy();

        LockedDocumentSeries series = documentSeriesRepository.lock(
                "PROFORMA",
                request.getSeries()
        );

        long number = series.getNextNumber();
        documentSeriesRepository.incrementNextNumber(series.getId());

        LocalDate issueDate = (request.getIssueDate() == null || request.getIssueDate().isBlank())
                ? LocalDate.now()
                : LocalDate.parse(request.getIssueDate());

        // --- Config tributaria (persistida para impresión y coherencia convert->sale) ---
        TaxStatus taxStatus = request.getTaxStatus() != null ? request.getTaxStatus() : TaxStatus.NO_GRAVADA;
        BigDecimal igvRate = request.getIgvRate() != null ? request.getIgvRate() : new BigDecimal("18.00");

        boolean igvIncluded = Boolean.TRUE.equals(request.getIgvIncluded());
        if (taxStatus != TaxStatus.GRAVADA) {
            igvIncluded = false;
        }

        List<ProformaItem> items = new ArrayList<>();

        // Totales documento:
        BigDecimal subtotalBase = BigDecimal.ZERO;     // BASE imponible
        BigDecimal discountTotal = BigDecimal.ZERO;   // descuento aplicado (sobre gross si igvIncluded=true)
        BigDecimal igvAmount = BigDecimal.ZERO;       // IGV total
        BigDecimal total = BigDecimal.ZERO;           // TOTAL final

        int line = 1;
        for (CreateProformaV2Request.Item reqItem : request.getItems()) {

            ProductSnapshot p = productSnapshotRepository.getById(reqItem.getProductId());
            if (p == null) {
                throw new InvalidProformaV2Exception("Producto no encontrado: " + reqItem.getProductId());
            }

            // ✅ Guardrail: solo MOTOR/MOTOCICLETAS pueden ser manage_by_serial=true
            if (Boolean.TRUE.equals(p.getManageBySerial())) {
                String cat = p.getCategory();
                if (cat == null || (!cat.equalsIgnoreCase("MOTOR") && !cat.equalsIgnoreCase("MOTOCICLETAS"))) {
                    throw new InvalidProformaV2Exception(
                            "Producto inválido: manage_by_serial=true solo aplica a categoría MOTOR/MOTOCICLETAS. " +
                                    "SKU=" + p.getSku() + ", category=" + cat
                    );
                }
            }

            BigDecimal qty = new BigDecimal(reqItem.getQuantity());
            if (qty.compareTo(BigDecimal.ZERO) <= 0) {
                throw new InvalidProformaV2Exception("Cantidad inválida en línea " + line);
            }

            // ✅ Serializados (MOTOR/MOTOCICLETAS): la cantidad debe ser entera (cada unidad es única)
            if (Boolean.TRUE.equals(p.getManageBySerial())) {
                if (qty.stripTrailingZeros().scale() > 0) {
                    throw new InvalidProformaV2Exception(
                            "Cantidad debe ser entera para productos serializados (MOTOR/MOTOCICLETAS). SKU=" + p.getSku()
                    );
                }
            }

            boolean gift = reqItem.getLineKind() == LineKind.OBSEQUIO;
            if (gift) {
                giftValidation.validate(p, qty, reqItem.getGiftReason(), reqItem.getGiftReferenceUnitValue(),
                        parseOrZero(reqItem.getDiscountPercent()));
            } else if (reqItem.getGiftReferenceUnitValue() != null) {
                throw new InvalidProformaV2Exception("El valor referencial solo corresponde a obsequios.");
            }
            BigDecimal unitPrice = gift ? BigDecimal.ZERO : resolveUnitPrice(
                    reqItem.getUnitPriceOverride(),
                    p,
                    request.getPriceList(),
                    qty,
                    line
            );

            BigDecimal discountPercent = parseOrZero(reqItem.getDiscountPercent());
            if (discountPercent.compareTo(BigDecimal.ZERO) < 0) {
                throw new InvalidProformaV2Exception("Descuento inválido en línea " + line);
            }

            // gross: depende de la semántica del precio
            // - si igvIncluded=true y GRAVADA, unitPrice es FINAL (incluye IGV)
            // - si igvIncluded=false (o NO_GRAVADA), unitPrice es BASE (sin IGV)
            BigDecimal gross = qty.multiply(unitPrice).setScale(4, RoundingMode.HALF_UP);

            // descuento: sobre el "precio mostrado"
            // - si igvIncluded=true, descuento sobre precio final con IGV (cumple tu regla)
            // - si igvIncluded=false, descuento sobre base
            BigDecimal discountAmount = gross.multiply(discountPercent)
                    .divide(new BigDecimal("100"), 4, RoundingMode.HALF_UP);

            BigDecimal grossAfterDiscount = gross.subtract(discountAmount).setScale(4, RoundingMode.HALF_UP);

            BigDecimal baseLine;
            BigDecimal igvLine;

            if (taxStatus == TaxStatus.GRAVADA && igvIncluded) {
                // extraer base e IGV desde precio final
                BigDecimal divisor = BigDecimal.ONE.add(
                        igvRate.divide(new BigDecimal("100"), 10, RoundingMode.HALF_UP)
                ); // 1.18 si rate=18

                baseLine = grossAfterDiscount.divide(divisor, 4, RoundingMode.HALF_UP);
                igvLine = grossAfterDiscount.subtract(baseLine).setScale(4, RoundingMode.HALF_UP);

                subtotalBase = subtotalBase.add(baseLine);
                igvAmount = igvAmount.add(igvLine);
                total = total.add(grossAfterDiscount);
            } else if (taxStatus == TaxStatus.GRAVADA) {
                // precio sin IGV: grossAfterDiscount es BASE
                baseLine = grossAfterDiscount;
                igvLine = BigDecimal.ZERO; // se calcula a nivel documento al final

                subtotalBase = subtotalBase.add(baseLine);
            } else {
                // NO_GRAVADA: no hay IGV
                baseLine = grossAfterDiscount;
                igvLine = BigDecimal.ZERO;

                subtotalBase = subtotalBase.add(baseLine);
            }

            discountTotal = discountTotal.add(discountAmount);

            // Persistimos unitPrice y lineSubtotal con la MISMA semántica:
            // - si igvIncluded=true => unitPrice y lineSubtotal son "gross" (incluye IGV)
            // - si igvIncluded=false => unitPrice y lineSubtotal son "base"
            String resolvedDescription = resolveItemDescription(reqItem.getDescription(), p);

            System.out.println("[PROFORMA][ITEM_DESC] productId=" + p.getId()
                    + ", sku=" + p.getSku()
                    + ", productFacturableSunat=" + p.getFacturableSunat()
                    + ", requestedDescription=" + reqItem.getDescription()
                    + ", resolvedDescription=" + resolvedDescription);

            ProformaItem item = ProformaItem.builder()
                    .lineKind(gift ? LineKind.OBSEQUIO : LineKind.VENDIDO)
                    .giftReferenceUnitValue(gift ? reqItem.getGiftReferenceUnitValue() : null)
                    .giftReason(gift ? reqItem.getGiftReason().trim() : null)
                    .proformaId(null) // se setea luego
                    .lineNumber(line)
                    .productId(p.getId())
                    .sku(p.getSku())
                    .description(resolvedDescription)
                    .presentation((reqItem.getPresentation() != null && !reqItem.getPresentation().isBlank()) ? reqItem.getPresentation() : p.getPresentation())
                    .factor((reqItem.getFactor() != null && !reqItem.getFactor().isBlank()) ? new BigDecimal(reqItem.getFactor()) : p.getFactor())
                    .quantity(qty)
                    .unitPrice(money2(unitPrice))                      // snapshot (2 decimales)
                    .discountPercent(discountPercent.setScale(4, RoundingMode.HALF_UP))
                    .discountAmount(money2(discountAmount))            // 2 decimales
                    .lineSubtotal(money2(grossAfterDiscount))          // 2 decimales, semántica = gross/base según igvIncluded
                    .facturableSunat(p.getFacturableSunat())
                    .affectsStock(p.getAffectsStock())
                    .build();

            items.add(item);
            line++;
        }

        // Normalizar totales
        subtotalBase = subtotalBase.setScale(4, RoundingMode.HALF_UP);
        discountTotal = discountTotal.setScale(4, RoundingMode.HALF_UP);
        igvAmount = igvAmount.setScale(4, RoundingMode.HALF_UP);
        total = total.setScale(4, RoundingMode.HALF_UP);

        // Si es GRAVADA y NO incluye IGV, calcula IGV sobre subtotalBase
        if (taxStatus == TaxStatus.GRAVADA && !igvIncluded) {
            igvAmount = subtotalBase.multiply(igvRate)
                    .divide(new BigDecimal("100"), 4, RoundingMode.HALF_UP);
            total = subtotalBase.add(igvAmount).setScale(4, RoundingMode.HALF_UP);
        }

        // Si NO_GRAVADA, igvAmount y total
        if (taxStatus != TaxStatus.GRAVADA) {
            igvAmount = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
            total = subtotalBase.setScale(4, RoundingMode.HALF_UP);
        }

        if (!(request.getGiftContext() != null && "21".equals(request.getGiftContext().getAffectationCode())
                && total.signum() == 0)) {
            validatePriceCMinimumTotal(request.getPriceList(), total, isClientRole(actor));
        }
        validateCustomerAddressContact(request);

        PaymentType paymentType = request.getPaymentType() != null ? request.getPaymentType() : PaymentType.CONTADO;
        if (request.getGiftContext() != null || items.stream().anyMatch(i -> i.getLineKind() == LineKind.OBSEQUIO)) {
            giftValidation.validateDocument(items, paymentType, request.getGiftContext(), taxStatus);
        }
        Integer creditDays = paymentType == PaymentType.CREDITO ? request.getCreditDays() : null;
        LocalDate dueDate = (paymentType == PaymentType.CREDITO && request.getDueDate() != null && !request.getDueDate().isBlank())
                ? LocalDate.parse(request.getDueDate())
                : null;

        CustomerLocationSnapshot customerLocation = resolveCustomerLocation(request);

        Proforma proforma = Proforma.builder()
                .stationId(request.getStationId())
                .createdBy(createdBy)
                .series(request.getSeries())
                .number(number)
                .issueDate(issueDate)
                .priceList(request.getPriceList())
                .currency((request.getCurrency() == null || request.getCurrency().isBlank()) ? "PEN" : request.getCurrency())
                .taxStatus(taxStatus.name())
                .igvRate(money2(igvRate))
                .igvIncluded(igvIncluded)
                .igvAmount(money2(igvAmount))

                .customerId(request.getCustomerId())
                .customerDocType(request.getCustomerDocType())
                .customerDocNumber(request.getCustomerDocNumber())
                .customerName(request.getCustomerName())
                .customerAddress(request.getCustomerAddress())
                .customerUbigeo(customerLocation.getUbigeo())
                .customerDepartment(customerLocation.getDepartment())
                .customerProvince(customerLocation.getProvince())
                .customerDistrict(customerLocation.getDistrict())
                .paymentType(paymentType)
                .creditDays(creditDays)
                .dueDate(dueDate)
                .giftContext(request.getGiftContext())
                .notes(request.getNotes())

                .subtotal(money2(subtotalBase))
                .discountTotal(money2(discountTotal))
                .total(money2(total))

                .status(ProformaStatus.PENDIENTE)
                .build();

        Proforma created = proformaRepository.create(proforma);

        for (ProformaItem it : items) {
            it.setProformaId(created.getId());
        }
        proformaItemRepository.batchCreate(items);
        productStockReservationRepository.replaceActiveForProforma(created.getId(), createdBy);

        return ProformaMapper.toResponse(created, items);
    }

    private CustomerLocationSnapshot resolveCustomerLocation(CreateProformaV2Request request) {
        CustomerLocationSnapshot fromDb = proformaRepository.resolveCustomerLocation(
                        request.getCustomerId(),
                        request.getCustomerAddressId(),
                        request.getCustomerDocType(),
                        request.getCustomerDocNumber(),
                        request.getCustomerAddress()
                )
                .orElseGet(CustomerLocationSnapshot::new);

        return CustomerLocationSnapshot.builder()
                .ubigeo(firstText(request.getCustomerUbigeo(), fromDb.getUbigeo()))
                .department(firstText(request.getCustomerDepartment(), fromDb.getDepartment()))
                .province(firstText(request.getCustomerProvince(), fromDb.getProvince()))
                .district(firstText(request.getCustomerDistrict(), fromDb.getDistrict()))
                .build();
    }

    private String firstText(String primary, String fallback) {
        if (primary != null && !primary.isBlank()) {
            return primary.trim();
        }
        if (fallback != null && !fallback.isBlank()) {
            return fallback.trim();
        }
        return null;
    }

    private String resolveItemDescription(String requestedDescription, ProductSnapshot product) {
        String fallbackName = normalizeDescription(product.getName());

        if (!Boolean.TRUE.equals(product.getFacturableSunat())) {
            String customDescription = normalizeDescription(requestedDescription);

            if (!customDescription.isBlank()) {
                return limit250(customDescription);
            }

            if (!fallbackName.isBlank()) {
                return limit250(fallbackName);
            }

            String sku = normalizeDescription(product.getSku());
            return limit250(!sku.isBlank() ? sku : "ITEM INTERNO");
        }

        return limit250(fallbackName);
    }

    private String normalizeDescription(String value) {
        return value == null ? "" : value.trim().replaceAll("\\s+", " ");
    }

    private String limit250(String value) {
        if (value == null) return "";
        return value.length() > 250 ? value.substring(0, 250) : value;
    }

    private void validateRequest(CreateProformaV2Request request) {
        if (request == null) throw new InvalidProformaV2Exception("Request requerido");
        if (request.getStationId() == null) throw new InvalidProformaV2Exception("stationId requerido");
        if (request.getCreatedBy() == null) throw new InvalidProformaV2Exception("createdBy requerido");
        if (request.getSeries() == null || request.getSeries().isBlank()) throw new InvalidProformaV2Exception("series requerido");
        if (request.getPriceList() == null) throw new InvalidProformaV2Exception("priceList requerido (A/B/C/D)");
        if (request.getItems() == null || request.getItems().isEmpty()) throw new InvalidProformaV2Exception("items requerido");

        if (request.getIgvRate() != null && request.getIgvRate().compareTo(BigDecimal.ZERO) < 0) {
            throw new InvalidProformaV2Exception("igvRate inválido");
        }

        if (request.getCreditDays() != null && request.getCreditDays() < 0) {
            throw new InvalidProformaV2Exception("creditDays inválido");
        }

        if (request.getDueDate() != null && !request.getDueDate().isBlank()) {
            try {
                LocalDate.parse(request.getDueDate());
            } catch (Exception ex) {
                throw new InvalidProformaV2Exception("dueDate inválido. Formato esperado: yyyy-MM-dd");
            }
        }

        // Normalización fiscal
        TaxStatus taxStatus = request.getTaxStatus() != null ? request.getTaxStatus() : TaxStatus.NO_GRAVADA;
        if (taxStatus != TaxStatus.GRAVADA && Boolean.TRUE.equals(request.getIgvIncluded())) {
            // NO_GRAVADA no puede tener IGV incluido
            // Puedes normalizar o rechazar; aquí rechazo para consistencia.
            throw new InvalidProformaV2Exception("igvIncluded solo es válido cuando taxStatus=GRAVADA");
        }

        for (CreateProformaV2Request.Item it : request.getItems()) {
            if (it.getProductId() == null) throw new InvalidProformaV2Exception("productId requerido en items");
            if (it.getQuantity() == null || it.getQuantity().isBlank()) throw new InvalidProformaV2Exception("quantity requerido en items");
        }
    }

    private void validateCustomerAddressContact(CreateProformaV2Request request) {
        customerAddressContactGuard
                .validateAddressPhoneForOperation(
                        request.getCustomerId(),
                        request.getCustomerAddressId(),
                        request.getCustomerDocType(),
                        request.getCustomerDocNumber(),
                        request.getCustomerAddress()
                )
                .ifPresent(message -> {
                    throw new InvalidProformaV2Exception(message);
                });
    }

    private BigDecimal resolveUnitPrice(
            BigDecimal unitPriceOverride,
            ProductSnapshot product,
            Character priceList,
            BigDecimal quantity,
            int line
    ) {
        BigDecimal unitPrice = unitPriceOverride != null
                ? unitPriceOverride
                : productBasicOfferPriceResolver.resolveLowerOfferPrice(
                        product.getId(),
                        quantity,
                        resolvePriceByList(product, priceList)
                );

        if (unitPrice == null) {
            throw new InvalidProformaV2Exception(
                    "El producto " + product.getSku() + " no tiene precio para lista " + priceList
            );
        }

        if (unitPrice.compareTo(BigDecimal.ZERO) < 0) {
            throw new InvalidProformaV2Exception("Precio unitario inválido en línea " + line);
        }

        return unitPrice;
    }

    private BigDecimal parseOrZero(String value) {
        if (value == null || value.isBlank()) return BigDecimal.ZERO;
        return new BigDecimal(value);
    }

    private BigDecimal resolvePriceByList(ProductSnapshot p, Character priceList) {
        if (priceList == null) return null;
        return switch (priceList) {
            case 'A' -> p.getPriceA();
            case 'B' -> p.getPriceB();
            case 'C' -> p.getPriceC();
            case 'D' -> p.getPriceD();
            default -> null;
        };
    }

    /**
     * Dinero para persistencia/impresión: 2 decimales
     */
    private BigDecimal money2(BigDecimal v) {
        if (v == null) return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private void validatePriceCMinimumTotal(Character priceList, BigDecimal total, boolean clientRole) {
        if (!clientRole) {
            return;
        }

        if (priceList == null || Character.toUpperCase(priceList) != 'C') {
            return;
        }

        BigDecimal normalizedTotal = total == null ? BigDecimal.ZERO : total;
        if (normalizedTotal.compareTo(PRICE_C_MIN_TOTAL) < 0) {
            throw new InvalidProformaV2Exception(
                    "Precio C requiere un mínimo de S/ 2000.00 para registrar la proforma."
            );
        }
    }

    private User resolveActor(String actorUsername, Long fallbackUserId) {
        if (actorUsername != null && !actorUsername.isBlank()) {
            return userRepository.findByUsername(actorUsername.trim())
                    .orElseThrow(() -> new InvalidProformaV2Exception("Usuario autenticado no encontrado: " + actorUsername));
        }

        if (fallbackUserId != null) {
            return userRepository.findById(fallbackUserId).orElse(null);
        }

        return null;
    }

    private boolean isClientRole(User user) {
        return user != null
                && user.getRole() != null
                && RoleName.CLIENTE.equals(user.getRole().getName());
    }
}
