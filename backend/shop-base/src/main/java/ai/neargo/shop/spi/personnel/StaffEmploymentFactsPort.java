package ai.neargo.shop.spi.personnel;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 平台的主体、门店与人员任职事实，供门店交易库的预约资源做应用层联表（TDD-预约资源改走平台接口）。
 *
 * <p>只读、不加锁；可以在调用方事务里调用 —— 平台读另取连接，不参与调用方事务（TDD-零售域对齐门店交易库 T13）。
 */
public interface StaffEmploymentFactsPort {

    OwnerFacts owner(String tenantNo, String entityNo, Set<String> storeNos);

    /** 未删人员的未删任职，有效区间与 {@code [from, until)} 相交；状态由调用方筛。 */
    List<Employment> employments(EmploymentQuery query);

    /** {@code entityActive}：主体 ACTIVE、未归档、未删。已删的门店不在 {@code stores} 里。 */
    record OwnerFacts(boolean entityActive, Map<String, StoreFact> stores) {
        public OwnerFacts {
            stores = Map.copyOf(stores);
        }
    }

    record StoreFact(String storeNo, String status, boolean acceptingOrders) {
    }

    /** {@code from}、{@code until} 为空表示该端不限。 */
    record EmploymentQuery(String tenantNo, String entityNo, Set<String> personnelNos, Set<String> storeNos,
            Instant from, Instant until) {
        public EmploymentQuery {
            if (blank(tenantNo) || blank(entityNo) || personnelNos == null || personnelNos.isEmpty()
                    || personnelNos.size() > 500 || personnelNos.stream().anyMatch(EmploymentQuery::blank)
                    || storeNos == null || storeNos.isEmpty() || storeNos.size() > 50
                    || storeNos.stream().anyMatch(EmploymentQuery::blank)
                    || (from != null && until != null && !from.isBefore(until))) {
                throw new IllegalArgumentException("explicit owner, 1..500 personnel, 1..50 stores and a valid range");
            }
            personnelNos = Set.copyOf(personnelNos);
            storeNos = Set.copyOf(storeNos);
        }

        private static boolean blank(String value) {
            return value == null || value.isBlank();
        }
    }

    record Employment(String personnelNo, String personnelStatus, String assignmentNo, String storeNo,
            String status, boolean publicVisible, Instant validFrom, Instant validTo) {
    }
}
