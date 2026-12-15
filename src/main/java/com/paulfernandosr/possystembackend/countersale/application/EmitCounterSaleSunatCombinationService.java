package com.paulfernandosr.possystembackend.countersale.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.paulfernandosr.possystembackend.common.infrastructure.sunat.SunatCodeInferer;
import com.paulfernandosr.possystembackend.common.infrastructure.sunat.SunatProductCodeValidator;
import com.paulfernandosr.possystembackend.countersale.domain.exception.InvalidCounterSaleException;
import com.paulfernandosr.possystembackend.countersale.domain.port.input.EmitCounterSaleSunatCombinationUseCase;
import com.paulfernandosr.possystembackend.countersale.infrastructure.adapter.input.dto.*;
import com.paulfernandosr.possystembackend.sale.infrastructure.adapter.output.sunat.DocumentRequest;
import com.paulfernandosr.possystembackend.sale.infrastructure.adapter.output.sunat.SunatProps;
import com.paulfernandosr.possystembackend.salev2.domain.port.input.EmitSaleV2ToSunatUseCase;
import com.paulfernandosr.possystembackend.salev2.domain.port.output.SalePaymentRepository;
import com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.input.dto.SaleV2SunatEmissionResponse;
import com.paulfernandosr.possystembackend.salev2.domain.port.output.SaleV2Repository;
import com.paulfernandosr.possystembackend.user.domain.User;
import com.paulfernandosr.possystembackend.user.domain.port.output.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class EmitCounterSaleSunatCombinationService implements EmitCounterSaleSunatCombinationUseCase {

    private static final String SUCCESS_RESPONSE = "0";
    private static final String MOTORCYCLE_SUNAT_CODE = "25101801";
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final CounterSaleSunatCombinationComposer composer;
    private final UserRepository userRepository;
    private final com.paulfernandosr.possystembackend.salev2.domain.port.output.DocumentSeriesRepository saleDocumentSeriesRepository;
    private final SaleV2Repository saleV2Repository;
    private final SalePaymentRepository salePaymentRepository;
    private final RestClient sunatRestClient;
    private final SunatProps sunatProps;
    private final ObjectMapper objectMapper;
    private final JdbcClient jdbcClient;
    private final EmitSaleV2ToSunatUseCase emitSaleV2ToSunatUseCase;

    @Override
    @Transactional(noRollbackFor = Exception.class)
    public CounterSaleSunatCombinationEmitResponse emit(Long anchorCounterSaleId,
                                                        CounterSaleSunatCombinationRequest request,
                                                        String username) {
        Prepared prepared;
        try {
            prepared = prepare(anchorCounterSaleId, request, username, false);
        } catch (RuntimeException failure) {
            org.springframework.transaction.interceptor.TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            throw failure;
        }
        var result = prepared.result();
        Long generatedSaleId = prepared.saleId();
        Long nextNumber = prepared.number();
        Long comboId = prepared.comboId();
        SaleV2SunatEmissionResponse emission = emitSaleV2ToSunatUseCase.emit(generatedSaleId);
        if (emission == null) {
            String reason = "SUNAT no devolvió una respuesta. Consulte la misma venta generada.";
            updateSaleSunat(generatedSaleId, "ERROR_COMUNICACION", null, reason, null, null, null, null, LocalDateTime.now());
            markComboStatus(comboId, "ERROR_COMUNICACION", reason);
            return buildCombinationResponse(result, comboId, generatedSaleId, nextNumber, null, false, null);
        }
        if (!"ACEPTADO".equalsIgnoreCase(emission.getSunatStatus())) {
            markComboStatus(comboId, normalizeComboStatus(emission.getSunatStatus()), emission.getSunatDescription());
            return buildCombinationResponse(result, comboId, generatedSaleId, nextNumber, emission, false, null);
        }
        LocalDateTime emittedAt = emission.getEmittedAt() == null ? LocalDateTime.now() : emission.getEmittedAt();
        associateCounterSales(result, generatedSaleId, result.getSeries(), nextNumber, emittedAt);
        markComboAccepted(comboId, generatedSaleId, result.getDocType(), result.getSeries(), nextNumber, emittedAt);
        return buildCombinationResponse(result, comboId, generatedSaleId, nextNumber, emission, true, emittedAt);
    }

    private record Prepared(CounterSaleSunatCombinationComposer.ComposedResult result, Long saleId, Long number, Long comboId) {}

    private Prepared prepare(Long anchorCounterSaleId, CounterSaleSunatCombinationRequest request, String username, boolean converting) {
        CounterSaleSunatCombinationComposer.ComposedResult result = composer.compose(anchorCounterSaleId, request);
        if (!Boolean.TRUE.equals(result.getCanEmit())) {
            throw new InvalidCounterSaleException("La combinación de counter-sales no es emitible: " + result.getValidationMessages());
        }
        lockSelectedCounterSalesAndAssertAvailable(result);
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new InvalidCounterSaleException("Usuario inválido: " + username));

        com.paulfernandosr.possystembackend.salev2.domain.model.LockedDocumentSeries lockedSeries = saleDocumentSeriesRepository.lockSeries(result.getDocType(), result.getSeries());
        if (lockedSeries == null || Boolean.FALSE.equals(lockedSeries.getEnabled())) {
            throw new InvalidCounterSaleException("Serie no disponible para BOLETA: " + result.getSeries());
        }
        Long nextNumber = lockedSeries.getNextNumber();

        Long generatedSaleId = saleV2Repository.insertSale(
                result.getAnchor().getStationId(),
                converting ? null : result.getAnchor().getSaleSessionId(),
                user.getId(),
                result.getDocType(),
                result.getSeries(),
                nextNumber,
                result.getIssueDate(),
                result.getAnchor().getCurrency(),
                result.getAnchor().getExchangeRate(),
                blankIfNull(result.getAnchor().getPriceList()).isEmpty() ? "A" : result.getAnchor().getPriceList(),
                result.getCustomerId(),
                result.getCustomerDocType(),
                result.getCustomerNumber(),
                result.getCustomerName(),
                result.getCustomerAddress(),
                result.getUbigeo(),
                result.getDepartment(),
                result.getProvince(),
                result.getDistrict(),
                result.getAnchor().getTaxStatus(),
                resolveTaxReason(result.getAnchor().getTaxStatus()),
                result.getAnchor().getIgvRate(),
                result.getAnchor().getIgvIncluded(),
                "CONTADO",
                null,
                null,
                result.getNotes()
        );

        int lineNumber = 1;
        for (CounterSaleSunatCombinationComposer.SelectedLine line : result.getSelectedLines()) {
            CounterSaleItemResponse item = line.getItem();
            saleV2Repository.insertSaleItem(
                    generatedSaleId,
                    lineNumber++,
                    item.getProductId(),
                    item.getSku(),
                    item.getDescription(),
                    item.getPresentation(),
                    item.getFactor(),
                    item.getQuantity(),
                    line.getEmittedUnitPrice(),
                    BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP),
                    BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP),
                    "VENDIDO",
                    null,
                    Boolean.TRUE,
                    converting ? Boolean.TRUE.equals(item.getAffectsStock()) : Boolean.FALSE,
                    Boolean.TRUE,
                    item.getUnitCostSnapshot(),
                    item.getTotalCostSnapshot(),
                    line.getEmittedRevenueTotal()
            );
        }

        saleV2Repository.updateTotals(
                generatedSaleId,
                result.getTotals().getSubtotal(),
                BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP),
                result.getTotals().getIgv(),
                result.getTotals().getTotal(),
                BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP)
        );
        salePaymentRepository.insert(generatedSaleId, result.getPaymentMethod(), converting
                ? result.getSelectedCounterSales().stream().map(row -> nz(row.getDetail().getTotal())).reduce(BigDecimal.ZERO, BigDecimal::add)
                : result.getTotals().getTotal());
        saleDocumentSeriesRepository.incrementNextNumber(lockedSeries.getId());

        Long comboId = insertCombo(result, generatedSaleId, user);
        insertMembers(comboId, result);
        insertLines(comboId, result);

        if (converting) {
            jdbcClient.sql("UPDATE counter_sale_sunat_combo SET conversion_key = ?, conversion_request = ? WHERE id = ?")
                    .params(request.getConversionKey(), requestJson(request), comboId).update();
        }
        return new Prepared(result, generatedSaleId, nextNumber, comboId);
    }

    public record ConversionResponse(Long saleId, String docType, String series, Long number, String sunatStatus) {}

    @Transactional
    public ConversionResponse convert(Long anchorCounterSaleId, CounterSaleSunatCombinationRequest request, String username) {
        if (request == null || request.getConversionKey() == null) throw new InvalidCounterSaleException("Falta la clave de conversión.");
        Long owner = userRepository.findByUsername(username).orElseThrow(() -> new InvalidCounterSaleException("Usuario inválido.")).getId();
        jdbcClient.sql("SELECT pg_advisory_xact_lock(?)").param(owner).query(rs -> { rs.next(); return true; });
        String payload = anchorCounterSaleId + ":" + requestJson(request);
        var existing = jdbcClient.sql("""
                SELECT s.id, s.doc_type, s.series, s.number, s.sunat_status, c.conversion_request, c.anchor_counter_sale_id
                  FROM counter_sale_sunat_combo c JOIN sale s ON s.id = c.generated_sale_id
                 WHERE c.reserved_by = ? AND c.conversion_key = ?
                """).params(owner, request.getConversionKey()).query((rs, n) -> {
                    if (!(rs.getLong("anchor_counter_sale_id") + ":" + rs.getString("conversion_request")).equals(payload))
                        throw new InvalidCounterSaleException("La clave de conversión ya corresponde a otro contenido.");
                    return new ConversionResponse(rs.getLong("id"), rs.getString("doc_type"), rs.getString("series"), rs.getLong("number"), rs.getString("sunat_status"));
                }).optional();
        if (existing.isPresent()) return existing.get();
        var created = prepare(anchorCounterSaleId, request, username, true);
        return new ConversionResponse(created.saleId(), created.result().getDocType(), created.result().getSeries(), created.number(), "NO_ENVIADO");
    }

    private String requestJson(CounterSaleSunatCombinationRequest request) {
        try { return objectMapper.writeValueAsString(request); }
        catch (Exception ex) { throw new InvalidCounterSaleException("No se pudo guardar la intención de conversión."); }
    }

    private CounterSaleSunatCombinationEmitResponse buildCombinationResponse(
            CounterSaleSunatCombinationComposer.ComposedResult result,
            Long comboId,
            Long generatedSaleId,
            Long number,
            SaleV2SunatEmissionResponse emission,
            boolean accepted,
            LocalDateTime associatedAt
    ) {
        String sunatStatus = emission != null ? emission.getSunatStatus() : "ERROR_COMUNICACION";
        String sunatCode = emission != null ? emission.getSunatCode() : null;
        String sunatDescription = emission != null
                ? emission.getSunatDescription()
                : "SUNAT/PHP no devolvió respuesta para la venta diaria.";
        String hashCode = emission != null ? emission.getHashCode() : null;
        String xmlPath = emission != null ? emission.getXmlPath() : null;
        String cdrPath = emission != null ? emission.getCdrPath() : null;
        String pdfPath = emission != null ? emission.getPdfPath() : null;
        LocalDateTime emittedAt = emission != null ? emission.getEmittedAt() : null;

        return CounterSaleSunatCombinationEmitResponse.builder()
                .comboId(comboId)
                .generatedSaleId(generatedSaleId)
                .customerMode(result.getCustomerMode())
                .docType(result.getDocType())
                .series(result.getSeries())
                .number(number)
                .issueDate(result.getIssueDate())
                .customer(CounterSaleSunatCombinationCustomerResponse.builder()
                        .name(result.getCustomerName())
                        .docTypeCode(CounterSaleSunatCombinationComposer.customerDocumentCode(result))
                        .docNumber(result.getCustomerNumber())
                        .address(result.getCustomerAddress())
                        .build())
                .currency(result.getAnchor().getCurrency())
                .taxStatus(result.getAnchor().getTaxStatus())
                .igvRate(result.getAnchor().getIgvRate())
                .igvIncluded(result.getAnchor().getIgvIncluded())
                .composedSubtotal(result.getTotals().getSubtotal())
                .composedDiscountTotal(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP))
                .composedIgvAmount(result.getTotals().getIgv())
                .composedTotal(result.getTotals().getTotal())
                .totalLimit("VENTA_DIARIA".equals(result.getCustomerMode()) ? CounterSaleSunatCombinationComposer.TOTAL_LIMIT : null)
                .remainingLimit("VENTA_DIARIA".equals(result.getCustomerMode()) ? CounterSaleSunatCombinationComposer.TOTAL_LIMIT.subtract(result.getTotals().getTotal()).setScale(4, RoundingMode.HALF_UP) : null)
                .withinLimit(result.getWithinLimit())
                .associatedAt(associatedAt)
                .emission(CounterSaleSunatEmissionInfoResponse.builder()
                        .saleId(generatedSaleId)
                        .docType(result.getDocType())
                        .series(result.getSeries())
                        .number(number)
                        .sunatStatus(sunatStatus)
                        .sunatCode(sunatCode)
                        .sunatDescription(sunatDescription)
                        .hashCode(hashCode)
                        .xmlPath(xmlPath)
                        .cdrPath(cdrPath)
                        .pdfPath(pdfPath)
                        .emittedAt(emittedAt)
                        .accepted("ACEPTADO".equalsIgnoreCase(sunatStatus))
                        .rejected("RECHAZADO".equalsIgnoreCase(sunatStatus))
                        .communicationError("ERROR_COMUNICACION".equalsIgnoreCase(sunatStatus))
                        .retryable("ERROR_COMUNICACION".equalsIgnoreCase(sunatStatus) || "ERROR".equalsIgnoreCase(sunatStatus))
                        .build())
                .linkedCounterSales(result.getSelectedCounterSales().stream().map(row -> CounterSaleSunatCombinationCounterSaleResponse.builder()
                        .counterSaleId(row.getDetail().getCounterSaleId())
                        .sourceDocumentLabel("VENTANILLA " + row.getDetail().getSeries() + "-" + row.getDetail().getNumber())
                        .series(row.getDetail().getSeries())
                        .number(row.getDetail().getNumber())
                        .status(row.getDetail().getStatus())
                        .subtotal(nz(row.getDetail().getSubtotal()).setScale(4, RoundingMode.HALF_UP))
                        .discountTotal(nz(row.getDetail().getDiscountTotal()).setScale(4, RoundingMode.HALF_UP))
                        .igvAmount(nz(row.getDetail().getIgvAmount()).setScale(4, RoundingMode.HALF_UP))
                        .total(nz(row.getDetail().getTotal()).setScale(4, RoundingMode.HALF_UP))
                        .associatedToSunat(accepted)
                        .associatedSaleId(accepted ? generatedSaleId : null)
                        .associatedDocType(accepted ? result.getDocType() : null)
                        .associatedSeries(accepted ? result.getSeries() : null)
                        .associatedNumber(accepted ? number : null)
                        .associatedAt(associatedAt)
                        .linkedToSale(true)
                        .linkedSaleId(generatedSaleId)
                        .linkedDocType(result.getDocType())
                        .linkedSeries(result.getSeries())
                        .linkedNumber(number)
                        .linkedSunatStatus(sunatStatus)
                        .linkedSunatDescription(sunatDescription)
                        .linkedProcessStatus(accepted ? "ACEPTADO" : sunatStatus)
                        .linkedProcessType("DIRECT_COMBO")
                        .linkedComboId(comboId)
                        .linkedAt(associatedAt != null ? associatedAt : emittedAt)
                        .build()).toList())
                .lines(result.getSelectedLines().stream().map(line -> CounterSaleSunatCombinationLineResponse.builder()
                        .counterSaleId(line.getCounterSaleId())
                        .counterSaleItemId(line.getItem().getCounterSaleItemId())
                        .sourceDocumentLabel("VENTANILLA " + line.getCounterSale().getSeries() + "-" + line.getCounterSale().getNumber())
                        .sourceLineNumber(line.getItem().getLineNumber())
                        .productId(line.getItem().getProductId())
                        .sku(line.getItem().getSku())
                        .description(line.getItem().getDescription())
                        .quantity(line.getItem().getQuantity())
                        .originalUnitPrice(nz(line.getItem().getUnitPrice()).setScale(4, RoundingMode.HALF_UP))
                        .emittedUnitPrice(line.getEmittedUnitPrice())
                        .discountPercent(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP))
                        .discountAmount(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP))
                        .originalRevenueTotal(nz(line.getItem().getRevenueTotal()).setScale(4, RoundingMode.HALF_UP))
                        .emittedRevenueTotal(line.getEmittedRevenueTotal())
                        .build()).toList())
                .build();
    }

    private void lockSelectedCounterSalesAndAssertAvailable(
            CounterSaleSunatCombinationComposer.ComposedResult result
    ) {
        List<Long> ids = result.getSelectedCounterSales()
                .stream()
                .map(row -> row.getDetail().getCounterSaleId())
                .toList();

        if (ids.isEmpty()) {
            throw new InvalidCounterSaleException("No hay ventas de ventanilla seleccionadas para emitir.");
        }

        String placeholders = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        // Take the lock before the availability query so a waiter sees the committed
        // reservation in a fresh READ COMMITTED snapshot.
        jdbcClient.sql("SELECT id FROM counter_sale WHERE id IN (" + placeholders + ") ORDER BY id FOR UPDATE")
                .params(ids.toArray()).query(Long.class).list();

        String sql = """
            SELECT id,
                   status,
                   COALESCE(associated_to_sunat, FALSE) AS associated_to_sunat,
                   EXISTS (
                       SELECT 1
                         FROM sale_counter_sale_sunat_link l
                        WHERE l.counter_sale_id = counter_sale.id
                          AND l.sale_id IS NOT NULL
                          AND l.reservation_status IN ('PENDING', 'ERROR', 'ERROR_COMUNICACION', 'RECHAZADO', 'ACEPTADO')
                   ) AS has_accepted_sale_link,
                   EXISTS (
                       SELECT 1
                         FROM counter_sale_sunat_combo_member m
                         JOIN counter_sale_sunat_combo c ON c.id = m.combo_id
                        WHERE m.counter_sale_id = counter_sale.id
                          AND c.generated_sale_id IS NOT NULL
                          AND c.combo_status IN ('PENDING', 'ERROR', 'ERROR_COMUNICACION', 'RECHAZADO', 'ACEPTADO')
                   ) AS has_accepted_direct_combo
              FROM counter_sale
             WHERE id IN (%s)
             ORDER BY id
             FOR UPDATE
            """.formatted(placeholders);

        List<CounterSaleLockRow> rows = jdbcClient.sql(sql)
                .params(ids.toArray())
                .query((rs, rowNum) -> new CounterSaleLockRow(
                        rs.getLong("id"),
                        rs.getString("status"),
                        rs.getBoolean("associated_to_sunat"),
                        rs.getBoolean("has_accepted_sale_link"),
                        rs.getBoolean("has_accepted_direct_combo")
                ))
                .list();

        if (rows.size() != ids.size()) {
            throw new InvalidCounterSaleException("Una o más ventas de ventanilla ya no existen o no pudieron bloquearse.");
        }

        for (CounterSaleLockRow row : rows) {
            if (!"EMITIDA".equalsIgnoreCase(row.status())) {
                throw new InvalidCounterSaleException(
                        "La venta de ventanilla ya no está EMITIDA. counterSaleId=" + row.id()
                );
            }

            if (row.associatedToSunat()) {
                throw new InvalidCounterSaleException(
                        "La venta de ventanilla ya fue asociada a SUNAT. counterSaleId=" + row.id()
                );
            }

            if (row.hasAcceptedSaleLink() || row.hasAcceptedDirectCombo()) {
                throw new InvalidCounterSaleException(
                        "La venta de ventanilla ya está vinculada a una venta. Continúe desde Ventas. counterSaleId=" + row.id()
                );
            }
        }
    }

    private record CounterSaleLockRow(
            Long id,
            String status,
            boolean associatedToSunat,
            boolean hasAcceptedSaleLink,
            boolean hasAcceptedDirectCombo
    ) {
    }

    private Long insertCombo(CounterSaleSunatCombinationComposer.ComposedResult result, Long saleId, User user) {
        String sql = """
                INSERT INTO counter_sale_sunat_combo(
                  anchor_counter_sale_id, generated_sale_id,
                  doc_type, series, issue_date,
                  currency, tax_status, igv_rate, igv_included,
                  subtotal, discount_total, igv_amount, total,
                  payment_method,
                  customer_mode, customer_id, customer_doc_type, customer_doc_number, customer_name, customer_address,
                  combo_status, notes,
                  reserved_by, reserved_by_username
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', ?, ?, ?)
                RETURNING id
                """;
        return jdbcClient.sql(sql)
                .params(
                        result.getAnchor().getCounterSaleId(), saleId, result.getDocType(),
                        result.getSeries(), result.getIssueDate(),
                        result.getAnchor().getCurrency(), result.getAnchor().getTaxStatus(), (result.getAnchor().getIgvRate() == null ? new BigDecimal("18.00") : result.getAnchor().getIgvRate()), Boolean.TRUE.equals(result.getAnchor().getIgvIncluded()),
                        result.getTotals().getSubtotal(), BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP), result.getTotals().getIgv(), result.getTotals().getTotal(),
                        result.getPaymentMethod(),
                        result.getCustomerMode(), result.getCustomerId(), CounterSaleSunatCombinationComposer.customerDocumentCode(result), result.getCustomerNumber(), result.getCustomerName(), result.getCustomerAddress(),
                        result.getNotes(),
                        user.getId(), user.getUsername()
                )
                .query(Long.class)
                .single();
    }

    private void insertMembers(Long comboId, CounterSaleSunatCombinationComposer.ComposedResult result) {
        String sql = """
                INSERT INTO counter_sale_sunat_combo_member(
                  combo_id, position, counter_sale_id, counter_sale_total, counter_sale_discount_total
                ) VALUES (?, ?, ?, ?, ?)
                """;
        int position = 1;
        for (CounterSaleSunatCombinationComposer.SelectedCounterSale row : result.getSelectedCounterSales()) {
            jdbcClient.sql("""
                    INSERT INTO counter_sale_derivation_reservation(counter_sale_id, sale_id)
                    SELECT ?, generated_sale_id FROM counter_sale_sunat_combo WHERE id = ?
                    """).params(row.getCounterSaleId(), comboId).update();
            jdbcClient.sql(sql)
                    .params(comboId, position++, row.getDetail().getCounterSaleId(), nz(row.getDetail().getTotal()), nz(row.getDetail().getDiscountTotal()))
                    .update();
        }
    }

    private void insertLines(Long comboId, CounterSaleSunatCombinationComposer.ComposedResult result) {
        String sql = """
                INSERT INTO counter_sale_sunat_combo_line(
                  combo_id, counter_sale_id, counter_sale_item_id, source_line_number,
                  product_id, sku, description, quantity,
                  original_unit_price, emitted_unit_price,
                  original_revenue_total, emitted_revenue_total
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        for (CounterSaleSunatCombinationComposer.SelectedLine line : result.getSelectedLines()) {
            jdbcClient.sql(sql)
                    .params(
                            comboId,
                            line.getCounterSaleId(),
                            line.getItem().getCounterSaleItemId(),
                            line.getItem().getLineNumber(),
                            line.getItem().getProductId(),
                            line.getItem().getSku(),
                            line.getItem().getDescription(),
                            line.getItem().getQuantity(),
                            nz(line.getItem().getUnitPrice()).setScale(4, RoundingMode.HALF_UP),
                            line.getEmittedUnitPrice(),
                            nz(line.getItem().getRevenueTotal()).setScale(4, RoundingMode.HALF_UP),
                            line.getEmittedRevenueTotal()
                    )
                    .update();
        }
    }

    private void associateCounterSales(CounterSaleSunatCombinationComposer.ComposedResult result,
                                       Long saleId,
                                       String series,
                                       Long number,
                                       LocalDateTime associatedAt) {
        String sql = """
                UPDATE counter_sale
                   SET associated_to_sunat = TRUE,
                       associated_sale_id = ?,
                       associated_doc_type = ?,
                       associated_series = ?,
                       associated_number = ?,
                       associated_at = ?,
                       updated_at = NOW()
                 WHERE id = ?
                """;
        for (CounterSaleSunatCombinationComposer.SelectedCounterSale row : result.getSelectedCounterSales()) {
            jdbcClient.sql(sql)
                    .params(saleId, result.getDocType(), series, number, associatedAt, row.getDetail().getCounterSaleId())
                    .update();
        }
    }

    private void markComboAccepted(Long comboId, Long saleId, String docType, String series, Long number, LocalDateTime associatedAt) {
        String sql = """
                UPDATE counter_sale_sunat_combo
                   SET combo_status = 'ACEPTADO',
                       generated_sale_id = ?,
                       emitted_doc_type = ?,
                       emitted_series = ?,
                       emitted_number = ?,
                       associated_at = ?,
                       updated_at = NOW()
                 WHERE id = ?
                """;
        jdbcClient.sql(sql).params(saleId, docType, series, number, associatedAt, comboId).update();
    }

    private void markComboStatus(Long comboId, String status, String message) {
        String sql = """
                UPDATE counter_sale_sunat_combo
                   SET combo_status = ?,
                       error_message = ?,
                       updated_at = NOW()
                 WHERE id = ?
                """;
        jdbcClient.sql(sql).params(status, truncate(message, 4000), comboId).update();
    }

    private void updateSaleSunat(Long saleId,
                                 String status,
                                 String responseCode,
                                 String description,
                                 String hashCode,
                                 String xmlPath,
                                 String cdrPath,
                                 String pdfPath,
                                 LocalDateTime sentAt) {
        String sql = """
                UPDATE sale
                   SET sunat_status = ?,
                       sunat_response_code = ?,
                       sunat_response_description = ?,
                       sunat_hash_code = ?,
                       sunat_xml_path = ?,
                       sunat_cdr_path = ?,
                       sunat_pdf_path = ?,
                       sunat_sent_at = ?,
                       updated_at = NOW()
                 WHERE id = ?
                """;
        jdbcClient.sql(sql)
                .params(status, responseCode, truncate(description, 4000), hashCode, xmlPath, cdrPath, pdfPath, sentAt, saleId)
                .update();
    }

    private DocumentRequest buildExternalRequest(CounterSaleSunatCombinationComposer.ComposedResult result, Long number) {
        SunatProps.Business business = sunatProps.getBusiness();
        LocalDateTime emissionDateTime = LocalDateTime.now();

        return DocumentRequest.builder()
                .business(DocumentRequest.Business.builder()
                        .ruc(business.getRuc())
                        .businessName(business.getBusinessName())
                        .tradeName(business.getTradeName())
                        .taxAddress(business.getTaxAddress())
                        .ubigeo(business.getUbigeo())
                        .neighborhood(business.getNeighborhood())
                        .district(business.getDistrict())
                        .province(business.getProvince())
                        .department(business.getDepartment())
                        .mode(sunatProps.getMode())
                        .username(sunatProps.getUsername())
                        .password(sunatProps.getPassword())
                        .build())
                .customer(DocumentRequest.Customer.builder()
                        .fullName("VENTA DIARIA")
                        .documentNumber("0")
                        .entityTypeCode("0")
                        .address(result.getCustomerAddress())
                        .build())
                .sale(DocumentRequest.Sale.builder()
                        .serial(result.getSeries())
                        .number(String.valueOf(number))
                        .issueDate(result.getIssueDate().format(DATE_FORMATTER))
                        .issueTime(emissionDateTime.toLocalTime().format(TIME_FORMATTER))
                        .dueDate("")
                        .currencyId(mapCurrencyCode(result.getAnchor().getCurrency()))
                        .paymentMethodId("1")
                        .totalTaxed(totalTaxed(result).toPlainString())
                        .totalIgv(totalIgv(result).toPlainString())
                        .totalExempted(totalExempted(result).toPlainString())
                        .totalUnaffected(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP).toPlainString())
                        .globalDiscount(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP).toPlainString())
                        .documentTypeCode("03")
                        .note(defaultIfBlank(result.getNotes(), "Boleta venta diaria"))
                        .build())
                .items(result.getSelectedLines().stream().map(line -> buildExternalItem(line, result)).toList())
                .build();
    }

    private DocumentRequest.Item buildExternalItem(CounterSaleSunatCombinationComposer.SelectedLine line,
                                                   CounterSaleSunatCombinationComposer.ComposedResult result) {
        BigDecimal qty = nz(line.getItem().getQuantity());
        BigDecimal basePrice = qty.signum() == 0
                ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
                : line.getEmittedRevenueTotal().divide(qty, 6, RoundingMode.HALF_UP);
        String sunatProductCode = resolveSunatProductCode(line.getItem());
        return DocumentRequest.Item.builder()
                .product(line.getItem().getDescription())
                .quantity(qty.stripTrailingZeros().toPlainString())
                .basePrice(basePrice.toPlainString())
                .sunatCode(sunatProductCode)
                .productCode(blankIfNull(line.getItem().getSku()))
                .unitCode("NIU")
                .igvTypeCode("GRAVADA".equalsIgnoreCase(blankIfNull(result.getAnchor().getTaxStatus())) ? "10" : "20")
                .build();
    }

    private String resolveSunatProductCode(CounterSaleItemResponse item) {
        String context = "Codigo Producto SUNAT counterSaleItemId=" + item.getCounterSaleItemId();
        String configured = blankIfNull(item.getSunatProductCode()).trim();
        String category = blankIfNull(item.getProductCategory()).trim().toUpperCase();

        try {
            if (!configured.isBlank()) {
                return SunatProductCodeValidator.requireValid(configured, context);
            }
            if (category.contains("MOTOCIC") || "MOTO".equals(category) || "MOTOCICLETA".equals(category)) {
                return SunatProductCodeValidator.requireValid(MOTORCYCLE_SUNAT_CODE, context);
            }
            return SunatCodeInferer.infer(item.getDescription(), item.getProductCategory());
        } catch (Exception ex) {
            throw new InvalidCounterSaleException(
                    "No se pudo resolver Codigo Producto SUNAT valido para venta al contado. "
                            + context
                            + " producto=" + item.getDescription()
                            + " categoria=" + item.getProductCategory()
                            + ". Detalle: " + ex.getMessage()
            );
        }
    }

    private BigDecimal totalTaxed(CounterSaleSunatCombinationComposer.ComposedResult result) {
        return "GRAVADA".equalsIgnoreCase(blankIfNull(result.getAnchor().getTaxStatus()))
                ? result.getTotals().getSubtotal().setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal totalIgv(CounterSaleSunatCombinationComposer.ComposedResult result) {
        return "GRAVADA".equalsIgnoreCase(blankIfNull(result.getAnchor().getTaxStatus()))
                ? result.getTotals().getIgv().setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal totalExempted(CounterSaleSunatCombinationComposer.ComposedResult result) {
        return "NO_GRAVADA".equalsIgnoreCase(blankIfNull(result.getAnchor().getTaxStatus()))
                ? result.getTotals().getSubtotal().setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }

    private String mapCurrencyCode(String currency) {
        String value = blankIfNull(currency).trim().toUpperCase();
        if ("USD".equals(value)) return "2";
        return "1";
    }

    private String resolveTaxReason(String taxStatus) {
        return "NO_GRAVADA".equalsIgnoreCase(blankIfNull(taxStatus)) ? "EXONERADA" : null;
    }

    private String normalizeComboStatus(String sunatStatus) {
        String value = blankIfNull(sunatStatus).trim().toUpperCase();
        if ("ERROR_COMUNICACION".equals(value)) return "ERROR_COMUNICACION";
        if ("RECHAZADO".equals(value)) return "RECHAZADO";
        if ("ERROR".equals(value)) return "ERROR";
        return "ERROR";
    }

    private String textValue(JsonNode node, String fieldName) {
        if (node == null || node.isMissingNode() || node.isNull()) return null;
        JsonNode child = node.path(fieldName);
        if (child.isMissingNode() || child.isNull()) return null;
        return child.asText();
    }

    private String extractHashCode(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) return null;
        if (node.isArray()) {
            for (JsonNode item : node) {
                if (item != null && !item.isNull()) {
                    String value = item.asText();
                    if (value != null && !value.trim().isEmpty()) return value;
                }
            }
            return null;
        }
        if (node.isObject()) {
            JsonNode codeNode = node.path("codigo");
            if (!codeNode.isMissingNode() && !codeNode.isNull()) return codeNode.asText();
            JsonNode hashNode = node.path("hash");
            if (!hashNode.isMissingNode() && !hashNode.isNull()) return hashNode.asText();
        }
        String value = node.asText();
        return value == null || value.trim().isEmpty() ? null : value;
    }

    private String defaultIfBlank(String value, String defaultValue) {
        return value == null || value.trim().isEmpty() ? defaultValue : value;
    }

    private String blankIfNull(String value) {
        return value == null ? "" : value;
    }

    private BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private String truncate(String value, int max) {
        if (value == null) return null;
        return value.length() <= max ? value : value.substring(0, max);
    }
}
