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

    /** 新老板要有全局登录人（TDD-商家端独立登录与员工帐号 AC15）；手工构造的测试可以没有（那时不换登录人） */
    private ai.neargo.shop.merchant.service.MerchantLoginService logins;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setLogins(ai.neargo.shop.merchant.service.MerchantLoginService logins) {
        this.logins = logins;
    }

    public OwnershipTransferServiceImpl(@Qualifier(PlatformJdbcConfiguration.PLATFORM_JDBC_TEMPLATE) JdbcTemplate jdbc) {
        this.jdbc = new NamedParameterJdbcTemplate(jdbc);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public void transfer(String entityNo, String newOwnerAccountNo, String operator) {
        var p = new MapSqlParameterSource("entity", entityNo).addValue("by", operator)
                .addValue("now", Timestamp.from(Instant.now()));
        var accounts = jdbc.queryForList("SELECT mch_account_no, login_no AS user_no, is_owner, status FROM mch_account"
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

        next = new java.util.HashMap<>(next);
        next.put("user_no", globalLoginOf(entityNo, next));
        jdbc.update("UPDATE mch_account SET login_no=:nextLogin WHERE tenant_no='MAIN' AND entity_no=:entity"
                + " AND mch_account_no=:next", p.addValue("nextLogin", next.get("user_no")).addValue("next", newOwnerAccountNo));
        jdbc.update("UPDATE mch_entity SET owner_login_no=:nextLogin, version=version+1 WHERE tenant_no='MAIN'"
                + " AND entity_no=:entity", p);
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

    /**
     * 新老板的全局登录人：员工登录人只属于这个主体，接手后要能像老板一样登录、管多个主体。
     * 他的手机 / Email 已有全局登录人（他自己另开过店）就用那一个；否则用这个号建一个（origin=TRANSFER），
     * 员工登录人停用。没有手机也没有 Email 的门店型员工不能接手（先补联络方式）。
     */
    private String globalLoginOf(String entityNo, Map<String, Object> next) {
        String current = (String) next.get("user_no");
        if (logins == null || current == null) return current;
        var login = logins.byNo(current).orElse(null);
        if (login == null || login.global()) return current;
        var view = logins.view(current);
        String type = view.phone() != null ? ai.neargo.shop.merchant.entity.MchLoginCredential.PHONE
                : view.email() != null ? ai.neargo.shop.merchant.entity.MchLoginCredential.EMAIL : null;
        if (type == null) {
            throw new ai.neargo.shop.common.BizDetailedException(ErrorCode.CONFLICT,
                    Map.of("reason", "NEW_OWNER_CONTACT_REQUIRED"));
        }
        String value = type.equals(ai.neargo.shop.merchant.entity.MchLoginCredential.PHONE) ? view.phone() : view.email();
        var global = logins.findByCredential(ai.neargo.shop.merchant.entity.MchLoginCredential.GLOBAL, type, value)
                .orElseGet(() -> logins.createGlobal(login.getDisplayName(), type, value,
                        ai.neargo.shop.merchant.entity.MchLogin.ORIGIN_TRANSFER, marketOf(entityNo)));
        logins.setStatus(current, ai.neargo.shop.merchant.entity.MchLogin.DISABLED);
        return global.getLoginNo();
    }

    private String marketOf(String entityNo) {
        var rows = jdbc.queryForList("SELECT market FROM mch_entity WHERE tenant_no='MAIN' AND entity_no=:e",
                new MapSqlParameterSource("e", entityNo), String.class);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private static boolean isOwner(Map<String, Object> account) {
        Object v = account.get("is_owner");
        return v instanceof Boolean b ? b : v instanceof Number n && n.intValue() == 1;
    }

    /** 集团所有人的身份写法：有商家登录人的按 {@code USER:<login_no>}，否则按 {@code MCH:}（与建集团同一规则） */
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
