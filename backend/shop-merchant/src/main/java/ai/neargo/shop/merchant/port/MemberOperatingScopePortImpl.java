package ai.neargo.shop.merchant.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.config.PlatformJdbcConfiguration;
import ai.neargo.shop.spi.member.MemberOperatingScopePort;
import ai.neargo.shop.spi.org.ScopeCodes;
import ai.neargo.shop.spi.org.ScopeType;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 门店、主体与连锁归属在同一平台快照中确定。写入前按连锁、门店的顺序加锁并重读。 */
@Component
public class MemberOperatingScopePortImpl implements MemberOperatingScopePort {
    private final JdbcTemplate jdbc;

    public MemberOperatingScopePortImpl(
            @Qualifier(PlatformJdbcConfiguration.PLATFORM_JDBC_TEMPLATE) JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // 入会预检允许门店缺失时仅保留主体会员。只读查询加入外层事务时，
    // 只允许这一种可恢复结果被调用方接住，绑定冲突和写入失败仍回滚。
    private static final class MissingStore extends BizException {
        MissingStore() {
            super(ErrorCode.NOT_FOUND);
        }
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER, readOnly = true,
            isolation = Isolation.REPEATABLE_READ, noRollbackFor = MissingStore.class)
    public Scope resolve(String tenant, String entity, String store) {
        return read(tenant, entity, store, false);
    }

    private Scope read(String tenant, String entity, String store, boolean current) {
        String lock = current ? " FOR UPDATE" : "";
        var names = jdbc.query("""
                SELECT s.name FROM mch_store s
                JOIN mch_entity e ON e.tenant_no=s.tenant_no AND e.entity_no=s.entity_no
                  AND e.deleted=0 AND e.status='ACTIVE'
                WHERE s.tenant_no=? AND s.entity_no=? AND s.store_no=? AND s.accepting_orders=1 AND s.deleted=0
                """ + lock, (rs, i) -> Objects.toString(rs.getString(1), ""), tenant, entity, store);
        record Binding(String status, String chain, Long revision) {}
        var bindings = jdbc.query("""
                SELECT b.status,b.chain_no,r.scope_revision FROM mch_chain_store b
                LEFT JOIN mch_chain r ON r.tenant_no=b.tenant_no AND r.chain_no=b.chain_no
                  AND r.status='ACTIVE' AND r.deleted=0
                WHERE b.tenant_no=? AND b.store_no=? AND b.status IN ('ACTIVE','PREPARING') AND b.deleted=0
                """ + lock, (rs, i) -> new Binding(rs.getString(1), rs.getString(2), rs.getObject(3, Long.class)),
                tenant, store);
        if (bindings.stream().anyMatch(b -> !"ACTIVE".equals(b.status()))) throw BizException.of(ErrorCode.CONFLICT);
        if (names.isEmpty()) throw new MissingStore();
        if (names.size() != 1) throw BizException.of(ErrorCode.NOT_FOUND);
        if (bindings.isEmpty()) {
            return new Scope(tenant, entity, store, ScopeCodes.encode(ScopeType.STORE), store, 0, names.getFirst());
        }
        if (bindings.size() != 1) throw BizException.of(ErrorCode.NOT_FOUND);
        var binding = bindings.getFirst();
        if (binding.revision() == null) throw BizException.of(ErrorCode.CONFLICT);
        return new Scope(tenant, entity, store, ScopeCodes.encode(ScopeType.GROUP), binding.chain(),
                binding.revision(), names.getFirst());
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public Scope lock(String tenant, String entity, String store) {
        var expected = resolve(tenant, entity, store);
        if (ScopeCodes.isGroup(expected.scopeType())) {
            jdbc.queryForList("""
                    SELECT chain_no FROM mch_chain WHERE tenant_no=? AND chain_no=? AND deleted=0 FOR UPDATE
                    """, tenant, expected.scopeNo());
        }
        if (jdbc.queryForList("""
                SELECT store_no FROM mch_store WHERE tenant_no=? AND entity_no=? AND store_no=? AND deleted=0 FOR UPDATE
                """, tenant, entity, store).size() != 1) throw BizException.of(ErrorCode.NOT_FOUND);
        var actual = read(tenant, entity, store, true);
        if (!actual.scopeType().equals(expected.scopeType()) || !actual.scopeNo().equals(expected.scopeNo())) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        return actual;
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER, readOnly = true,
            isolation = Isolation.REPEATABLE_READ)
    public List<Scope> stores(Scope scope) {
        var current = resolve(scope.tenantNo(), scope.entityNo(), scope.storeNo());
        if (!current.scopeType().equals(scope.scopeType()) || !current.scopeNo().equals(scope.scopeNo())
                || current.revision() != scope.revision()) throw BizException.of(ErrorCode.CONFLICT);
        if (ScopeCodes.decode(scope.scopeType()) == ScopeType.STORE) return List.of(current);

        // 连锁版本已验证。一次取全门店，并检查是否另有在途或重复的绑定，禁止逐店重查。
        return jdbc.query("""
                SELECT s.entity_no,s.store_no,s.name,
                    (SELECT COUNT(*) FROM mch_chain_store x WHERE x.tenant_no=s.tenant_no AND x.store_no=s.store_no
                       AND x.status IN ('ACTIVE','PREPARING') AND x.deleted=0) AS bindings
                FROM mch_chain_store b
                JOIN mch_store s ON s.tenant_no=b.tenant_no AND s.store_no=b.store_no
                  AND s.deleted=0 AND s.accepting_orders=1
                JOIN mch_entity e ON e.tenant_no=s.tenant_no AND e.entity_no=s.entity_no
                  AND e.deleted=0 AND e.status='ACTIVE'
                WHERE b.tenant_no=? AND b.chain_no=? AND b.status='ACTIVE' AND b.deleted=0 ORDER BY s.store_no
                """, (rs, i) -> {
            if (rs.getLong("bindings") != 1) throw BizException.of(ErrorCode.CONFLICT);
            return new Scope(scope.tenantNo(), rs.getString(1), rs.getString(2), scope.scopeType(),
                    scope.scopeNo(), scope.revision(), Objects.toString(rs.getString(3), ""));
        }, scope.tenantNo(), scope.scopeNo());
    }
}
