package com.paulfernandosr.possystembackend.proformav2.application;

import com.paulfernandosr.possystembackend.proformav2.domain.Proforma;
import com.paulfernandosr.possystembackend.proformav2.domain.model.ProformaStatus;
import com.paulfernandosr.possystembackend.proformav2.infrastructure.adapter.output.PostgresProformaRepository;
import com.paulfernandosr.possystembackend.salev2.domain.model.FiscalGiftContext;
import com.paulfernandosr.possystembackend.salev2.domain.model.PaymentType;
import com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.output.PostgresFiscalGiftLocationRepository;
import com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.output.PostgresSaleV2Repository;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.LocalDate;
import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.*;

/** Usa únicamente tablas temporales en una conexión local dedicada. No toca tablas del ERP. */
class AmazonGiftPersistenceTest {
    @Test void migrationAndRealRepositoriesPreserveDeclarationAndLegacyRows() throws Exception {
        String url = System.getenv("FISCAL_GIFT_TEST_JDBC_URL");
        assumeTrue(url != null && url.startsWith("jdbc:postgresql://127.0.0.1:"));
        try (var connection = DriverManager.getConnection(url, System.getenv("FISCAL_GIFT_TEST_USER"), System.getenv("FISCAL_GIFT_TEST_PASSWORD"))) {
            var statement = connection.createStatement();
            statement.execute("SET search_path = pg_temp");
            statement.execute("""
                CREATE TEMP TABLE proforma (
                    id bigserial PRIMARY KEY, station_id bigint, created_by bigint,
                    series varchar(8), number bigint, issue_date date, price_list varchar(1), currency varchar(3),
                    tax_status varchar(20), igv_rate numeric, igv_included boolean, igv_amount numeric,
                    customer_id bigint, customer_doc_type varchar(20), customer_doc_number varchar(30),
                    customer_name varchar(200), customer_address text, customer_ubigeo varchar(6),
                    customer_department text, customer_province text, customer_district text,
                    payment_type varchar(20), credit_days integer, due_date date, notes text,
                    subtotal numeric, discount_total numeric, total numeric, status varchar(20),
                    created_at timestamp, updated_at timestamp, edited_at timestamp);
                CREATE TEMP TABLE sale(id bigint PRIMARY KEY);
                CREATE TEMP TABLE district_catalog(code varchar(6), province_code varchar(4), department_code varchar(2));
                INSERT INTO district_catalog VALUES ('170101','1701','17');
                INSERT INTO proforma(number,total) VALUES (99,123.45);
                INSERT INTO sale VALUES (1);
                """);
            String migration = Files.readString(Path.of("src/main/resources/db/scripts/20261128_amazon_fiscal_gifts.sql"));
            statement.execute(migration); statement.execute(migration);
            JdbcClient jdbc = JdbcClient.create(new SingleConnectionDataSource(connection, true));
            var context = FiscalGiftContext.builder().affectationCode("21").amazonConfirmed(true)
                    .deliveryUbigeo("170101").deliveryAddress("Av. Tambopata 854").build();
            var value = Proforma.builder().stationId(1L).createdBy(7L).series("P001").number(100L)
                    .issueDate(LocalDate.of(2026,11,28)).priceList('A').currency("PEN")
                    .taxStatus("NO_GRAVADA").igvRate(new BigDecimal("18")).igvIncluded(false).igvAmount(BigDecimal.ZERO)
                    .customerName("Cliente").paymentType(PaymentType.CONTADO).subtotal(BigDecimal.ZERO)
                    .discountTotal(BigDecimal.ZERO).total(BigDecimal.ZERO).status(ProformaStatus.PENDIENTE).giftContext(context).build();
            var repository = new PostgresProformaRepository(jdbc);
            var saved = repository.create(value);
            assertThat(saved.getGiftContext()).isEqualTo(context);
            saved.setNotes("Destino revisado"); repository.updateEditable(saved);
            assertThat(jdbc.sql("SELECT gift_context->>'deliveryAddress' FROM proforma WHERE id=?").param(saved.getId()).query(String.class).single())
                    .isEqualTo("Av. Tambopata 854");
            assertThat(jdbc.sql("SELECT total FROM proforma WHERE number=99").query(BigDecimal.class).single()).isEqualByComparingTo("123.45");
            assertThat(jdbc.sql("SELECT count(*) FROM proforma WHERE number=99 AND gift_context IS NULL").query(Long.class).single()).isEqualTo(1L);
            new PostgresSaleV2Repository(jdbc).saveGiftContext(1L,context);
            assertThat(jdbc.sql("SELECT gift_context->>'affectationCode' FROM sale WHERE id=1").query(String.class).single()).isEqualTo("21");
            var locations = new PostgresFiscalGiftLocationRepository(jdbc);
            assertThat(locations.isKnownDistrict("170101")).isTrue();
            assertThat(locations.isKnownDistrict("170199")).isFalse();
        }
    }
}
