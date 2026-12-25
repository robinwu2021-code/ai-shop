package ai.neargo.shop.merchant.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchStoreMapper;
import ai.neargo.shop.merchant.mapper.MerchantMappers.PersonnelStoreMapper;
import ai.neargo.shop.spi.personnel.StaffEmploymentFactsPort;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.stereotype.Component;

/** 平台句柄读主体、门店、任职；不加锁、不开事务，调用方的交易事务不受影响（T13）。 */
@Component
public class StaffEmploymentFactsPortImpl implements StaffEmploymentFactsPort {
    private final MchStoreMapper stores;
    private final PersonnelStoreMapper assignments;

    public StaffEmploymentFactsPortImpl(MchStoreMapper stores, PersonnelStoreMapper assignments) {
        this.stores = stores;
        this.assignments = assignments;
    }

    @Override
    public OwnerFacts owner(String tenantNo, String entityNo, Set<String> storeNos) {
        if (tenantNo == null || entityNo == null || storeNos == null || storeNos.isEmpty() || storeNos.size() > 50) {
            throw new IllegalArgumentException("explicit owner and 1..50 stores required");
        }
        var rows = DataScopeContext.executeWithoutScope(() -> stores.selectOwnerStores(tenantNo, entityNo, storeNos));
        boolean active = !rows.isEmpty() && rows.get(0).entityActive();
        var facts = new HashMap<String, StoreFact>();
        for (var row : rows) {
            if (row.storeNo() != null) {
                facts.put(row.storeNo(), new StoreFact(row.storeNo(), row.status(), row.acceptingOrders()));
            }
        }
        return new OwnerFacts(active, facts);
    }

    @Override
    public List<Employment> employments(EmploymentQuery query) {
        Objects.requireNonNull(query, "query");
        var rows = DataScopeContext.executeWithoutScope(() -> assignments.selectEmployments(query.tenantNo(),
                query.entityNo(), query.personnelNos(), query.storeNos(), UtcTime.of(query.from()),
                        UtcTime.of(query.until())));
        if (rows.size() > 5000) {
            throw new IllegalStateException("too many employment rows");
        }
        return rows.stream().map(row -> new Employment(row.personnelNo(), row.personnelStatus(), row.assignmentNo(),
                row.storeNo(), row.status(), row.publicVisible(), UtcTime.instant(row.validFrom()),
                        UtcTime.instant(row.validTo()))).toList();
    }
}
