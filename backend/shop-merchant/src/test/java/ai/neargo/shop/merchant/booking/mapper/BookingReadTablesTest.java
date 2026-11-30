package ai.neargo.shop.merchant.booking.mapper;

import ai.neargo.shop.merchant.booking.mapper.BookingMappers.PersonnelSkillMapper;
import ai.neargo.shop.merchant.booking.mapper.BookingMappers.ResourceMapper;
import ai.neargo.shop.merchant.booking.port.ResourceCandidatesPortImpl;
import ai.neargo.shop.merchant.dto.PersonnelAssignmentFactRow;
import ai.neargo.shop.merchant.mapper.MerchantMappers.PersonnelPositionMapper;
import ai.neargo.shop.merchant.mapper.MerchantMappers.PersonnelStoreMapper;
import ai.neargo.shop.merchant.port.PersonnelFactsPortImpl;
import ai.neargo.shop.spi.personnel.PersonnelFactsPort;
import ai.neargo.shop.spi.resource.ResourceBookingPort;
import ai.neargo.shop.spi.resource.ResourceCandidatesPort;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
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

    @Test void candidateEnumerationUsesCanonicalResourceAndPlatformEmployment() {
        var tables = new BookingReadTables("platform_fixture", "trade_fixture");
        var resources = mock(ResourceMapper.class);
        var at = Instant.parse("2026-12-01T02:00:00Z");
        var local = LocalDateTime.parse("2026-12-01T02:00:00");
        when(resources.selectCandidateIds("MAIN", "E", "S", local, true, 20)).thenAnswer(invocation -> {
            String sql = ResourceMapper.class.getMethod("selectCandidateIds", String.class, String.class,
                    String.class, LocalDateTime.class, boolean.class, int.class)
                    .getAnnotation(org.apache.ibatis.annotations.Select.class).value()[0];
            String routed = tables.route(sql);
            assertTrue(routed.contains("FROM `trade_fixture`.rsv_resource r"), routed);
            assertTrue(routed.contains("JOIN `platform_fixture`.mch_personnel_store a"), routed);
            assertTrue(routed.contains("a.public_visible=1"), routed);
            return List.of();
        });
        var port = new ResourceCandidatesPortImpl(null, resources, null, null, null, null, null, null, null, emptyProvider());
        var scope = new ResourceBookingPort.Scope("MAIN", "E", "S");
        assertEquals(List.of(), port.candidates(new ResourceCandidatesPort.Query(scope, true, at, 20)));
    }

    @Test void personnelFactsUseCanonicalQualificationsInsideTheOwnerSnapshot() {
        var tables = new BookingReadTables("platform_fixture", "trade_fixture");
        var stores = mock(PersonnelStoreMapper.class);
        var positions = mock(PersonnelPositionMapper.class);
        var skills = mock(PersonnelSkillMapper.class);
        var transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        var at = Instant.parse("2026-12-01T02:00:00Z");
        var local = LocalDateTime.parse("2026-12-01T02:00:00");
        when(stores.selectEffectiveAssignments("MAIN", "E", "S", Set.of("P"), local))
                .thenReturn(List.of(new PersonnelAssignmentFactRow("A", "P", "Staff", null, true, 0, local, null)));
        when(skills.selectEffectiveByPersonnel("MAIN", "E", "S", Set.of("P"), local)).thenAnswer(invocation -> {
            String sql = PersonnelSkillMapper.class.getMethod("selectEffectiveByPersonnel", String.class,
                    String.class, String.class, Set.class, LocalDateTime.class)
                    .getAnnotation(org.apache.ibatis.annotations.Select.class).value()[0];
            String routed = tables.route(sql);
            assertTrue(routed.contains("FROM `trade_fixture`.rsv_personnel_skill k"), routed);
            assertTrue(routed.contains("JOIN `platform_fixture`.mch_personnel p"), routed);
            assertTrue(routed.contains("k.status='VERIFIED'"), routed);
            return List.of();
        });
        var port = new PersonnelFactsPortImpl(stores, positions, skills, transactions);
        var facts = port.getBatch(new PersonnelFactsPort.Query("MAIN", "E", "S", Set.of("P"), at));
        assertEquals("A", facts.getFirst().assignmentNo());
    }

    private static <T> org.springframework.beans.factory.ObjectProvider<T> emptyProvider() {
        return new org.springframework.beans.factory.support.StaticListableBeanFactory().getBeanProvider(
                org.springframework.core.ResolvableType.forClass(Object.class));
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
