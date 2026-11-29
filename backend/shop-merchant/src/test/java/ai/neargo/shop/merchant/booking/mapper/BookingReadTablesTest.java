package ai.neargo.shop.merchant.booking.mapper;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BookingReadTablesTest {
    @Test void onlyScopedReadsUseCanonicalSurfacesWithCrossSchemaJoins() {
        var tables = new BookingReadTables("platform_fixture", "trade_fixture");
        String sql = """
                SELECT r.name FROM mch_resource r JOIN mch_personnel p ON p.personnel_no=r.personnel_no
                JOIN mch_schedule_rule w ON w.resource_no=r.resource_no
                WHERE r.tenant_no=? AND r.entity_no=? AND w.store_no=?
                  AND EXISTS (SELECT 1 FROM mch_personnel_skill k WHERE k.personnel_no=p.personnel_no)
                """;
        assertEquals(sql, tables.route(sql));
        var routed = BookingReadTables.read(() -> tables.route(sql));
        assertTrue(routed.contains("`trade_fixture`.rsv_resource r"));
        assertTrue(routed.contains("`platform_fixture`.mch_personnel p"));
        assertTrue(routed.contains("FROM `trade_fixture`.rsv_schedule_rule WHERE local_date IS NULL AND weekday_mask IS NOT NULL) w"));
        assertTrue(routed.contains("FROM `trade_fixture`.rsv_personnel_skill k"));
        assertTrue(routed.contains("r.tenant_no=? AND r.entity_no=? AND w.store_no=?"));
        assertEquals(sql, tables.route(sql));
        assertThrows(IllegalStateException.class, () -> BookingReadTables.read(() -> { throw new IllegalStateException(); }));
        assertEquals(sql, tables.route(sql));
    }

    @Test void resourceReferencesRetainTableAliasWhenNoExplicitAliasIsPresent() {
        var tables = new BookingReadTables("platform_fixture", "trade_fixture");
        String sql = "SELECT * FROM mch_resource WHERE EXISTS (SELECT 1 FROM mch_personnel_store a "
                + "WHERE a.tenant_no=mch_resource.tenant_no)";
        var routed = BookingReadTables.read(() -> tables.route(sql));
        assertEquals("SELECT * FROM `trade_fixture`.rsv_resource AS mch_resource WHERE EXISTS "
                + "(SELECT 1 FROM `platform_fixture`.mch_personnel_store a WHERE a.tenant_no=mch_resource.tenant_no)", routed);
    }
}
