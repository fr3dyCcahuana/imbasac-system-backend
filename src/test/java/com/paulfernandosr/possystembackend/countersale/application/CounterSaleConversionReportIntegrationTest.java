package com.paulfernandosr.possystembackend.countersale.application;

import com.paulfernandosr.possystembackend.reports.infrastructure.adapter.output.PostgresReportsRepository;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import java.nio.file.*;
import java.sql.*;
import java.time.LocalDate;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class CounterSaleConversionReportIntegrationTest {
    private Connection connection;
    private String schema;
    private JdbcClient jdbc;
    private PostgresReportsRepository reports;
    private final LocalDate date = LocalDate.of(2026, 12, 14);

    @BeforeEach void setup() throws Exception {
        String url = System.getenv("SALE_CONVERSION_TEST_JDBC_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank(), "Requiere PostgreSQL de pruebas aislado.");
        connection = DriverManager.getConnection(url, "conversion_test", "");
        schema = "conversion_" + UUID.randomUUID().toString().replace("-", "");
        connection.createStatement().execute("CREATE SCHEMA " + schema);
        connection.createStatement().execute("SET search_path TO " + schema);
        connection.createStatement().execute("""
            CREATE TABLE counter_sale(id bigint PRIMARY KEY, doc_type text DEFAULT 'BOLETA', issue_date date DEFAULT '2026-12-14', total numeric, status text DEFAULT 'EMITIDA', created_by bigint, series text, number bigint, customer_name text, associated_to_sunat boolean DEFAULT false);
            CREATE TABLE sale(id bigint PRIMARY KEY, doc_type text DEFAULT 'BOLETA', issue_date date DEFAULT '2026-12-14', total numeric, status text DEFAULT 'EMITIDA', sunat_status text DEFAULT 'ACEPTADO', tax_status text DEFAULT 'GRAVADA', igv_rate numeric DEFAULT 18, created_by bigint, series text, number bigint, customer_name text);
            CREATE TABLE counter_sale_sunat_combo(id bigserial PRIMARY KEY, anchor_counter_sale_id bigint, generated_sale_id bigint, combo_status text DEFAULT 'ACEPTADO', reserved_by bigint, doc_type text, series text, issue_date date, currency text, tax_status text, igv_rate numeric, igv_included boolean, subtotal numeric, discount_total numeric, igv_amount numeric, total numeric, payment_method text, customer_mode text, customer_id bigint, customer_doc_type text, customer_doc_number text, customer_name text, customer_address text, notes text, reserved_by_username text);
            CREATE TABLE counter_sale_sunat_combo_member(combo_id bigint, counter_sale_id bigint, counter_sale_total numeric, position integer, counter_sale_discount_total numeric);
            CREATE TABLE counter_sale_sunat_combo_line(combo_id bigint, counter_sale_id bigint, emitted_revenue_total numeric, counter_sale_item_id bigint, source_line_number integer, product_id bigint, sku text, description text, quantity numeric, original_unit_price numeric, emitted_unit_price numeric, original_revenue_total numeric);
            CREATE TABLE counter_sale_item(id bigint, counter_sale_id bigint, product_id bigint, description text, quantity numeric, revenue_total numeric, line_kind text, total_cost_snapshot numeric);
            CREATE TABLE sale_item(id bigint, sale_id bigint, product_id bigint, description text, quantity numeric, revenue_total numeric, line_kind text, total_cost_snapshot numeric);
            CREATE TABLE sale_counter_sale_sunat_link(sale_id bigint, counter_sale_id bigint, reservation_status text);
            CREATE TABLE sale_counter_sale_sunat_link_item(sale_id bigint, counter_sale_id bigint, emitted_revenue_total numeric);
            CREATE TABLE contract(id bigint, total_amount numeric, cash_price numeric, sale_id bigint, status text, issue_date date);
            CREATE TABLE proforma(id bigint, total numeric, converted_sale_id bigint, status text, issue_date date);
            """);
        connection.createStatement().execute(Files.readString(Path.of("src/main/resources/db/scripts/20261214_counter_sale_conversion.sql")));
        jdbc = JdbcClient.create(new SingleConnectionDataSource(connection, true));
        reports = new PostgresReportsRepository(jdbc);
    }

    @AfterEach void close() throws Exception {
        if (connection != null) {
            connection.createStatement().execute("DROP SCHEMA " + schema + " CASCADE");
            connection.close();
        }
    }

    @Test void sameGrossAmountWithIgvDoesNotProduceFictitiousDifference() {
        jdbc.sql("INSERT INTO counter_sale(id,total) VALUES(1,118); INSERT INTO sale(id,total) VALUES(10,118); INSERT INTO counter_sale_sunat_combo(id,anchor_counter_sale_id,generated_sale_id) VALUES(20,1,10); INSERT INTO counter_sale_sunat_combo_line(combo_id,counter_sale_id,emitted_revenue_total) VALUES(20,1,100)").update();
        var row = reports.findSunatComparison(date, date).getFirst();
        assertThat(row.getCommercialTotal()).isEqualByComparingTo("118");
        assertThat(row.getSunatTotal()).isEqualByComparingTo("118");
        assertThat(row.getDifference()).isEqualByComparingTo("0");
    }

    @Test void editedCombinedSaleCountsOnceAndPreservesOriginalAmount() {
        jdbc.sql("INSERT INTO counter_sale(id,total) VALUES(1,50),(2,20); INSERT INTO sale(id,total) VALUES(10,30); INSERT INTO counter_sale_sunat_combo(id,anchor_counter_sale_id,generated_sale_id,conversion_key) VALUES(20,1,10,'00000000-0000-0000-0000-000000000001'); INSERT INTO counter_sale_sunat_combo_member(combo_id,counter_sale_id,counter_sale_total) VALUES(20,1,50),(20,2,20)").update();
        var row = reports.findSunatComparison(date, date).getFirst();
        assertThat(row.getCountSales()).isEqualTo(1);
        assertThat(row.getOriginalCommercialTotal()).isEqualByComparingTo("70");
        assertThat(row.getCommercialTotal()).isEqualByComparingTo("30");
        assertThat(row.getCommercialAdjustment()).isEqualByComparingTo("-40");
        assertThat(row.getDifference()).isEqualByComparingTo("0");
        assertThat(jdbc.sql("SELECT SUM(total) FROM report_counter_sale_effective").query(java.math.BigDecimal.class).single()).isEqualByComparingTo("30");
    }

    @Test void pendingConversionIsExcludedFromAcceptedComparisonAndCannotBeReservedTwice() {
        jdbc.sql("INSERT INTO counter_sale(id,total) VALUES(1,50); INSERT INTO sale(id,total,sunat_status) VALUES(10,50,'NO_ENVIADO'),(11,50,'NO_ENVIADO'); INSERT INTO counter_sale_sunat_combo(id,anchor_counter_sale_id,generated_sale_id,conversion_key,combo_status) VALUES(20,1,10,'00000000-0000-0000-0000-000000000001','PENDING'); INSERT INTO counter_sale_derivation_reservation VALUES(1,10,CURRENT_TIMESTAMP)").update();
        assertThat(reports.findSunatComparison(date, date)).isEmpty();
        assertThatThrownBy(() -> jdbc.sql("INSERT INTO counter_sale_derivation_reservation VALUES(1,11,CURRENT_TIMESTAMP)").update())
                .isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
    }

    @Test void conversionRecoversCommittedResultAndConflictsWithChangedContentOrAnotherIntent() throws Exception {
        var source = mock(com.paulfernandosr.possystembackend.countersale.domain.port.input.GetCounterSaleUseCase.class);
        var policy = mock(com.paulfernandosr.possystembackend.common.infrastructure.documentseries.DocumentSeriesPolicy.class);
        when(policy.resolveOrDefault(eq("BOLETA"), any(), any())).thenReturn("B003");
        var composer = new CounterSaleSunatCombinationComposer(source, policy,
                mock(com.paulfernandosr.possystembackend.customer.domain.port.output.CustomerRepository.class));
        var user = mock(com.paulfernandosr.possystembackend.user.domain.port.output.UserRepository.class);
        when(user.findByUsername("seller")).thenReturn(java.util.Optional.of(
                com.paulfernandosr.possystembackend.user.domain.User.builder().id(7L).username("seller").build()));
        var series = mock(com.paulfernandosr.possystembackend.salev2.domain.port.output.DocumentSeriesRepository.class);
        when(series.lockSeries("BOLETA", "B003")).thenReturn(
                com.paulfernandosr.possystembackend.salev2.domain.model.LockedDocumentSeries.builder().id(1L).enabled(true).nextNumber(10L).build());
        var sales = mock(com.paulfernandosr.possystembackend.salev2.domain.port.output.SaleV2Repository.class);
        when(sales.insertSale(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(10L);
        var payments = mock(com.paulfernandosr.possystembackend.salev2.domain.port.output.SalePaymentRepository.class);
        var sunat = mock(com.paulfernandosr.possystembackend.salev2.domain.port.input.EmitSaleV2ToSunatUseCase.class);
        java.util.function.Function<JdbcClient, EmitCounterSaleSunatCombinationService> services = client -> new EmitCounterSaleSunatCombinationService(composer, user, series, sales, payments,
                mock(org.springframework.web.client.RestClient.class),
                mock(com.paulfernandosr.possystembackend.sale.infrastructure.adapter.output.sunat.SunatProps.class),
                new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules(), client, sunat);
        var service = services.apply(jdbc);
        when(source.getById(1L)).thenReturn(
                com.paulfernandosr.possystembackend.countersale.infrastructure.adapter.input.dto.CounterSaleDetailResponse.builder()
                        .counterSaleId(1L).status("EMITIDA").currency("PEN").taxStatus("GRAVADA").igvIncluded(true)
                        .igvRate(new java.math.BigDecimal("18")).total(new java.math.BigDecimal("118"))
                        .items(java.util.List.of(com.paulfernandosr.possystembackend.countersale.infrastructure.adapter.input.dto.CounterSaleItemResponse.builder()
                                .counterSaleItemId(2L).lineNumber(1).productId(3L).lineKind("VENDIDO")
                                .quantity(java.math.BigDecimal.ONE).unitPrice(new java.math.BigDecimal("118")).affectsStock(true).build()))
                        .build());
        jdbc.sql("INSERT INTO counter_sale(id,total) VALUES(1,118); INSERT INTO sale(id,total,sunat_status,series,number) VALUES(10,118,'NO_ENVIADO','B003',10)").update();
        var transaction = new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(new SingleConnectionDataSource(connection, true)));
        var request = com.paulfernandosr.possystembackend.countersale.infrastructure.adapter.input.dto.CounterSaleSunatCombinationRequest.builder()
                .conversionKey(UUID.randomUUID()).issueDate(date).build();
        EmitCounterSaleSunatCombinationService.ConversionResponse first;
        EmitCounterSaleSunatCombinationService.ConversionResponse recovered;
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var ready = new java.util.concurrent.CountDownLatch(2);
            java.util.concurrent.Callable<EmitCounterSaleSunatCombinationService.ConversionResponse> submit = () -> {
                try (var concurrent = DriverManager.getConnection(System.getenv("SALE_CONVERSION_TEST_JDBC_URL"), "conversion_test", "")) {
                    concurrent.createStatement().execute("SET search_path TO " + schema);
                    var dataSource = new SingleConnectionDataSource(concurrent, true);
                    var tx = new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(dataSource));
                    ready.countDown();
                    if (!ready.await(10, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("No se iniciaron ambos envíos.");
                    return tx.execute(status -> services.apply(JdbcClient.create(dataSource)).convert(1L, request, "seller"));
                }
            };
            var a = pool.submit(submit);
            var b = pool.submit(submit);
            first = a.get(20, java.util.concurrent.TimeUnit.SECONDS);
            recovered = b.get(20, java.util.concurrent.TimeUnit.SECONDS);
        }
        assertThat(recovered).isEqualTo(first);
        assertThat(first.saleId()).isEqualTo(10L);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM counter_sale_sunat_combo").query(Long.class).single()).isEqualTo(1);
        verify(series, times(1)).incrementNextNumber(1L);
        verify(payments, times(1)).insert(eq(10L), any(), eq(new java.math.BigDecimal("118")));
        verifyNoInteractions(sunat);
        request.setNotes("contenido cambiado");
        assertThatThrownBy(() -> transaction.execute(status -> service.convert(1L, request, "seller"))).hasMessageContaining("otro contenido");
        request.setConversionKey(UUID.randomUUID());
        assertThatThrownBy(() -> transaction.execute(status -> service.convert(1L, request, "seller"))).hasMessageContaining("ventanilla");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM counter_sale_derivation_reservation").query(Long.class).single()).isEqualTo(1);
    }
}
