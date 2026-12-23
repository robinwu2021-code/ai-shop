package ai.neargo.shop.beauty.scenario;

import ai.neargo.shop.spi.personnel.StaffEmploymentFactsPort;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 美业预约测试的资源种子（TDD-美业预约收口行业库 B3）：行业库 {@code rsv_*} 里每位技师一条主体级 STAFF 资源
 * {@code R<n>}（人员 {@code P<n>}），全天在 S 店可约，有商品 G 的技能；平台任职由 {@link #platform()} 回答。
 */
final class BookingSeed {
    private BookingSeed() {}

    static void staff(JdbcTemplate sql, int count) {
        for (int n = 1; n <= count; n++) technician(sql, n);
    }

    /** 再加第 {@code n} 位技师。 */
    static void technician(JdbcTemplate sql, int n) {
        sql.update("INSERT INTO rsv_resource (tenant_no,entity_no,resource_no,store_no,resource_type,personnel_no,"
                + "name,capacity,status) VALUES ('MAIN','E',?,NULL,'STAFF',?,?,1,'ACTIVE')", "R" + n, "P" + n,
                "Technician " + n);
        sql.update("INSERT INTO rsv_schedule_rule (tenant_no,entity_no,rule_no,rule_type,resource_no,store_no,"
                + "timezone,weekday_mask,start_minute,end_minute,end_day_offset,valid_from,status) VALUES "
                + "('MAIN','E',?,'WEEKLY',?,'S','UTC',127,0,0,1,'2020-01-01','ACTIVE')", "W" + n, "R" + n);
        sql.update("INSERT INTO rsv_personnel_skill (tenant_no,entity_no,skill_no,personnel_no,goods_no,valid_from,"
                + "status) VALUES ('MAIN','E',?,?,'G','2020-01-01 00:00:00','VERIFIED')", "K" + n, "P" + n);
    }

    /** 主体 E 在用；S、T 店营业；P1..P9 在两店都有在职任职。 */
    static StaffEmploymentFactsPort platform() {
        return new StaffEmploymentFactsPort() {
            @Override
            public OwnerFacts owner(String tenantNo, String entityNo, Set<String> storeNos) {
                var stores = new HashMap<String, StoreFact>();
                for (String no : storeNos)
                    if (Set.of("S", "T").contains(no)) stores.put(no, new StoreFact(no, "ACTIVE", true));
                return new OwnerFacts("E".equals(entityNo), stores);
            }

            @Override
            public List<Employment> employments(EmploymentQuery query) {
                return query.personnelNos().stream().filter(p -> p.matches("P[1-9]"))
                        .flatMap(p -> query.storeNos().stream().filter(Set.of("S", "T")::contains)
                                .map(store -> new Employment(p, "ACTIVE", "A" + p + store, store, "ACTIVE", true,
                                        Instant.parse("2020-01-01T00:00:00Z"), null)))
                        .toList();
            }
        };
    }
}
