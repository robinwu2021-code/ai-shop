package ai.neargo.shop.merchant.port;

import ai.neargo.shop.common.config.PlatformJdbcConfiguration;
import ai.neargo.shop.spi.org.StoreChainPort;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** 门店所属连锁：读生效中的连锁成员行、连锁与门店主体（平台基础库）。 */
@Component
public class StoreChainPortImpl implements StoreChainPort {

    /** 成员生效、连锁在用共用的状态值 */
    static final String ACTIVE = "ACTIVE";

    private final JdbcTemplate jdbc;

    public StoreChainPortImpl(@Qualifier(PlatformJdbcConfiguration.PLATFORM_JDBC_TEMPLATE) JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Chain> chainOf(String tenantNo, String storeNo) {
        return jdbc.query("""
                SELECT c.chain_no, c.brand_no, c.management_no, c.entity_no, s.entity_no, e.management_no,
                       c.scope_revision
                  FROM mch_chain_store b
                  JOIN mch_chain c ON c.tenant_no = b.tenant_no AND c.chain_no = b.chain_no
                                  AND c.status = ? AND c.deleted = 0
                  JOIN mch_store s ON s.tenant_no = b.tenant_no AND s.store_no = b.store_no AND s.deleted = 0
                  LEFT JOIN mch_entity e ON e.tenant_no = s.tenant_no AND e.entity_no = s.entity_no AND e.deleted = 0
                 WHERE b.tenant_no = ? AND b.store_no = ? AND b.status = ? AND b.deleted = 0
                """, (rs, i) -> new Chain(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getLong(7)),
                ACTIVE, tenantNo, storeNo, ACTIVE).stream().findFirst();
    }
}
