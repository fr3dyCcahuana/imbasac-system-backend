package com.paulfernandosr.possystembackend.purchase.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.paulfernandosr.possystembackend.purchase.domain.*;
import com.paulfernandosr.possystembackend.purchase.infrastructure.adapter.output.*;
import com.paulfernandosr.possystembackend.stock.domain.port.input.StockService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="PURCHASE_SERIAL_TEST_JDBC_URL",matches="jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/purchase_serial_test")
class PurchaseSerialRecoveryPostgresTest {
    JdbcTemplate admin,jdbc;PostgresPurchaseRepository purchases;UpdatePurchaseService service;TransactionTemplate tx;String schema;
    StockService stock=mock(StockService.class);
    @BeforeEach void setup() {
        String url=System.getenv("PURCHASE_SERIAL_TEST_JDBC_URL"),password=System.getenv("PURCHASE_SERIAL_TEST_PASSWORD");
        admin=new JdbcTemplate(new DriverManagerDataSource(url,"postgres",password));schema="purchase_recovery_"+UUID.randomUUID().toString().replace("-","");admin.execute("CREATE SCHEMA "+schema);
        var data=new DriverManagerDataSource(url+"?currentSchema="+schema,"postgres",password);jdbc=new JdbcTemplate(data);tx=new TransactionTemplate(new DataSourceTransactionManager(data));
        jdbc.execute("""
            CREATE TABLE product(id BIGINT PRIMARY KEY,manage_by_serial BOOLEAN,affects_stock BOOLEAN,category TEXT);
            CREATE TABLE purchase(id BIGINT PRIMARY KEY,status TEXT,stock_entry_status TEXT,total NUMERIC,updated_by TEXT,updated_at TIMESTAMP,
              edit_status TEXT,edit_count INTEGER DEFAULT 0,last_edited_at TIMESTAMP,last_edited_by TEXT,last_edit_reason TEXT);
            CREATE TABLE purchase_item(id BIGINT PRIMARY KEY,purchase_id BIGINT,product_id BIGINT,line_number INTEGER,quantity NUMERIC,unit_cost NUMERIC,description TEXT);
            CREATE TABLE product_stock(product_id BIGINT PRIMARY KEY,quantity_on_hand NUMERIC,average_cost NUMERIC);
            CREATE TABLE product_stock_movement(id BIGSERIAL PRIMARY KEY,product_id BIGINT,movement_type TEXT,source_table TEXT,source_id BIGINT,quantity_in NUMERIC,quantity_out NUMERIC);
            CREATE TABLE product_serial_unit(id BIGSERIAL PRIMARY KEY,product_id BIGINT,purchase_item_id BIGINT,vin TEXT UNIQUE,chassis_number TEXT UNIQUE,
              engine_number TEXT UNIQUE,color TEXT,year_make INTEGER,dua_number TEXT,dua_item INTEGER,status TEXT,created_at TIMESTAMP,updated_at TIMESTAMP);
            CREATE TABLE purchase_edit_history(purchase_id BIGINT,edit_number INTEGER,edit_reason TEXT,edited_by TEXT,edited_at TIMESTAMP,before_snapshot JSONB,after_snapshot JSONB,
              UNIQUE(purchase_id,edit_number));
            INSERT INTO product VALUES(10,true,true,'MOTOCICLETAS'),(11,true,true,'MOTOCICLETAS');
            INSERT INTO purchase(id,status,stock_entry_status,total) VALUES(20,'REGISTRADA','LOADED',50);
            INSERT INTO purchase_item VALUES(30,20,10,1,2,10,'Moto de prueba'),(31,20,11,2,3,10,'Otra línea sin series');
            INSERT INTO product_stock VALUES(10,2,10),(11,3,10);
            INSERT INTO product_stock_movement(product_id,movement_type,source_table,source_id,quantity_in,quantity_out) VALUES(10,'IN_PURCHASE','purchase_item',30,2,0),(11,'IN_PURCHASE','purchase_item',31,3,0);
            """);
        var client=JdbcClient.create(data);purchases=spy(new PostgresPurchaseRepository(client));
        // Limit the fixture to purchase identity/financial values; stock evidence, serial insertion
        // and administrative history use the real PostgreSQL adapters and transaction manager.
        doAnswer(c->{Long id=c.getArgument(0);jdbc.queryForObject("SELECT id FROM purchase WHERE id=? FOR UPDATE",Long.class,id);return Optional.of(load());}).when(purchases).findByIdWithItemsForUpdate(20L);
        doAnswer(c->Optional.of(load())).when(purchases).findByIdWithItems(20L);
        service=new UpdatePurchaseService(purchases,new PostgresProductFlagsRepository(client),new PostgresPurchaseProductSerialUnitRepository(client),stock,mock(PurchaseStockEntryService.class),new ObjectMapper().findAndRegisterModules());
    }
    Purchase load() {
        var items=jdbc.query("SELECT * FROM purchase_item WHERE purchase_id=20 ORDER BY line_number",(r,n)->{
            long id=r.getLong("id");
            var units=jdbc.query("SELECT * FROM product_serial_unit WHERE purchase_item_id=? ORDER BY id",(s,i)->PurchaseSerialUnit.builder().id(s.getLong("id"))
                .productId(s.getLong("product_id")).purchaseItemId(s.getLong("purchase_item_id")).vin(s.getString("vin")).chassisNumber(s.getString("chassis_number"))
                .engineNumber(s.getString("engine_number")).color(s.getString("color")).yearMake(s.getObject("year_make",Integer.class)).duaNumber(s.getString("dua_number"))
                .duaItem(s.getObject("dua_item",Integer.class)).status(s.getString("status")).build(),id);
            return PurchaseItem.builder().id(id).productId(r.getLong("product_id")).lineNumber(r.getInt("line_number")).description(r.getString("description"))
                .quantity(r.getBigDecimal("quantity")).unitCost(r.getBigDecimal("unit_cost")).serialUnits(units).build();
        });
        return jdbc.queryForObject("SELECT * FROM purchase WHERE id=20",(r,n)->Purchase.builder().id(20L).status(r.getString("status"))
            .stockEntryStatus(r.getString("stock_entry_status")).total(r.getBigDecimal("total")).editCount(r.getInt("edit_count")).items(items).build());
    }
    @AfterEach void cleanup() { if(schema!=null && schema.matches("purchase_recovery_[a-f0-9]{32}")) admin.execute("DROP SCHEMA "+schema+" CASCADE"); }
    RecoverPurchaseSerialsRequest request() { return new RecoverPurchaseSerialsRequest("Recuperación de identidades de prueba",BigDecimal.valueOf(2),List.of(PurchaseSerialPersistenceTest.unit(1),PurchaseSerialPersistenceTest.unit(2))); }
    Purchase recover() { return tx.execute(s->service.recoverSerials(20L,30L,request(),"operador")); }
    @Test void recoveryAndReplayAddIdentitiesOnceWhileStockCostTotalsAndLedgerStayUnchanged() {
        recover();recover();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM product_serial_unit WHERE purchase_item_id=30",Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM product_serial_unit WHERE purchase_item_id=31",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT quantity_on_hand FROM product_stock WHERE product_id=10",BigDecimal.class)).isEqualByComparingTo("2");
        assertThat(jdbc.queryForObject("SELECT average_cost FROM product_stock WHERE product_id=10",BigDecimal.class)).isEqualByComparingTo("10");
        assertThat(jdbc.queryForObject("SELECT total FROM purchase WHERE id=20",BigDecimal.class)).isEqualByComparingTo("50");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM product_stock_movement",Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM purchase_edit_history",Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT before_snapshot->'items'->0->'serialUnits' FROM purchase_edit_history",String.class)).isEqualTo("[]");
        verifyNoInteractions(stock);
    }
    @Test void twoSimultaneousRecoveriesSerializeOnThePurchaseAndProduceOnlyOneSetAndHistoryEntry() throws Exception {
        var pool=Executors.newFixedThreadPool(2);
        try { var first=pool.submit(this::recover);var second=pool.submit(this::recover);first.get(5,TimeUnit.SECONDS);second.get(5,TimeUnit.SECONDS); }
        finally { pool.shutdownNow(); }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM product_serial_unit",Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT edit_count FROM purchase WHERE id=20",Integer.class)).isEqualTo(1);
    }
    @Test void aFailureWritingHistoryRollsBackEveryInsertedSerialAndTheAuditCounter() {
        jdbc.execute("ALTER TABLE purchase_edit_history ADD CONSTRAINT forced_failure CHECK(edit_number<0)");
        assertThatThrownBy(this::recover).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM product_serial_unit",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT edit_count FROM purchase WHERE id=20",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM product_stock_movement",Integer.class)).isEqualTo(2);
    }
    @Test void laterOutboundMovementsBlockAutomaticRecoveryEvenWhenAggregateStockLooksSufficient() {
        jdbc.execute("UPDATE product_stock SET quantity_on_hand=100 WHERE product_id=10; INSERT INTO product_stock_movement(product_id,movement_type,source_table,source_id,quantity_in,quantity_out) VALUES(10,'OUT_SALE','sale_item',999,0,1)");
        assertThatThrownBy(this::recover).isInstanceOf(com.paulfernandosr.possystembackend.purchase.domain.exception.PurchaseApiException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM product_serial_unit",Integer.class)).isZero();
    }
    @Test void anExistingPhysicalIdentityElsewhereCannotBeClaimedAsAdditionalUnidentifiedStock() {
        jdbc.update("INSERT INTO product_serial_unit(product_id,purchase_item_id,vin,status) VALUES(10,999,'EXISTING-IDENTITY','EN_ALMACEN')");
        assertThatThrownBy(this::recover).isInstanceOf(com.paulfernandosr.possystembackend.purchase.domain.exception.PurchaseApiException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM product_serial_unit WHERE purchase_item_id=30",Integer.class)).isZero();
    }
}
