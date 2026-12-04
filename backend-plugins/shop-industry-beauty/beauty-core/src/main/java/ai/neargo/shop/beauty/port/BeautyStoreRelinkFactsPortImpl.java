package ai.neargo.shop.beauty.port;

import ai.neargo.shop.spi.user.StoreRelinkIndustryFactsPort;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** All original rows count, including cancelled and archived business history. */
@Component
public final class BeautyStoreRelinkFactsPortImpl implements StoreRelinkIndustryFactsPort {
    /** 预约、修订、工单、接待操作都在行业库（TDD-美业预约收口行业库 B3）。 */
    private final JdbcTemplate industry;
    private ai.neargo.shop.spi.user.StoreOwnershipWritePort ownershipWrites;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setOwnershipWrites(ai.neargo.shop.spi.user.StoreOwnershipWritePort ownershipWrites) {
        this.ownershipWrites = ownershipWrites;
    }
    // Original caller/sourceOwner contracts do not map to frozen commerce business-type codes.
    @Override public java.util.Set<String> businessTypes() { return java.util.Set.of(); }
    public BeautyStoreRelinkFactsPortImpl(JdbcTemplate industry) { this.industry = industry; }
    @org.springframework.beans.factory.annotation.Autowired
    public BeautyStoreRelinkFactsPortImpl(
            @org.springframework.beans.factory.annotation.Qualifier(
                    ai.neargo.shop.common.config.ModuleDataSources.INDUSTRY_DATA_SOURCE) javax.sql.DataSource industry) {
        this(new JdbcTemplate(industry));
    }
    private static final List<String> TABLES=List.of("bty_appointment","bty_appointment_revision","bty_work_order","bty_reception_operation");
    @Override public Facts inspect(String tenant, String entity, String store) {
        boolean history=false;
        for (String table:TABLES) {
            boolean found=Boolean.TRUE.equals(industry.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM " + table + " WHERE tenant_no=? AND (store_no=? OR (entity_no=? AND (store_no IS NULL OR store_no=''))))",
                    Boolean.class,tenant,store,entity));
            history |= found;
        }
        return new Facts(ownershipWrites != null,history);
    }
}
