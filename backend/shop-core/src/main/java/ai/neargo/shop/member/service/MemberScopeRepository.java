package ai.neargo.shop.member.service;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.jdbc.JdbcTransactionStore;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 范围会员（{@code mbr_scope_member}、{@code mbr_scope_legacy_link}）、门店档案与品牌券受众快照的手写 SQL。
 *
 * <p><b>连接与事务都是会员营销句柄的</b>：这里读写的表（含它要对照的 {@code mbr_member}、
 * {@code mbr_store_profile}）全在会员营销库。此前用主库的连接与事务，分库后主库里没有这些表，
 * 下单入会、带门店号建会员走到范围同步就报缺表，连带把会员主档回滚（零售任务清单 T1.9）。
 *
 * <p>范围会员的写要先锁住「品牌 → 门店」的组织事实（{@code MemberOperatingScopePort#lock}），
 * 那几张表在平台基础库。所以写事务里再套一层平台句柄的事务，组织行锁才能撑到本次范围读写做完；
 * 两个库不共事务，重复入会仍由范围表自己的唯一键兜底。
 */
@Repository
public class MemberScopeRepository extends JdbcTransactionStore {
    private static final Logger log = LoggerFactory.getLogger(MemberScopeRepository.class);

    private final TransactionTemplate organizationLocks;
    private volatile boolean scopeTablesPresent;
    private final AtomicBoolean missingLogged = new AtomicBoolean();

    public MemberScopeRepository(
            @Qualifier(ModuleDataSources.MEMBER_MARKETING_DATA_SOURCE) DataSource memberData,
            @Qualifier(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER) PlatformTransactionManager memberTx,
            @Qualifier(ModuleDataSources.PLATFORM_TX_MANAGER) PlatformTransactionManager platformTx,
            ObjectMapper json) {
        super(new JdbcTemplate(memberData), memberTx, json);
        this.organizationLocks = new TransactionTemplate(platformTx);
    }

    @Override
    public <T> T write(Supplier<T> action) {
        return super.write(() -> organizationLocks.execute(status -> action.get()));
    }

    /**
     * 范围会员的两张表在不在当前会员营销库里。
     *
     * <p>设计上它们并入带范围的 {@code mbr_member} 后退役（{@code db-split-manifest.csv}），按设计建的会员营销库
     * 本来就没有。范围会员是入会主路径的派生同步，调用方据此跳过同步，而不是让入会失败。
     * 「在」的结果记住；「不在」每次重看，补表后不必重启，日志只记第一次。
     */
    public boolean scopeTablesPresent() {
        if (scopeTablesPresent) {
            return true;
        }
        try {
            rows("SELECT 1 FROM mbr_scope_member WHERE 1 = 0");
            rows("SELECT 1 FROM mbr_scope_legacy_link WHERE 1 = 0");
            scopeTablesPresent = true;
        } catch (BadSqlGrammarException missing) {
            if (missingLogged.compareAndSet(false, true)) {
                log.warn("member.scope.tables_missing outcome=sync_skipped");
            }
        }
        return scopeTablesPresent;
    }

    public MemberScopeModels.ScopeMember member(Map<String, Object> row) {
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return new MemberScopeModels.ScopeMember(s(row, "scope_member_no"), s(row, "customer_no"),
                s(row, "scope_type"), s(row, "scope_no"), s(row, "first_store_no"), s(row, "status"));
    }
}
