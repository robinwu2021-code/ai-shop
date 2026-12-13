package ai.neargo.shop.merchant.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.config.PlatformJdbcConfiguration;
import ai.neargo.shop.merchant.service.OwnershipTransferService;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@link OwnershipTransferService} 实现：两层在同一个平台事务里改。 */
@Service
public class OwnershipTransferServiceImpl implements OwnershipTransferService {

    private final NamedParameterJdbcTemplate jdbc;
    /** 转让后新老板接过 1001、原老板换成新号（19 号方案 §3.3，与员工编号补偿同一规则）；手工构造的测试可以没有 */
    private EmployeeCodes employeeCodes;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setEmployeeCodes(EmployeeCodes employeeCodes) {
        this.employeeCodes = employeeCodes;
    }

    public OwnershipTransferServiceImpl(@Qualifier(PlatformJdbcConfiguration.PLATFORM_JDBC_TEMPLATE) JdbcTemplate jdbc) {
        this.jdbc = new NamedParameterJdbcTemplate(jdbc);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public void transfer(String entityNo, String newOwnerAccountNo, String operator) {
        var p = new MapSqlParameterSource("entity", entityNo).addValue("by", operator)
                .addValue("now", Timestamp.from(Instant.now()));
        var accounts = jdbc.queryForList("SELECT mch_account_no, user_no, is_owner, status FROM mch_account"
                + " WHERE tenant_no='MAIN' AND entity_no=:entity AND deleted=0 ORDER BY id FOR UPDATE", p);
        Map<String, Object> next = accounts.stream()
                .filter(a -> newOwnerAccountNo.equals(a.get("mch_account_no"))).findFirst()
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
        if (isOwner(next)) {
            return;   // 已经是老板：重复确认是幂等的
        }
        if (!"ACTIVE".equals(next.get("status"))) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        Map<String, Object> previous = accounts.stream().filter(OwnershipTransferServiceImpl::isOwner).findFirst()
                .orElseThrow(() -> BizException.of(ErrorCode.CONFLICT));

        jdbc.update("UPDATE mch_account SET is_owner=CASE WHEN mch_account_no=:next THEN 1 ELSE 0 END,"
                        + " updated_at=:now, updated_by=:by, version=version+1"
                        + " WHERE tenant_no='MAIN' AND entity_no=:entity AND mch_account_no IN (:prev, :next)",
                p.addValue("prev", previous.get("mch_account_no")).addValue("next", newOwnerAccountNo));
        jdbc.update("UPDATE mch_group SET owner_actor_no=CASE WHEN owner_actor_no IN (:prevActors) THEN :nextActor"
                        + " ELSE owner_actor_no END, auth_revision=auth_revision+1, version=version+1,"
                        + " updated_at=:now, updated_by=:by WHERE tenant_no='MAIN' AND deleted=0 AND management_no="
                        + "(SELECT e.management_no FROM mch_entity e WHERE e.tenant_no='MAIN' AND e.entity_no=:entity)",
                p.addValue("prevActors", actorsOf(previous)).addValue("nextActor", actorOf(next)));
        if (employeeCodes != null) employeeCodes.normalize(entityNo);
    }

    private static boolean isOwner(Map<String, Object> account) {
        Object v = account.get("is_owner");
        return v instanceof Boolean b ? b : v instanceof Number n && n.intValue() == 1;
    }

    /** 集团所有人的身份写法：有关联 C 端用户的按 {@code USER:}，否则按 {@code MCH:}（与建集团同一规则） */
    private static String actorOf(Map<String, Object> account) {
        Object user = account.get("user_no");
        return user != null ? "USER:" + user : StoreRoleGrants.actorOf((String) account.get("mch_account_no"));
    }

    private static List<String> actorsOf(Map<String, Object> account) {
        Object user = account.get("user_no");
        String mch = StoreRoleGrants.actorOf((String) account.get("mch_account_no"));
        return user == null ? List.of(mch) : List.of("USER:" + user, mch);
    }
}
