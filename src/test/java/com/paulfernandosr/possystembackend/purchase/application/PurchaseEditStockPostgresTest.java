package com.paulfernandosr.possystembackend.purchase.application;

import com.paulfernandosr.possystembackend.purchase.domain.port.output.PurchaseRepository.PurchaseEditStock;
import com.paulfernandosr.possystembackend.purchase.infrastructure.adapter.output.PostgresPurchaseRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfEnvironmentVariable(named = "PURCHASE_SERIAL_TEST_JDBC_URL",
        matches = "jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/purchase_serial_test")
class PurchaseEditStockPostgresTest {
    @Test
    void purchaseEditObservesReservationsCommittedWhileWaitingForTheStockLock() throws Exception {
        String url = System.getenv("PURCHASE_SERIAL_TEST_JDBC_URL");
        String password = System.getenv("PURCHASE_SERIAL_TEST_PASSWORD");
        String schema = "purchase_edit_" + UUID.randomUUID().toString().replace("-", "");
        var administrator = new JdbcTemplate(new DriverManagerDataSource(url, "postgres", password));
        administrator.execute("CREATE SCHEMA " + schema);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var source = new DriverManagerDataSource(url + "?currentSchema=" + schema, "postgres", password);
            var jdbc = new JdbcTemplate(source);
            var transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
            var repository = new PostgresPurchaseRepository(JdbcClient.create(source));
            jdbc.execute("""
                    CREATE TABLE product_stock(product_id bigint PRIMARY KEY, quantity_on_hand numeric NOT NULL);
                    CREATE TABLE product_stock_reservation(
                        product_id bigint, quantity numeric, status text, reserved_date date);
                    CREATE TABLE purchase_item(purchase_id bigint, line_number integer, status text,
                        UNIQUE(purchase_id, line_number));
                    INSERT INTO product_stock VALUES (20, 12);
                    INSERT INTO product_stock_reservation VALUES
                        (20, 9, 'RELEASED', CURRENT_DATE), (20, 4, 'ACTIVE', CURRENT_DATE - 1);
                    INSERT INTO purchase_item VALUES (10, 2, 'ACTIVE'), (10, 8, 'REMOVED'), (11, 12, 'ACTIVE');
                    """);

            var started = new CountDownLatch(1);
            var pendingAvailability = transaction.execute(status -> {
                jdbc.queryForObject("SELECT quantity_on_hand FROM product_stock WHERE product_id = 20 FOR UPDATE",
                        java.math.BigDecimal.class);
                jdbc.update("INSERT INTO product_stock_reservation VALUES (20, 3, 'ACTIVE', CURRENT_DATE)");
                var availability = executor.submit(() -> transaction.execute(edit -> {
                    started.countDown();
                    repository.lockStockForEdit(List.of(20L));
                    return repository.findStockForEdit(20L);
                }));
                try {
                    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(interrupted);
                }
                assertThatThrownBy(() -> availability.get(150, TimeUnit.MILLISECONDS))
                        .isInstanceOf(TimeoutException.class);
                return availability;
            });

            PurchaseEditStock stock = pendingAvailability.get(5, TimeUnit.SECONDS);
            assertThat(stock.onHand()).isEqualByComparingTo("12");
            assertThat(stock.reserved()).isEqualByComparingTo("3");
            assertThat(stock.available()).isEqualByComparingTo("9");
            assertThat(repository.getNextItemLineNumber(10L)).isEqualTo(9);
        } finally {
            administrator.execute("DROP SCHEMA " + schema + " CASCADE");
        }
    }
}
