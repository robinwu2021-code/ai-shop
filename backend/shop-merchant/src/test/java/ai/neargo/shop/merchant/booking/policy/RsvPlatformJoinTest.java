package ai.neargo.shop.merchant.booking.policy;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.merchant.booking.entity.MchResource;
import ai.neargo.shop.merchant.dto.ScheduleRuleFactRow;
import ai.neargo.shop.merchant.dto.ScheduleRuleResourceRow;
import ai.neargo.shop.spi.personnel.StaffEmploymentFactsPort;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** 应用层联表与原联平台表 SQL 逐条等价（TDD-预约资源改走平台接口 §2.1，AC3）。 */
class RsvPlatformJoinTest {
    private static final LocalDateTime AT = LocalDateTime.parse("2026-12-03T02:00:00");

    private final FakePlatform platform = new FakePlatform();
    private final RsvPlatformJoin join = new RsvPlatformJoin(platform);

    @Test
    void effective_facts_keep_one_row_per_effective_assignment_and_drop_platform_misses() {
        platform.store("S", "ACTIVE", true);
        platform.store("T", "ACTIVE", true);
        platform.employ("P1", "ACTIVE", "A2", "S", "ACTIVE", true, AT.minusDays(1), null);
        platform.employ("P1", "ACTIVE", "A1", "S", "ACTIVE", true, AT.minusDays(9), AT.plusDays(1));
        platform.employ("P2", "INACTIVE", "A3", "S", "ACTIVE", true, AT.minusDays(1), null);
        platform.employ("P3", "ACTIVE", "A4", "S", "ACTIVE", true, AT.plusHours(1), null);
        platform.employ("P4", "ACTIVE", "A5", "S", "ENDED", true, AT.minusDays(1), null);
        platform.employ("P5", "ACTIVE", "A6", "T", "ACTIVE", true, AT.minusDays(1), null);
        platform.employ("P6", "ACTIVE", "A7", "S", "ACTIVE", true, AT.minusDays(2), AT);

        var rows = join.effectiveFacts("MAIN", "E", "S", List.of(staff("R1", "P1"), staff("R2", "P2"),
                staff("R3", "P3"), staff("R4", "P4"), staff("R5", "P5"), staff("R6", "P6"),
                room("R7", "S"), room("R8", "T")), AT);

        assertThat(rows).extracting(r -> r.resourceNo() + "/" + r.personnelNo() + "/" + r.storeNo())
                .containsExactly("R1/P1/null", "R1/P1/null", "R7/null/S");
        assertThat(rows).allMatch(r -> "S".equals(r.sourceStoreNo()) && "E".equals(r.entityNo()));
    }

    @Test
    void effective_facts_need_a_live_owner_and_an_order_accepting_store() {
        platform.store("S", "ACTIVE", false);
        assertThat(join.effectiveFacts("MAIN", "E", "S", List.of(room("R7", "S")), AT)).isEmpty();

        platform.store("S", "ACTIVE", true);
        platform.entityActive = false;
        assertThat(join.effectiveFacts("MAIN", "E", "S", List.of(room("R7", "S")), AT)).isEmpty();
        assertThat(join.activeScope("MAIN", "E", "S")).isNull();

        platform.entityActive = true;
        assertThat(join.activeScope("MAIN", "E", "S")).isNotNull();
        assertThat(join.activeScope("MAIN", "E", "GONE")).isNull();
    }

    @Test
    void candidates_respect_public_visibility_and_limit() {
        platform.store("S", "ACTIVE", true);
        platform.employ("P1", "ACTIVE", "A1", "S", "ACTIVE", false, AT.minusDays(1), null);
        platform.employ("P2", "ACTIVE", "A2", "S", "ACTIVE", true, AT.minusDays(1), null);
        var rows = List.of(staff("R3", "P1"), staff("R2", "P2"), room("R1", "S"), room("R0", "T"));

        assertThat(join.candidateIds("MAIN", "E", "S", rows, AT, true, 20)).containsExactly("R1", "R2");
        assertThat(join.candidateIds("MAIN", "E", "S", rows, AT, false, 20)).containsExactly("R1", "R2", "R3");
        assertThat(join.candidateIds("MAIN", "E", "S", rows, AT, false, 2)).containsExactly("R1", "R2");
    }

    @Test
    void window_rules_clip_staff_by_rule_store_employment_and_keep_physical_in_the_requested_store() {
        platform.store("S", "ACTIVE", true);
        platform.store("T", "ACTIVE", true);
        platform.store("U", "ACTIVE", false);
        var from = AT;
        var until = AT.plusDays(7);
        platform.employ("P1", "ACTIVE", "A2", "T", "ACTIVE", true, from.minusDays(30), null);
        platform.employ("P1", "ACTIVE", "A1", "S", "ACTIVE", true, from.plusDays(1), from.plusDays(3));
        platform.employ("P1", "ACTIVE", "A9", "S", "ACTIVE", true, until, null);
        platform.employ("P1", "ACTIVE", "A8", "U", "ACTIVE", true, from.minusDays(1), null);

        var rows = join.windowRules("MAIN", "E", "S", List.of(rule("W3", "R1", "U", "STAFF", null, "P1"),
                rule("W2", "R1", "T", "STAFF", null, "P1"), rule("W1", "R1", "S", "STAFF", null, "P1"),
                rule("W4", "R2", "S", "ROOM", "S", null), rule("W5", "R3", "T", "ROOM", "T", null)), from, until);

        assertThat(rows).extracting(r -> r.resourceNo() + "/" + r.ruleNo() + "/" + r.storeNo() + "/"
                + r.assignmentNo()).containsExactly("R1/W1/S/A1", "R1/W2/T/A2", "R2/W4/S/null");
        assertThat(rows).allMatch(r -> "S".equals(r.requestedStoreNo()));
        ScheduleRuleFactRow first = rows.get(0);
        assertThat(first.staff()).isTrue();
        assertThat(first.employmentFrom()).isEqualTo(from.plusDays(1));
        assertThat(first.employmentTo()).isEqualTo(from.plusDays(3));
    }

    @Test
    void window_rules_need_an_active_requested_store() {
        platform.store("S", "PAUSED", true);
        assertThat(join.windowRules("MAIN", "E", "S", List.of(rule("W4", "R2", "S", "ROOM", "S", null)), AT,
                AT.plusDays(1))).isEmpty();
    }

    @Test
    void store_staff_matches_the_old_exists_subquery() {
        platform.employ("P1", "INACTIVE", "A1", "S", "ACTIVE", true, AT.plusDays(3), null);
        platform.employ("P2", "ACTIVE", "A2", "S", "ACTIVE", true, AT.minusDays(9), AT.minusDays(1));
        platform.employ("P3", "ACTIVE", "A3", "S", "ENDED", true, AT.minusDays(9), null);
        platform.employ("P4", "ACTIVE", "A4", "T", "ACTIVE", true, AT.minusDays(9), null);
        assertThat(join.storeStaff("MAIN", "E", "S", List.of("P1", "P2", "P3", "P4"), AT)).containsExactly("P1");
    }

    private static MchResource staff(String no, String personnel) {
        var r = new MchResource();
        r.setResourceNo(no);
        r.setResourceType("STAFF");
        r.setPersonnelNo(personnel);
        r.setName(no);
        r.setCapacity(1);
        return r;
    }

    private static MchResource room(String no, String store) {
        var r = new MchResource();
        r.setResourceNo(no);
        r.setResourceType("ROOM");
        r.setStoreNo(store);
        r.setName(no);
        r.setCapacity(2);
        return r;
    }

    private static ScheduleRuleResourceRow rule(String ruleNo, String resourceNo, String ruleStore, String type,
            String resourceStore, String personnel) {
        return new ScheduleRuleResourceRow(ruleNo, resourceNo, ruleStore, type, resourceStore, personnel,
                "Asia/Shanghai", 127, 600, 1200, 0, LocalDate.parse("2026-01-01"), null);
    }

    /** 模拟平台端口：按 SQL 的语义只做「未删 + 区间相交 + 人员/门店命中」，状态原样交给调用方。 */
    private static final class FakePlatform implements StaffEmploymentFactsPort {
        boolean entityActive = true;
        final Map<String, StoreFact> stores = new HashMap<>();
        final List<Employment> employments = new ArrayList<>();

        void store(String no, String status, boolean accepting) {
            stores.put(no, new StoreFact(no, status, accepting));
        }

        void employ(String personnel, String personnelStatus, String assignment, String store, String status,
                boolean visible, LocalDateTime from, LocalDateTime to) {
            employments.add(new Employment(personnel, personnelStatus, assignment, store, status, visible,
                    utc(from), to == null ? null : utc(to)));
        }

        @Override
        public OwnerFacts owner(String tenantNo, String entityNo, Set<String> storeNos) {
            var hit = new HashMap<String, StoreFact>();
            storeNos.forEach(no -> {
                if (stores.containsKey(no)) {
                    hit.put(no, stores.get(no));
                }
            });
            return new OwnerFacts(entityActive, hit);
        }

        @Override
        public List<Employment> employments(EmploymentQuery query) {
            return employments.stream().filter(e -> query.personnelNos().contains(e.personnelNo())
                    && query.storeNos().contains(e.storeNo())
                    && (query.from() == null || e.validTo() == null || e.validTo().isAfter(query.from()))
                    && (query.until() == null || e.validFrom().isBefore(query.until()))).toList();
        }

        private static Instant utc(LocalDateTime value) {
            return value.toInstant(ZoneOffset.UTC);
        }
    }
}
