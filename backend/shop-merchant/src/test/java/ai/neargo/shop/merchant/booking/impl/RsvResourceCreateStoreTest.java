package ai.neargo.shop.merchant.booking.impl;

import ai.neargo.shop.merchant.booking.entity.MchResource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.junit.jupiter.api.Assertions.*;

class RsvResourceCreateStoreTest {
    @Test
    void resourceAndReceiptCommitAndRollbackTogether() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:rsv_resource_create;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE SCHEMA trade_fixture");
        jdbc.execute("""
                CREATE TABLE trade_fixture.rsv_resource (
                    tenant_no VARCHAR(32), entity_no VARCHAR(32), resource_no VARCHAR(32) PRIMARY KEY,
                    store_no VARCHAR(32), resource_type VARCHAR(24), name VARCHAR(64), capacity INT,
                    status VARCHAR(10), version BIGINT, deleted INT, created_by VARCHAR(64), updated_by VARCHAR(64)
                )
                """);
        jdbc.execute("CREATE TABLE receipt_fixture (receipt VARCHAR(32) PRIMARY KEY)");
        var store = new RsvResourceCreateStore(ds, new DataSourceTransactionManager(ds), "trade_fixture");
        var row = new MchResource();
        row.setTenantNo("MAIN");
        row.setEntityNo("E");
        row.setStoreNo("S");
        row.setResourceNo("R");
        row.setResourceType("ROOM");
        row.setName("QA room");
        row.setStatus("ACTIVE");
        row.setCapacity(1);
        row.setVersion(1L);
        row.setCreatedBy("operator");
        row.setUpdatedBy("operator");

        assertThrows(IllegalStateException.class, () -> store.write(() -> {
            jdbc.update("INSERT INTO receipt_fixture VALUES ('key')");
            assertEquals(1, store.insert(row));
            throw new IllegalStateException("failed after resource insert");
        }));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM trade_fixture.rsv_resource", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM receipt_fixture", Integer.class));

        store.write(() -> {
            jdbc.update("INSERT INTO receipt_fixture VALUES ('key')");
            return store.insert(row);
        });
        assertEquals("QA room", jdbc.queryForObject("SELECT name FROM trade_fixture.rsv_resource WHERE store_no='S'", String.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM receipt_fixture", Integer.class));
    }
}
