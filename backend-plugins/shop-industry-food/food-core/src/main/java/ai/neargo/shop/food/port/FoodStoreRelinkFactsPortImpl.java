package ai.neargo.shop.food.port;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.food.config.FoodFeatures;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration.PersistenceEnabled;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import ai.neargo.shop.spi.user.StoreRelinkIndustryFactsPort;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** All original rows count, including cancelled and archived business history. */
@Component
@Conditional(PersistenceEnabled.class)
public final class FoodStoreRelinkFactsPortImpl implements StoreRelinkIndustryFactsPort {
    private final JdbcTemplate orders;
    private final JdbcTemplate main;
    private final boolean channel;
    private StoreOwnershipWritePort ownershipWrites;
    @Autowired(required = false)
    public void setOwnershipWrites(StoreOwnershipWritePort ownershipWrites) {
        this.ownershipWrites = ownershipWrites;
    }
    // Original caller/sourceOwner contracts do not map to frozen commerce business-type codes.
    @Override public Set<String> businessTypes() { return Set.of(); }
    /** 单库：同一个库，外卖平台功能视为打开。 */
    public FoodStoreRelinkFactsPortImpl(JdbcTemplate jdbc) { this(jdbc, jdbc, true); }

    FoodStoreRelinkFactsPortImpl(JdbcTemplate orders, JdbcTemplate main, boolean channel) {
        this.orders = orders;
        this.main = main;
        this.channel = channel;
    }

    @Autowired
    public FoodStoreRelinkFactsPortImpl(@Qualifier(ModuleDataSources.INDUSTRY_DATA_SOURCE) DataSource industry,
            @Qualifier("dataSource") DataSource main, Environment environment) {
        this(new JdbcTemplate(industry), new JdbcTemplate(main), FoodFeatures.of(environment).channel());
    }

    @Override public Facts inspect(String tenant, String entity, String store) {
        boolean history = found(orders, "fnb_order_batch", tenant, entity, store);
        if (channel) {
            history |= found(main, "fnb_channel_order_source", tenant, entity, store);
            history |= found(main, "fnb_channel_import_guard", tenant, entity, store);
        }
        return new Facts(ownershipWrites != null, history);
    }

    private static boolean found(JdbcTemplate jdbc, String table, String tenant, String entity, String store) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM " + table + " WHERE tenant_no=? AND (store_no=? OR (entity_no=? AND (store_no IS NULL OR store_no=''))))",
                Boolean.class, tenant, store, entity));
    }
}
