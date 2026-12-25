package ai.neargo.shop.platform.port;

import ai.neargo.shop.common.config.AbsentTables;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.config.PlatformJdbcConfiguration;
import ai.neargo.shop.spi.user.StoreRelinkHostFactsPort;
import java.util.Map;
import java.util.List;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Host history evidence only. It neither proves financial cleanliness nor fences concurrent writes.
 *
 * <p>订单与商品在门店交易库，进件申请在平台基础库，券在会员营销库，各点名自己的句柄。
 */
@Component
public class StoreRelinkHostFactsPortImpl implements StoreRelinkHostFactsPort {
    private final NamedParameterJdbcTemplate trade;
    private final NamedParameterJdbcTemplate platform;
    private final NamedParameterJdbcTemplate member;

    public StoreRelinkHostFactsPortImpl(
            @Qualifier(PlatformJdbcConfiguration.TRADE_JDBC_TEMPLATE) JdbcTemplate trade,
            @Qualifier(PlatformJdbcConfiguration.PLATFORM_JDBC_TEMPLATE) JdbcTemplate platform,
            @Qualifier(ModuleDataSources.MEMBER_MARKETING_DATA_SOURCE) DataSource member) {
        this.trade = new NamedParameterJdbcTemplate(trade);
        this.platform = new NamedParameterJdbcTemplate(platform);
        this.member = new NamedParameterJdbcTemplate(member);
    }

    // History includes cancelled/voided and archived rows. A source-entity row without
    // an attributable store must not be treated as evidence that this store is clean.
    private static final String HISTORY = """
            SELECT CASE WHEN EXISTS (
              SELECT 1 FROM ord_pay_group o
              WHERE o.tenant_no=:tenant AND
                (o.store_no=:store OR (o.entity_no=:entity AND (o.store_no IS NULL OR o.store_no='')))
              UNION ALL
              SELECT 1 FROM ord_store_order s
              WHERE s.tenant_no=:tenant AND
                (s.store_no=:store OR (s.entity_no=:entity AND (s.store_no IS NULL OR s.store_no='')))
              UNION ALL
              SELECT 1 FROM ord_payment r
              WHERE r.tenant_no=:tenant AND
                (r.store_no=:store OR (r.entity_no=:entity AND (r.store_no IS NULL OR r.store_no='')))
              UNION ALL
              SELECT 1 FROM ord_after_sale a
              WHERE a.tenant_no=:tenant AND (
                EXISTS (SELECT 1 FROM ord_store_order s
                  WHERE s.tenant_no=a.tenant_no AND s.store_order_no=a.store_order_no AND
                    (s.store_no=:store OR (s.entity_no=:entity AND (s.store_no IS NULL OR s.store_no=''))))
                OR EXISTS (SELECT 1 FROM ord_pay_group o
                  WHERE o.tenant_no=a.tenant_no AND o.pay_group_no=a.pay_group_no AND
                    (o.store_no=:store OR (o.entity_no=:entity AND (o.store_no IS NULL OR o.store_no=''))))
                OR (a.entity_no=:entity
                  AND NOT EXISTS (SELECT 1 FROM ord_store_order s
                    WHERE s.tenant_no=a.tenant_no AND s.store_order_no=a.store_order_no)
                  AND NOT EXISTS (SELECT 1 FROM ord_pay_group o
                    WHERE o.tenant_no=a.tenant_no AND o.pay_group_no=a.pay_group_no))
              )
            ) THEN TRUE ELSE FALSE END
            """;

    private static final String PENDING_APPLY = """
            SELECT CASE WHEN EXISTS (
              SELECT 1 FROM mch_entity_apply
              WHERE tenant_no=:tenant AND entity_no=:entity AND deleted=0
                AND status IN ('PENDING','REVIEWING')
            ) THEN TRUE ELSE FALSE END
            """;

    /** 旧权益支付与渠道订单：功能没启用，正式库没建表（TDD-交易库迁移补齐在用表 §1.4）。没有表就没有历史。 */
    private static final List<String> OPTIONAL_STORE_HISTORY = List.of("ord_ent_service_order",
            "ord_external_certificate_use", "ord_channel_import", "ord_channel_admission_guard");

    /** 积分抵扣订单：同上，没启用就没有表。 */
    private static final List<String> OPTIONAL_POINTS = List.of("ord_points_binding", "ord_points_source_fact");

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, readOnly = true)
    public Facts inspect(String tenantNo, String entityNo, String storeNo) {
        var scope = Map.of("tenant", tenantNo, "entity", entityNo, "store", storeNo);
        boolean trades = Boolean.TRUE.equals(trade.queryForObject(HISTORY, scope, Boolean.class));
        trades |= storeHistory("ord_industry_order_source", scope);
        for (String table : OPTIONAL_STORE_HISTORY) {
            trades |= present(table) && storeHistory(table, scope);
        }
        // 券在会员营销库。发放、持有、使用都要先有模板，所以只看模板
        trades |= Boolean.TRUE.equals(member.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM ent_template WHERE tenant_no=:tenant AND entity_no=:entity)", scope, Boolean.class));
        // 用过活动的单：使用记录同在会员营销库
        trades |= Boolean.TRUE.equals(member.queryForObject("SELECT EXISTS(SELECT 1 FROM ent_usage WHERE tenant_no=:tenant "
                + "AND (store_no=:store OR (entity_no=:entity AND (store_no IS NULL OR store_no=''))))", scope, Boolean.class));
        // Product data is not moved by N1. Even drafts, deleted goods and zero stock
        // retain the old entity owner; a sibling's entity-wide catalog also blocks retirement.
        for (String table : List.of("prd_goods", "prd_store_sku", "prd_catalog_item")) {
            trades |= Boolean.TRUE.equals(trade.queryForObject("SELECT EXISTS(SELECT 1 FROM " + table
                    + " WHERE tenant_no=:tenant AND (entity_no=:entity OR store_no=:store))", scope, Boolean.class));
        }
        for (String table : List.of("prd_sku", "prd_goods_revision")) {
            trades |= Boolean.TRUE.equals(trade.queryForObject("SELECT EXISTS(SELECT 1 FROM " + table
                    + " WHERE tenant_no=:tenant AND entity_no=:entity)", scope, Boolean.class));
        }
        // Existing core points journals have globally unique store keys, not tenant columns;
        // their current contract is MAIN-only. No PAY points ledger is read here.
        for (String table : OPTIONAL_POINTS) {
            trades |= present(table) && Boolean.TRUE.equals(trade.queryForObject("SELECT EXISTS(SELECT 1 FROM " + table
                    + " WHERE :tenant='MAIN' AND store_no=:store)", scope, Boolean.class));
        }
        boolean pending = Boolean.TRUE.equals(platform.queryForObject(PENDING_APPLY, scope, Boolean.class));
        return new Facts(trades, pending);
    }

    private boolean storeHistory(String table, Map<String, String> scope) {
        return Boolean.TRUE.equals(trade.queryForObject("SELECT EXISTS(SELECT 1 FROM " + table
                + " WHERE tenant_no=:tenant AND (store_no=:store OR "
                + "(entity_no=:entity AND (store_no IS NULL OR store_no=''))))", scope, Boolean.class));
    }

    private boolean present(String table) {
        return AbsentTables.present(trade.getJdbcTemplate(), table);
    }
}
