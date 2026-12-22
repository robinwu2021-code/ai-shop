package ai.neargo.shop.member.service;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.jdbc.JdbcTransactionStore;
import java.util.Map;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 品牌、门店范围的会员行（{@code mbr_member}）、门店档案与品牌券受众快照的手写 SQL，连接与事务都是会员营销句柄的。
 *
 * <p>写范围行要先锁住「品牌 → 门店」的组织事实（{@code MemberOperatingScopePort#lock}），那几张表在平台基础库，
 * 所以写事务里再套一层平台句柄的事务，组织行锁才能撑到本次读写做完。
 * 两个库不共事务，重复入会由 {@code uk_mbr_member_scope_person} 兜底。
 */
@Repository
public class MemberScopeRepository extends JdbcTransactionStore {
    private final TransactionTemplate organizationLocks;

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

    public MemberScopeModels.ScopeMember member(Map<String, Object> row) {
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return new MemberScopeModels.ScopeMember(s(row, "member_no"), s(row, "person_no"),
                s(row, "scope_type"), s(row, "scope_no"), s(row, "first_store_no"), s(row, "status"));
    }
}
