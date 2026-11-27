package com.paulfernandosr.possystembackend.product.application;

import com.paulfernandosr.possystembackend.product.domain.Product;
import com.paulfernandosr.possystembackend.product.domain.exception.ProductWriteException;
import com.paulfernandosr.possystembackend.product.domain.port.output.ProductVehicleSpecsRepository;
import com.paulfernandosr.possystembackend.product.infrastructure.adapter.output.PostgresProductRepository;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.anyLong;

@EnabledIfEnvironmentVariable(named="PRODUCT_CODE_TEST_JDBC_URL",matches="jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/product_code_test")
class ProductCodePostgresTest {
    JdbcTemplate admin,jdbc;String schema;UpdateProductInfoService service;TransactionTemplate tx;PostgresProductRepository repository;
    @BeforeEach void setup() {
        String url=System.getenv("PRODUCT_CODE_TEST_JDBC_URL"),password=System.getenv("PRODUCT_CODE_TEST_PASSWORD");
        admin=new JdbcTemplate(new DriverManagerDataSource(url,"postgres",password));
        schema="product_code_"+UUID.randomUUID().toString().replace("-","");admin.execute("CREATE SCHEMA "+schema);
        var data=new DriverManagerDataSource(url+"?currentSchema="+schema,"postgres",password);
        jdbc=new JdbcTemplate(data);tx=new TransactionTemplate(new DataSourceTransactionManager(data));
        jdbc.execute("""
          CREATE TABLE product(id BIGINT PRIMARY KEY,sku VARCHAR(100) UNIQUE NOT NULL,name VARCHAR(200),brand TEXT,model TEXT,
            product_type TEXT,existence_type_code TEXT,sunat_product_code TEXT,category TEXT,presentation TEXT,factor NUMERIC,
            manage_by_serial BOOLEAN,origin_type TEXT,origin_country TEXT,factory_code VARCHAR(100),compatibility TEXT,barcode VARCHAR(100) UNIQUE,
            warehouse_location TEXT,price_a NUMERIC,price_b NUMERIC,price_c NUMERIC,price_d NUMERIC,cost_reference NUMERIC,
            facturable_sunat BOOLEAN,affects_stock BOOLEAN,gift_allowed BOOLEAN,created_at TIMESTAMP DEFAULT now(),updated_at TIMESTAMP DEFAULT now());
          CREATE TABLE product_stock(product_id BIGINT PRIMARY KEY REFERENCES product,quantity NUMERIC);
          CREATE TABLE confirmed_document(id BIGINT PRIMARY KEY,product_id BIGINT REFERENCES product,sku_snapshot TEXT);
          INSERT INTO product(id,sku,barcode,factory_code,product_type,category,existence_type_code) VALUES(1,'OLD','OLD','OLD','BIEN','REPUESTOS','01'),(2,'TAKEN','TAKEN','TAKEN','BIEN','REPUESTOS','01');
          INSERT INTO product_stock VALUES(1,12);
          INSERT INTO confirmed_document VALUES(10,1,'OLD');
          """);
        repository=spy(new PostgresProductRepository(JdbcClient.create(data)));
        // Keep real locks and UPDATE bindings; only the read model's unrelated stock aggregations are excluded.
        doAnswer(call->{Long id=call.getArgument(0);return jdbc.query("SELECT * FROM product WHERE id=?",(r,n)->Product.builder()
            .id(r.getLong("id")).sku(r.getString("sku")).productType(r.getString("product_type")).category(r.getString("category"))
            .existenceTypeCode(r.getString("existence_type_code")).updatedAt(r.getTimestamp("updated_at").toLocalDateTime()).build(),id).stream().findFirst();})
            .when(repository).findById(anyLong());
        service=new UpdateProductInfoService(repository,mock(ProductVehicleSpecsRepository.class));
    }
    @AfterEach void cleanup() {if(schema!=null && schema.matches("product_code_[a-f0-9]{32}"))admin.execute("DROP SCHEMA "+schema+" CASCADE");}
    Product request(String code) {Product p=ProductCodeUpdateTest.product(code);p.setExpectedSku("OLD");return p;}
    void save(Product request){tx.executeWithoutResult(status->service.updateProductInfoById(1L,request));}
    void verifyStableReferences(){
        assertThat(jdbc.queryForObject("SELECT quantity FROM product_stock WHERE product_id=1",Integer.class)).isEqualTo(12);
        assertThat(jdbc.queryForObject("SELECT sku_snapshot FROM confirmed_document WHERE id=10",String.class)).isEqualTo("OLD");
        assertThat(jdbc.queryForObject("SELECT product_id FROM confirmed_document WHERE id=10",Long.class)).isEqualTo(1L);
    }
    @Test void renamesAllThreeFieldsOnTheSameIdAndPreservesStockAndHistoricalSnapshots(){
        save(request("XGP0201-03-04-BRAZUKA"));
        assertThat(jdbc.queryForObject("SELECT sku=barcode AND sku=factory_code FROM product WHERE id=1",Boolean.class)).isTrue();
        assertThat(jdbc.queryForObject("SELECT sku FROM product WHERE id=1",String.class)).isEqualTo("XGP0201-03-04-BRAZUKA");
        verifyStableReferences();
    }
    @Test void aDuplicateRollsBackAllCodeFields(){
        assertThatThrownBy(()->save(request("TAKEN"))).isInstanceOf(ProductWriteException.class);
        assertThat(jdbc.queryForObject("SELECT sku FROM product WHERE id=1",String.class)).isEqualTo("OLD");
        assertThat(jdbc.queryForObject("SELECT barcode FROM product WHERE id=1",String.class)).isEqualTo("OLD");
        assertThat(jdbc.queryForObject("SELECT factory_code FROM product WHERE id=1",String.class)).isEqualTo("OLD");
        verifyStableReferences();
    }
    @Test void twoEditorsCannotOverwriteOneAnothersRename() throws Exception {
        var pool=Executors.newFixedThreadPool(2);
        try {
            var a=pool.submit(()->attempt("NEW-A"));var b=pool.submit(()->attempt("NEW-B"));
            assertThat(List.of(a.get(10,TimeUnit.SECONDS),b.get(10,TimeUnit.SECONDS))).containsExactlyInAnyOrder("SAVED","PRODUCT_CODE_CHANGED");
        } finally {pool.shutdownNow();}
        assertThat(jdbc.queryForObject("SELECT sku=barcode AND sku=factory_code FROM product WHERE id=1",Boolean.class)).isTrue();
        verifyStableReferences();
    }
    @Test void theDatabaseTimestampAlsoProtectsOtherFieldsFromAnObsoleteForm() {
        var originalTime=jdbc.queryForObject("SELECT updated_at FROM product WHERE id=1",java.sql.Timestamp.class).toLocalDateTime();
        Product first=request("OLD");first.setExpectedUpdatedAt(originalTime);first.setName("Primer cambio");save(first);
        Product stale=request("OLD");stale.setExpectedUpdatedAt(originalTime);stale.setName("Cambio obsoleto");
        assertThatThrownBy(()->save(stale)).isInstanceOfSatisfying(ProductWriteException.class,
                error->assertThat(error.getCode()).isEqualTo("PRODUCT_CHANGED"));
        assertThat(jdbc.queryForObject("SELECT name FROM product WHERE id=1",String.class)).isEqualTo("Primer cambio");
        verifyStableReferences();
    }
    @Test void checksLegacyCodesAcrossFieldsAndStillResolvesConcurrentNewDuplicates() throws Exception {
        assertThat(repository.codeInUse("TAKEN",null)).isTrue();
        assertThat(repository.codeInUse("AVAILABLE",null)).isFalse();
        jdbc.update("UPDATE product SET factory_code='LEGACY-FACTORY' WHERE id=2");
        assertThatThrownBy(()->save(request("LEGACY-FACTORY"))).isInstanceOfSatisfying(ProductWriteException.class,
                error->assertThat(error.getCode()).isEqualTo("DUPLICATE_PRODUCT_CODE"));
        var pool=Executors.newFixedThreadPool(2);
        try {
            var a=pool.submit(()->tryCodeFor(1L,"OLD"));var b=pool.submit(()->tryCodeFor(2L,"TAKEN"));
            assertThat(List.of(a.get(10,TimeUnit.SECONDS),b.get(10,TimeUnit.SECONDS))).containsExactlyInAnyOrder("SAVED","CONFLICT");
        } finally {pool.shutdownNow();}
        assertThat(jdbc.queryForObject("SELECT count(*) FROM product WHERE sku='SAME-CODE'",Integer.class)).isEqualTo(1);
        verifyStableReferences();
    }
    String tryCodeFor(Long id,String expected){
        Product p=ProductCodeUpdateTest.product("SAME-CODE");p.setExpectedSku(expected);
        try{tx.executeWithoutResult(status->service.updateProductInfoById(id,p));return "SAVED";}
        catch(ProductWriteException | org.springframework.dao.DataIntegrityViolationException error){return "CONFLICT";}
    }
    String attempt(String code){try{save(request(code));return "SAVED";}catch(ProductWriteException error){return error.getCode();}}
}
