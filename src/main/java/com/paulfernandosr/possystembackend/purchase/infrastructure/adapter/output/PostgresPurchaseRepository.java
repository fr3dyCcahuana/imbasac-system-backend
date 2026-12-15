package com.paulfernandosr.possystembackend.purchase.infrastructure.adapter.output;

import com.paulfernandosr.possystembackend.common.domain.Page;
import com.paulfernandosr.possystembackend.common.domain.Pageable;
import com.paulfernandosr.possystembackend.common.infrastructure.mapper.QueryMapper;
import com.paulfernandosr.possystembackend.purchase.domain.*;
import com.paulfernandosr.possystembackend.purchase.domain.exception.DuplicatePurchaseDocumentException;
import com.paulfernandosr.possystembackend.purchase.domain.port.output.PurchaseRepository;
import com.paulfernandosr.possystembackend.purchase.domain.model.SerialRecoveryState;
import com.paulfernandosr.possystembackend.purchase.infrastructure.adapter.output.mapper.PurchaseItemRowMapper;
import com.paulfernandosr.possystembackend.purchase.infrastructure.adapter.output.mapper.PurchaseRowMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

@Repository
@RequiredArgsConstructor
public class PostgresPurchaseRepository implements PurchaseRepository {

    private final JdbcClient jdbcClient;

    @Override
    public SerialRecoveryState lockSerialRecoveryState(Long itemId, Long productId) {
        BigDecimal stock=jdbcClient.sql("SELECT quantity_on_hand FROM product_stock WHERE product_id=:product FOR UPDATE")
                .param("product",productId).query(BigDecimal.class).optional().orElse(BigDecimal.ZERO);
        // Only untouched, traceable inbound quantities qualify for automatic recovery.
        // Any later outbound requires reconciliation instead of inventing available identities.
        return jdbcClient.sql("""
            WITH original AS (
                SELECT count(*) n, COALESCE(sum(quantity_in),0) qty, min(id) first_id
                FROM product_stock_movement
                WHERE product_id=:product AND source_table='purchase_item' AND source_id=:item
                  AND movement_type='IN_PURCHASE' AND quantity_in>0
            )
            SELECT o.n,o.qty,
              (SELECT count(*) FROM product_serial_unit WHERE product_id=:product
               AND status NOT IN ('BAJA','PENDIENTE_INGRESO','VENDIDO')) identified,
              (SELECT count(*) FROM product_stock_movement m WHERE m.product_id=:product
               AND m.quantity_out>0 AND m.id>o.first_id) outbounds,
              (SELECT count(*) FROM product_stock_movement m WHERE m.product_id=:product
               AND m.source_table='purchase_item' AND m.source_id=:item AND m.movement_type<>'IN_PURCHASE') edits
            FROM original o
            """).param("product",productId).param("item",itemId).query((rs,n)->new SerialRecoveryState(
                stock,rs.getLong("identified"),rs.getLong("n"),rs.getBigDecimal("qty"),rs.getLong("outbounds"),rs.getLong("edits"))).single();
    }

    @Override
    public void recordSerialRecoveryEdit(Long purchaseId,String username,String reason) {
        jdbcClient.sql("""
            UPDATE purchase SET updated_by=:actor,updated_at=NOW(),edit_status='EDITADA',
              edit_count=COALESCE(edit_count,0)+1,last_edited_at=NOW(),last_edited_by=:actor,last_edit_reason=:reason
            WHERE id=:id
            """).param("actor",username).param("reason",reason).param("id",purchaseId).update();
    }

    @Override
    @Transactional
    public Purchase create(Purchase purchase, String username) {

        // 1) Insertar cabecera
        String insertPurchaseSql = """
    INSERT INTO purchase (
      document_type,
      document_series,
      document_number,
      issue_date,
      entry_date,
      due_date,
      currency,
      exchange_rate,
      payment_type,
      credit_days,
      supplier_ruc,
      supplier_business_name,
      supplier_address,
      igv_rate,
      igv_included,
      apply_igv_to_cost,
      discount_type,
      discount_value,
      freight_amount,
      perception_amount,
      subtotal,
      igv_amount,
      total,
      status,
      notes,
      delivery_guide_series,
      delivery_guide_number,
      delivery_guide_company,
      stock_entry_status,
      stock_loaded_at,
      stock_loaded_by,
      created_by,
      updated_by,
      created_at,
      updated_at
    )
    VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?, ?, ?, NOW(), NOW())
    RETURNING id
""";
        try {
            Long purchaseId = jdbcClient.sql(insertPurchaseSql)
                    .params(
                            purchase.getDocumentType(),
                            purchase.getDocumentSeries(),
                            purchase.getDocumentNumber(),
                            purchase.getIssueDate(),
                            purchase.getEntryDate(),
                            purchase.getDueDate(),
                            purchase.getCurrency(),
                            purchase.getExchangeRate(),
                            purchase.getPaymentType(),
                            purchase.getCreditDays(),
                            purchase.getSupplierRuc(),
                            purchase.getSupplierBusinessName(),
                            purchase.getSupplierAddress(),
                            purchase.getIgvRate(),
                            purchase.getIgvIncluded(),
                            purchase.getApplyIgvToCost(),
                            purchase.getDiscountType(),
                            purchase.getDiscountValue(),
                            purchase.getFreightAmount(),
                            purchase.getPerceptionAmount(),
                            purchase.getSubtotal(),
                            purchase.getIgvAmount(),
                            purchase.getTotal(),
                            purchase.getStatus(),
                            purchase.getNotes(),
                            purchase.getDeliveryGuideSeries(),
                            purchase.getDeliveryGuideNumber(),
                            purchase.getDeliveryGuideCompany(),
                            purchase.getStockEntryStatus(),
                            purchase.getStockLoadedAt(),
                            purchase.getStockLoadedBy(),
                            username,
                            username
                    )
                    .query(Long.class)
                    .single();

        // 2) Insertar detalle
        if (purchase.getItems() != null && !purchase.getItems().isEmpty()) {
            String insertItemSql = """
                    INSERT INTO purchase_item(
                        purchase_id,
                        line_number,
                        product_id,
                        description,
                        presentation,
                        quantity,
                        unit_cost,
                        discount_percent,
                        discount_amount,
                        igv_rate,
                        igv_amount,
                        freight_allocated,
                        total_cost,
                        lot_code,
                        expiration_date
                    )
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    RETURNING id
                    """;

            for (PurchaseItem item : purchase.getItems()) {
                Long itemId = jdbcClient.sql(insertItemSql)
                        .params(
                                purchaseId,
                                item.getLineNumber(),
                                item.getProductId(),
                                item.getDescription(),
                                item.getPresentation(),
                                item.getQuantity(),
                                item.getUnitCost(),
                                item.getDiscountPercent(),
                                item.getDiscountAmount(),
                                item.getIgvRate(),
                                item.getIgvAmount(),
                                item.getFreightAllocated(),
                                item.getTotalCost(),
                                item.getLotCode(),
                                item.getExpirationDate()
                        )
                        .query(Long.class)
                        .single();

                item.setId(itemId);
                item.setPurchaseId(purchaseId);
            }
        }

        // 3) Devolver la compra con el ID asignado
            purchase.setId(purchaseId);
            return purchase;
        } catch (DuplicateKeyException ex) {

            String msg = ex.getMostSpecificCause() != null
                    ? ex.getMostSpecificCause().getMessage()
                    : ex.getMessage();

            if (msg != null && msg.contains("ux_purchase_doc")) {
                throw new DuplicatePurchaseDocumentException(
                        "Ya existe una compra registrada con el mismo proveedor y documento ("
                                + purchase.getSupplierRuc() + " - "
                                + purchase.getDocumentType() + " "
                                + purchase.getDocumentSeries() + "-"
                                + purchase.getDocumentNumber() + ")."
                );
            }

            throw ex;

        } catch (DataIntegrityViolationException ex) {
            throw ex;
        }
    }

    @Override
    public Page<Purchase> findPage(String query, Pageable pageable) {

        String likeParam = QueryMapper.formatAsLikeParam(query);

        String countSql = """
                SELECT COUNT(1)
                FROM purchase
                WHERE supplier_ruc ILIKE ?
                   OR supplier_business_name ILIKE ?
                   OR document_number ILIKE ?
                """;

        long totalElements = jdbcClient.sql(countSql)
                .params(likeParam, likeParam, likeParam)
                .query(Long.class)
                .single();

        int pageNumber = pageable.getNumber();
        int pageSize = pageable.getSize();
        int offset = pageNumber * pageSize;

        String dataSql = """
                SELECT
                    p.id AS purchase_id,
                    p.document_type,
                    p.document_series,
                    p.document_number,
                    p.issue_date,
                    p.entry_date,
                    p.due_date,
                    p.currency,
                    p.payment_type,
                    p.supplier_ruc,
                    p.supplier_business_name,
                    p.igv_rate,
                    p.subtotal,
                    p.igv_amount,
                    p.total,
                    p.status,
                    p.stock_entry_status,
                    p.stock_loaded_at,
                    p.stock_loaded_by,
                    p.created_by,
                    p.updated_by,
                    p.created_at,
                    p.updated_at
                FROM purchase p
                WHERE p.supplier_ruc ILIKE ?
                   OR p.supplier_business_name ILIKE ?
                   OR p.document_number ILIKE ?
                ORDER BY p.issue_date DESC, p.id DESC
                LIMIT ? OFFSET ?
                """;

        List<Purchase> purchases = jdbcClient.sql(dataSql)
                .params(likeParam, likeParam, likeParam, pageSize, offset)
                .query(new PurchaseRowMapper())
                .list();

        BigDecimal totalPages = BigDecimal.valueOf(totalElements)
                .divide(BigDecimal.valueOf(pageSize), 0, RoundingMode.CEILING);

        return Page.<Purchase>builder()
                .content(purchases)
                .number(pageNumber)
                .size(pageSize)
                .numberOfElements(purchases.size())
                .totalPages(totalPages.intValue())
                .totalElements(totalElements)
                .build();
    }

    @Override
    public Optional<Purchase> findByIdWithItems(Long purchaseId) {

        String headerSql = """
                SELECT
                    p.id AS purchase_id,
                    p.document_type,
                    p.document_series,
                    p.document_number,
                    p.issue_date,
                    p.entry_date,
                    p.due_date,
                    p.currency,
                    p.exchange_rate,
                    p.payment_type,
                    p.credit_days,
                    p.supplier_ruc,
                    p.supplier_business_name,
                    p.supplier_address,
                    p.igv_rate,
                    p.igv_included,
                    p.apply_igv_to_cost,
                    p.discount_type,
                    p.discount_value,
                    p.freight_amount,
                    p.perception_amount,
                    p.subtotal,
                    p.igv_amount,
                    p.total,
                    p.status,
                    p.notes,
                    p.stock_entry_status,
                    p.stock_loaded_at,
                    p.stock_loaded_by,
                    p.created_by,
                    p.updated_by,
                    p.created_at,
                    p.updated_at,
                    p.delivery_guide_series,
                    p.delivery_guide_number,
                    p.delivery_guide_company,
                    p.edit_status,
                    p.edit_count,
                    p.last_edited_at,
                    p.last_edited_by,
                    p.last_edit_reason
                FROM purchase p
                WHERE p.id = ?
                """;

        List<Purchase> headerList = jdbcClient.sql(headerSql)
                .param(purchaseId)
                .query(rs -> {
                    if (!rs.next()) {
                        return List.<Purchase>of();
                    }
                    Purchase purchase = Purchase.builder()
                            .id(rs.getLong("purchase_id"))
                            .documentType(rs.getString("document_type"))
                            .documentSeries(rs.getString("document_series"))
                            .documentNumber(rs.getString("document_number"))
                            .issueDate(rs.getDate("issue_date").toLocalDate())
                            .entryDate(rs.getDate("entry_date").toLocalDate())
                            .dueDate(rs.getDate("due_date") != null ? rs.getDate("due_date").toLocalDate() : null)
                            .currency(rs.getString("currency"))
                            .exchangeRate(rs.getBigDecimal("exchange_rate"))
                            .paymentType(rs.getString("payment_type"))
                            // creditDays: conservar NULL y, si es CONTADO, siempre devolver NULL
                            .creditDays(resolveCreditDays(rs.getString("payment_type"), rs.getObject("credit_days", Integer.class)))
                            .supplierRuc(rs.getString("supplier_ruc"))
                            .supplierBusinessName(rs.getString("supplier_business_name"))
                            .supplierAddress(rs.getString("supplier_address"))
                            .igvRate(rs.getBigDecimal("igv_rate"))
                            .igvIncluded(rs.getBoolean("igv_included"))
                            .applyIgvToCost(rs.getBoolean("apply_igv_to_cost"))
                            .discountType(rs.getString("discount_type"))
                            .discountValue(rs.getBigDecimal("discount_value"))
                            .freightAmount(rs.getBigDecimal("freight_amount"))
                            .perceptionAmount(rs.getBigDecimal("perception_amount"))
                            .subtotal(rs.getBigDecimal("subtotal"))
                            .igvAmount(rs.getBigDecimal("igv_amount"))
                            .total(rs.getBigDecimal("total"))
                            .status(rs.getString("status"))
                            .notes(rs.getString("notes"))
                            .stockEntryStatus(rs.getString("stock_entry_status"))
                            .stockLoadedAt(toLocalDateTime(rs.getTimestamp("stock_loaded_at")))
                            .stockLoadedBy(rs.getString("stock_loaded_by"))
                            .createdBy(rs.getString("created_by"))
                            .updatedBy(rs.getString("updated_by"))
                            .createdAt(rs.getTimestamp("created_at") != null ? rs.getTimestamp("created_at").toLocalDateTime() : null)
                            .updatedAt(rs.getTimestamp("updated_at") != null ? rs.getTimestamp("updated_at").toLocalDateTime() : null)
                            .deliveryGuideSeries(rs.getString("delivery_guide_series"))
                            .deliveryGuideNumber(rs.getString("delivery_guide_number"))
                            .deliveryGuideCompany(rs.getString("delivery_guide_company"))
                            .editStatus(rs.getString("edit_status"))
                            .editCount(rs.getObject("edit_count", Integer.class))
                            .lastEditedAt(rs.getTimestamp("last_edited_at") != null ? rs.getTimestamp("last_edited_at").toLocalDateTime() : null)
                            .lastEditedBy(rs.getString("last_edited_by"))
                            .lastEditReason(rs.getString("last_edit_reason"))
                            .build();

                    return List.of(purchase);
                });

        if (headerList.isEmpty()) {
            return Optional.empty();
        }

        Purchase purchase = headerList.get(0);

        String itemsSql = """
                SELECT
                    pi.id AS purchase_item_id,
                    pi.purchase_id,
                    pi.line_number,
                    pi.product_id,
                    pi.description,
                    pi.presentation,
                    pi.quantity,
                    pi.unit_cost,
                    pi.discount_percent,
                    pi.discount_amount,
                    pi.igv_rate,
                    pi.igv_amount,
                    pi.freight_allocated,
                    pi.total_cost,
                    pi.lot_code,
                    pi.expiration_date,
                    pi.created_at,
                    COALESCE(pi.status, 'ACTIVE') AS purchase_item_status,
                    pi.removed_at,
                    pi.removed_by,
                    pi.edit_reason
                FROM purchase_item pi
                WHERE pi.purchase_id = ?
                  AND COALESCE(pi.status, 'ACTIVE') = 'ACTIVE'
                ORDER BY pi.line_number
                """;

        List<PurchaseItem> items = jdbcClient.sql(itemsSql)
                .param(purchaseId)
                .query(new PurchaseItemRowMapper())
                .list();

        // Cargar serialUnits (solo si existen) y asociarlos por purchase_item_id.
        // Esto permite respuesta combinada: items normales -> serialUnits = null; items serializados -> lista.
        attachSerialUnits(items);
        attachProductDetails(items);

        purchase.setItems(items);
        purchase.setSummary(buildSummary(items));

        return Optional.of(purchase);
    }

    private static Integer resolveCreditDays(String paymentType, Integer creditDays) {
        if (paymentType == null) return creditDays;
        return "CONTADO".equalsIgnoreCase(paymentType) ? null : creditDays;
    }

    private void attachSerialUnits(List<PurchaseItem> items) {
        if (items == null || items.isEmpty()) return;

        List<Long> itemIds = items.stream()
                .map(PurchaseItem::getId)
                .filter(Objects::nonNull)
                .toList();
        if (itemIds.isEmpty()) return;

        String in = itemIds.stream().map(id -> "?").collect(java.util.stream.Collectors.joining(","));
        String sql = """
                SELECT
                    psu.id,
                    psu.product_id,
                    psu.purchase_item_id,
                    psu.vin,
                    psu.chassis_number,
                    psu.engine_number,
                    psu.color,
                    psu.year_make,
                    psu.dua_number,
                    psu.dua_item,
                    psu.status,
                    psu.created_at,
                    psu.updated_at
                FROM product_serial_unit psu
                WHERE psu.purchase_item_id IN (%s)
                ORDER BY psu.purchase_item_id, psu.dua_item, psu.id
                """.formatted(in);

        Map<Long, List<PurchaseSerialUnit>> map = jdbcClient.sql(sql)
                .params(itemIds.toArray())
                .query(rs -> {
                    Map<Long, List<PurchaseSerialUnit>> out = new HashMap<>();
                    while (rs.next()) {
                        Long purchaseItemId = rs.getLong("purchase_item_id");
                        PurchaseSerialUnit u = PurchaseSerialUnit.builder()
                                .id(rs.getLong("id"))
                                .productId(rs.getLong("product_id"))
                                .purchaseItemId(purchaseItemId)
                                .vin(rs.getString("vin"))
                                .chassisNumber(rs.getString("chassis_number"))
                                .engineNumber(rs.getString("engine_number"))
                                .color(rs.getString("color"))
                                .yearMake(rs.getObject("year_make", Integer.class))
                                .duaNumber(rs.getString("dua_number"))
                                .duaItem(rs.getObject("dua_item", Integer.class))
                                .status(rs.getString("status"))
                                .createdAt(toLocalDateTime(rs.getTimestamp("created_at")))
                                .updatedAt(toLocalDateTime(rs.getTimestamp("updated_at")))
                                .build();
                        out.computeIfAbsent(purchaseItemId, k -> new ArrayList<>()).add(u);
                    }
                    return out;
                });

        for (PurchaseItem item : items) {
            var serials = map.get(item.getId());
            item.setSerialUnits((serials == null || serials.isEmpty()) ? null : serials);
        }
    }

    private void attachProductDetails(List<PurchaseItem> items) {
        if (items == null || items.isEmpty()) return;

        List<Long> productIds = items.stream()
                .map(PurchaseItem::getProductId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (productIds.isEmpty()) return;

        String in = productIds.stream().map(id -> "?").collect(java.util.stream.Collectors.joining(","));

        String productSql = """
                SELECT
                    p.id,
                    p.name,
                    p.category,
                    p.brand,
                    p.model,
                    p.sku,
                    p.barcode,
                    p.cost_reference,
                    p.price_a,
                    p.price_b,
                    p.price_c,
                    p.price_d,
                    p.facturable_sunat,
                    p.manage_by_serial,
                    p.affects_stock,
                    p.gift_allowed,
                    p.product_type,
                    p.presentation,
                    p.factor,
                    p.origin_type,
                    p.origin_country,
                    p.factory_code,
                    p.compatibility,
                    p.warehouse_location,
                    p.created_at,
                    p.updated_at,
                    ps.quantity_on_hand,
                    ps.average_cost,
                    ps.last_unit_cost,
                    ps.last_movement_at
                FROM product p
                LEFT JOIN product_stock ps ON ps.product_id = p.id
                WHERE p.id IN (%s)
                """.formatted(in);

        Map<Long, PurchaseProduct> products = jdbcClient.sql(productSql)
                .params(productIds.toArray())
                .query(rs -> {
                    Map<Long, PurchaseProduct> out = new HashMap<>();
                    while (rs.next()) {
                        Long productId = rs.getLong("id");
                        PurchaseProductStock stock = null;
                        if (rs.getBigDecimal("quantity_on_hand") != null
                                || rs.getBigDecimal("average_cost") != null
                                || rs.getBigDecimal("last_unit_cost") != null
                                || rs.getTimestamp("last_movement_at") != null) {
                            stock = PurchaseProductStock.builder()
                                    .quantityOnHand(rs.getBigDecimal("quantity_on_hand"))
                                    .averageCost(rs.getBigDecimal("average_cost"))
                                    .lastUnitCost(rs.getBigDecimal("last_unit_cost"))
                                    .lastMovementAt(toLocalDateTime(rs.getTimestamp("last_movement_at")))
                                    .build();
                        }

                        PurchaseProduct product = PurchaseProduct.builder()
                                .id(productId)
                                .name(rs.getString("name"))
                                .description(rs.getString("name"))
                                .category(rs.getString("category"))
                                .brand(rs.getString("brand"))
                                .model(rs.getString("model"))
                                .sku(rs.getString("sku"))
                                .barcode(rs.getString("barcode"))
                                .stockOnHand(rs.getBigDecimal("quantity_on_hand"))
                                .costReference(rs.getBigDecimal("cost_reference"))
                                .priceA(rs.getBigDecimal("price_a"))
                                .priceB(rs.getBigDecimal("price_b"))
                                .priceC(rs.getBigDecimal("price_c"))
                                .priceD(rs.getBigDecimal("price_d"))
                                .facturableSunat(rs.getObject("facturable_sunat", Boolean.class))
                                .manageBySerial(rs.getObject("manage_by_serial", Boolean.class))
                                .affectsStock(rs.getObject("affects_stock", Boolean.class))
                                .giftAllowed(rs.getObject("gift_allowed", Boolean.class))
                                .productType(rs.getString("product_type"))
                                .presentation(rs.getString("presentation"))
                                .factor(rs.getBigDecimal("factor"))
                                .originType(rs.getString("origin_type"))
                                .originCountry(rs.getString("origin_country"))
                                .factoryCode(rs.getString("factory_code"))
                                .compatibility(rs.getString("compatibility"))
                                .warehouseLocation(rs.getString("warehouse_location"))
                                .createdAt(toLocalDateTime(rs.getTimestamp("created_at")))
                                .updatedAt(toLocalDateTime(rs.getTimestamp("updated_at")))
                                .stock(stock)
                                .images(new ArrayList<>())
                                .build();
                        out.put(productId, product);
                    }
                    return out;
                });

        attachProductImages(products, productIds);
        attachVehicleSpecs(products, productIds);

        for (PurchaseItem item : items) {
            PurchaseProduct product = products.get(item.getProductId());
            if (product == null) continue;

            if (product.getDescription() == null || product.getDescription().isBlank()) {
                product.setDescription(item.getDescription());
            }
            item.setProduct(product);
        }
    }

    private void attachProductImages(Map<Long, PurchaseProduct> products, List<Long> productIds) {
        if (products.isEmpty() || productIds.isEmpty()) return;

        String in = productIds.stream().map(id -> "?").collect(java.util.stream.Collectors.joining(","));
        String sql = """
                SELECT
                    id,
                    product_id,
                    image_url,
                    is_main,
                    position
                FROM product_image
                WHERE product_id IN (%s)
                ORDER BY product_id, position, id
                """.formatted(in);

        jdbcClient.sql(sql)
                .params(productIds.toArray())
                .query(rs -> {
                    while (rs.next()) {
                        PurchaseProduct product = products.get(rs.getLong("product_id"));
                        if (product == null) continue;
                        if (product.getImages() == null) {
                            product.setImages(new ArrayList<>());
                        }
                        product.getImages().add(PurchaseProductImage.builder()
                                .id(rs.getLong("id"))
                                .imageUrl(rs.getString("image_url"))
                                .isMain(rs.getObject("is_main", Boolean.class))
                                .position(rs.getObject("position", Integer.class))
                                .build());
                    }
                    return Boolean.TRUE;
                });
    }

    private void attachVehicleSpecs(Map<Long, PurchaseProduct> products, List<Long> productIds) {
        if (products.isEmpty() || productIds.isEmpty()) return;

        String in = productIds.stream().map(id -> "?").collect(java.util.stream.Collectors.joining(","));
        String sql = """
                SELECT
                    product_id,
                    vehicle_type,
                    bodywork,
                    engine_capacity,
                    fuel,
                    cylinders,
                    net_weight,
                    payload,
                    gross_weight,
                    vehicle_class,
                    engine_power,
                    rolling_form,
                    seats,
                    passengers,
                    axles,
                    wheels,
                    length,
                    width,
                    height
                FROM product_vehicle_specs
                WHERE product_id IN (%s)
                """.formatted(in);

        jdbcClient.sql(sql)
                .params(productIds.toArray())
                .query(rs -> {
                    while (rs.next()) {
                        PurchaseProduct product = products.get(rs.getLong("product_id"));
                        if (product == null) continue;
                        product.setVehicleSpecs(PurchaseVehicleSpecs.builder()
                                .vehicleType(rs.getString("vehicle_type"))
                                .bodywork(rs.getString("bodywork"))
                                .engineCapacity(normalizeVehicleSpecText(rs.getString("engine_capacity")))
                                .fuel(rs.getString("fuel"))
                                .cylinders(rs.getBigDecimal("cylinders"))
                                .netWeight(rs.getBigDecimal("net_weight"))
                                .payload(rs.getBigDecimal("payload"))
                                .grossWeight(rs.getBigDecimal("gross_weight"))
                                .vehicleClass(rs.getString("vehicle_class"))
                                .enginePower(normalizeVehicleSpecText(rs.getString("engine_power")))
                                .rollingForm(rs.getString("rolling_form"))
                                .seats(rs.getObject("seats", Integer.class))
                                .passengers(rs.getObject("passengers", Integer.class))
                                .axles(rs.getObject("axles", Integer.class))
                                .wheels(rs.getObject("wheels", Integer.class))
                                .length(rs.getBigDecimal("length"))
                                .width(rs.getBigDecimal("width"))
                                .height(rs.getBigDecimal("height"))
                                .build());
                    }
                    return Boolean.TRUE;
                });
    }

    private static String normalizeVehicleSpecText(String value) {
        if (value == null) return null;
        String normalized = value.trim();
        if (normalized.isEmpty()) return null;
        return normalized.replaceAll("\\s+", " ");
    }

    private PurchaseSummary buildSummary(List<PurchaseItem> items) {
        BigDecimal totalQuantity = items.stream()
                .map(PurchaseItem::getQuantity)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        int serialUnitsCount = items.stream()
                .map(PurchaseItem::getSerialUnits)
                .filter(Objects::nonNull)
                .mapToInt(List::size)
                .sum();

        return PurchaseSummary.builder()
                .itemsCount(items.size())
                .totalQuantity(totalQuantity)
                .serialUnitsCount(serialUnitsCount)
                .build();
    }

    private static LocalDateTime toLocalDateTime(java.sql.Timestamp ts) {
        return ts != null ? ts.toLocalDateTime() : null;
    }


    @Override
    @Transactional
    public Optional<Purchase> findByIdWithItemsForUpdate(Long purchaseId) {
        jdbcClient.sql("SELECT id FROM purchase WHERE id = ? FOR UPDATE")
                .param(purchaseId)
                .query(Long.class)
                .optional();
        return findByIdWithItems(purchaseId);
    }

    @Override
    public List<Long> findPendingStockEntryPurchaseIds(LocalDate dueDate) {
        String sql = """
                SELECT id
                  FROM purchase
                 WHERE COALESCE(stock_entry_status, 'LOADED') = 'PENDING'
                   AND status = 'REGISTRADA'
                   AND entry_date <= ?
                 ORDER BY entry_date, id
                """;

        return jdbcClient.sql(sql)
                .param(dueDate)
                .query(Long.class)
                .list();
    }

    @Override
    public boolean existsDocumentForAnotherPurchase(Long purchaseId,
                                                    String supplierRuc,
                                                    String documentType,
                                                    String documentSeries,
                                                    String documentNumber) {
        String sql = """
                SELECT COUNT(1)
                  FROM purchase
                 WHERE id <> ?
                   AND supplier_ruc = ?
                   AND document_type = ?
                   AND document_series = ?
                   AND document_number = ?
                """;

        Long count = jdbcClient.sql(sql)
                .params(purchaseId, supplierRuc, documentType, documentSeries, documentNumber)
                .query(Long.class)
                .single();
        return count != null && count > 0;
    }

    @Override
    public void updateHeaderForEdit(Purchase purchase, String username, String editReason) {
        String sql = """
                UPDATE purchase
                   SET document_type = ?,
                       document_series = ?,
                       document_number = ?,
                       issue_date = ?,
                       entry_date = ?,
                       due_date = ?,
                       currency = ?,
                       exchange_rate = ?,
                       payment_type = ?,
                       credit_days = ?,
                       supplier_ruc = ?,
                       supplier_business_name = ?,
                       supplier_address = ?,
                       igv_rate = ?,
                       igv_included = ?,
                       apply_igv_to_cost = ?,
                       discount_type = ?,
                       discount_value = ?,
                       freight_amount = ?,
                       perception_amount = ?,
                       subtotal = ?,
                       igv_amount = ?,
                       total = ?,
                       notes = ?,
                       delivery_guide_series = ?,
                       delivery_guide_number = ?,
                       delivery_guide_company = ?,
                       updated_by = ?,
                       updated_at = NOW(),
                       edit_status = 'EDITADA',
                       edit_count = COALESCE(edit_count, 0) + 1,
                       last_edited_at = NOW(),
                       last_edited_by = ?,
                       last_edit_reason = ?
                 WHERE id = ?
                """;

        try {
            jdbcClient.sql(sql)
                    .params(
                            purchase.getDocumentType(),
                            purchase.getDocumentSeries(),
                            purchase.getDocumentNumber(),
                            purchase.getIssueDate(),
                            purchase.getEntryDate(),
                            purchase.getDueDate(),
                            purchase.getCurrency(),
                            purchase.getExchangeRate(),
                            purchase.getPaymentType(),
                            resolveCreditDaysForUpdate(purchase.getPaymentType(), purchase.getCreditDays()),
                            purchase.getSupplierRuc(),
                            purchase.getSupplierBusinessName(),
                            purchase.getSupplierAddress(),
                            purchase.getIgvRate(),
                            purchase.getIgvIncluded(),
                            purchase.getApplyIgvToCost(),
                            purchase.getDiscountType(),
                            purchase.getDiscountValue(),
                            purchase.getFreightAmount(),
                            purchase.getPerceptionAmount(),
                            purchase.getSubtotal(),
                            purchase.getIgvAmount(),
                            purchase.getTotal(),
                            purchase.getNotes(),
                            purchase.getDeliveryGuideSeries(),
                            purchase.getDeliveryGuideNumber(),
                            purchase.getDeliveryGuideCompany(),
                            username,
                            username,
                            editReason,
                            purchase.getId()
                    )
                    .update();
        } catch (DuplicateKeyException ex) {
            throw new DuplicatePurchaseDocumentException(
                    "Ya existe una compra registrada con el mismo proveedor y documento ("
                            + purchase.getSupplierRuc() + " - "
                            + purchase.getDocumentType() + " "
                            + purchase.getDocumentSeries() + "-"
                            + purchase.getDocumentNumber() + ")."
            );
        }
    }

    @Override
    public Long insertItem(Long purchaseId, PurchaseItem item) {
        String sql = """
                INSERT INTO purchase_item(
                    purchase_id,
                    line_number,
                    product_id,
                    description,
                    presentation,
                    quantity,
                    unit_cost,
                    discount_percent,
                    discount_amount,
                    igv_rate,
                    igv_amount,
                    freight_allocated,
                    total_cost,
                    lot_code,
                    expiration_date,
                    status
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'ACTIVE')
                RETURNING id
                """;

        Long id = jdbcClient.sql(sql)
                .params(
                        purchaseId,
                        item.getLineNumber(),
                        item.getProductId(),
                        item.getDescription(),
                        item.getPresentation(),
                        item.getQuantity(),
                        item.getUnitCost(),
                        item.getDiscountPercent(),
                        item.getDiscountAmount(),
                        item.getIgvRate(),
                        item.getIgvAmount(),
                        item.getFreightAllocated(),
                        item.getTotalCost(),
                        item.getLotCode(),
                        item.getExpirationDate()
                )
                .query(Long.class)
                .single();

        item.setId(id);
        item.setPurchaseId(purchaseId);
        return id;
    }

    @Override
    public void updateItemForEdit(Long purchaseId, PurchaseItem item) {
        String sql = """
                UPDATE purchase_item
                   SET line_number = ?,
                       description = ?,
                       presentation = ?,
                       quantity = ?,
                       unit_cost = ?,
                       discount_percent = ?,
                       discount_amount = ?,
                       igv_rate = ?,
                       igv_amount = ?,
                       freight_allocated = ?,
                       total_cost = ?,
                       lot_code = ?,
                       expiration_date = ?
                 WHERE id = ?
                   AND purchase_id = ?
                   AND COALESCE(status, 'ACTIVE') = 'ACTIVE'
                """;

        jdbcClient.sql(sql)
                .params(
                        item.getLineNumber(),
                        item.getDescription(),
                        item.getPresentation(),
                        item.getQuantity(),
                        item.getUnitCost(),
                        item.getDiscountPercent(),
                        item.getDiscountAmount(),
                        item.getIgvRate(),
                        item.getIgvAmount(),
                        item.getFreightAllocated(),
                        item.getTotalCost(),
                        item.getLotCode(),
                        item.getExpirationDate(),
                        item.getId(),
                        purchaseId
                )
                .update();
    }

    @Override
    public void markItemRemoved(Long purchaseId, Long purchaseItemId, String username, String editReason) {
        String sql = """
                UPDATE purchase_item
                   SET status = 'REMOVED',
                       removed_at = NOW(),
                       removed_by = ?,
                       edit_reason = ?
                 WHERE id = ?
                   AND purchase_id = ?
                   AND COALESCE(status, 'ACTIVE') = 'ACTIVE'
                """;

        jdbcClient.sql(sql)
                .params(username, editReason, purchaseItemId, purchaseId)
                .update();
    }

    @Override
    public BigDecimal findStockOnHand(Long productId) {
        String sql = """
                SELECT COALESCE(quantity_on_hand, 0)
                  FROM product_stock
                 WHERE product_id = ?
                """;
        return jdbcClient.sql(sql)
                .param(productId)
                .query(BigDecimal.class)
                .optional()
                .orElse(BigDecimal.ZERO);
    }

    @Override
    public void lockStockForEdit(List<Long> orderedProductIds) {
        jdbcClient.sql("""
                SELECT product_id FROM product_stock
                 WHERE product_id IN (:productIds)
                 ORDER BY product_id
                 FOR UPDATE
                """)
                .param("productIds", orderedProductIds)
                .query(Long.class)
                .list();
    }

    @Override
    public PurchaseEditStock findStockForEdit(Long productId) {
        // Read after taking the same stock row lock used by sales and reservations.
        return jdbcClient.sql("""
                SELECT COALESCE((SELECT quantity_on_hand FROM product_stock WHERE product_id = :id), 0) AS on_hand,
                       (SELECT COALESCE(SUM(quantity), 0) FROM product_stock_reservation
                         WHERE product_id = :id AND status = 'ACTIVE' AND reserved_date = CURRENT_DATE) AS reserved
                """)
                .param("id", productId)
                .query((rs, rowNum) -> new PurchaseEditStock(rs.getBigDecimal("on_hand"), rs.getBigDecimal("reserved")))
                .single();
    }

    @Override
    public int getNextItemLineNumber(Long purchaseId) {
        return jdbcClient.sql("SELECT COALESCE(MAX(line_number), 0) + 1 FROM purchase_item WHERE purchase_id = ?")
                .param(purchaseId)
                .query(Integer.class)
                .single();
    }

    @Override
    public int getNextEditNumber(Long purchaseId) {
        String sql = "SELECT COALESCE(edit_count, 0) + 1 FROM purchase WHERE id = ?";
        return jdbcClient.sql(sql)
                .param(purchaseId)
                .query(Integer.class)
                .single();
    }

    @Override
    public void insertEditHistory(Long purchaseId,
                                  int editNumber,
                                  String editReason,
                                  String editedBy,
                                  String beforeSnapshotJson,
                                  String afterSnapshotJson) {
        String sql = """
                INSERT INTO purchase_edit_history(
                    purchase_id,
                    edit_number,
                    edit_reason,
                    edited_by,
                    edited_at,
                    before_snapshot,
                    after_snapshot
                ) VALUES (?, ?, ?, ?, NOW(), ?::jsonb, ?::jsonb)
                """;

        jdbcClient.sql(sql)
                .params(purchaseId, editNumber, editReason, editedBy, beforeSnapshotJson, afterSnapshotJson)
                .update();
    }

    private static Integer resolveCreditDaysForUpdate(String paymentType, Integer creditDays) {
        if (paymentType == null) return creditDays;
        return "CONTADO".equalsIgnoreCase(paymentType) ? null : creditDays;
    }

    @Override
    public void updateStatus(Long purchaseId, String status, String username) {
        String sql = """
                UPDATE purchase
                SET status = ?, updated_by = ?, updated_at = NOW()
                WHERE id = ?
                """;

        jdbcClient.sql(sql)
                .params(status, username, purchaseId)
                .update();
    }

    @Override
    public void markStockEntryPending(Long purchaseId) {
        String sql = """
                UPDATE purchase
                   SET stock_entry_status = 'PENDING',
                       stock_loaded_at = NULL,
                       stock_loaded_by = NULL,
                       updated_at = NOW()
                 WHERE id = ?
                   AND COALESCE(stock_entry_status, 'LOADED') <> 'LOADED'
                """;

        jdbcClient.sql(sql)
                .param(purchaseId)
                .update();
    }

    @Override
    public void markStockEntryLoaded(Long purchaseId, String username) {
        String sql = """
                UPDATE purchase
                   SET stock_entry_status = 'LOADED',
                       stock_loaded_at = NOW(),
                       stock_loaded_by = ?,
                       updated_by = ?,
                       updated_at = NOW()
                 WHERE id = ?
                   AND COALESCE(stock_entry_status, 'PENDING') = 'PENDING'
                """;

        jdbcClient.sql(sql)
                .params(username, username, purchaseId)
                .update();
    }

    @Override
    public void refreshProductCostReferencesByPurchase(Long purchaseId) {
        String sql = """
                WITH affected AS (
                    SELECT DISTINCT product_id
                      FROM purchase_item
                     WHERE purchase_id = ?
                       AND product_id IS NOT NULL
                ),
                latest AS (
                    SELECT DISTINCT ON (pi.product_id)
                           pi.product_id,
                           pi.unit_cost
                      FROM purchase_item pi
                      JOIN purchase pu
                        ON pu.id = pi.purchase_id
                      JOIN affected a
                        ON a.product_id = pi.product_id
                     WHERE COALESCE(pu.status, 'REGISTRADA') <> 'ANULADA'
                       AND COALESCE(pi.status, 'ACTIVE') = 'ACTIVE'
                       AND pi.unit_cost IS NOT NULL
                     ORDER BY
                           pi.product_id,
                           COALESCE(pu.entry_date, pu.issue_date) DESC,
                           pu.issue_date DESC,
                           pi.created_at DESC,
                           pi.id DESC
                )
                UPDATE product pr
                   SET cost_reference = latest.unit_cost,
                       updated_at = NOW()
                  FROM affected
                  LEFT JOIN latest
                    ON latest.product_id = affected.product_id
                 WHERE pr.id = affected.product_id
                """;

        jdbcClient.sql(sql)
                .param(purchaseId)
                .update();
    }
}
