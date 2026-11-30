package ai.neargo.shop.merchant.booking.impl;

import ai.neargo.shop.merchant.booking.entity.MchResource;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Resource creation on the same connection as the existing primary idempotency mapper. */
@Component
@ConditionalOnProperty(name = "shop.booking.rsv-create.enabled", havingValue = "true")
public class RsvResourceCreateStore {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final String insertSql;

    public RsvResourceCreateStore(@Qualifier("dataSource") DataSource primary,
                                  @Qualifier("transactionManager") PlatformTransactionManager manager,
                                  @Value("${shop.booking.rsv-read.trade-schema}") String tradeSchema) {
        if (!tradeSchema.matches("[A-Za-z0-9_]+")) {
            throw new IllegalArgumentException("Invalid reservation schema");
        }
        jdbc = new JdbcTemplate(primary);
        transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        insertSql = """
                INSERT INTO `%s`.rsv_resource
                    (tenant_no,entity_no,resource_no,store_no,resource_type,name,capacity,status,
                     version,deleted,created_by,updated_by)
                VALUES (?,?,?,?,?,?,?,?,?,0,?,?)
                """.formatted(tradeSchema);
    }

    <T> T write(Supplier<T> action) {
        return transaction.execute(status -> action.get());
    }

    int insert(MchResource row) {
        return jdbc.update(insertSql, row.getTenantNo(), row.getEntityNo(), row.getResourceNo(),
                row.getStoreNo(), row.getResourceType(), row.getName(), row.getCapacity(), row.getStatus(),
                row.getVersion(), row.getCreatedBy(), row.getUpdatedBy());
    }
}
