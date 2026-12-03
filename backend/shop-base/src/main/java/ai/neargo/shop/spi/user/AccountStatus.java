package ai.neargo.shop.spi.user;

import java.util.List;
import java.util.stream.Collectors;

/**
 * {@code usr_account.status} 的「账号可用」口径，全平台唯一定义（#67）。
 *
 * <p>设计口径（n_platform DDL）是 ACTIVE 正常 / DISABLED 停用 / CLOSED 已注销；
 * 存量数据与现有写入是 NORMAL 正常 / BANNED 封禁 / DEREGISTERED 已注销（另有 RISK_LIMITED）。
 * 两套值并存期间，ACTIVE 与 NORMAL 都算可用，其余一律不可用。
 * 登录准入、会话现读、建店、建主体、账号开通都问这里，不要再写死字符串。
 * 放在 shop-base 是因为商户模块看不到用户模块的实体。
 */
public final class AccountStatus {
    private AccountStatus() {}

    /** 可用状态：设计值 ACTIVE 与存量值 NORMAL。 */
    public static final List<String> USABLE = List.of("ACTIVE", "NORMAL");

    /** 只由上面的常量生成，不含任何外部输入，可直接拼进 SQL。 */
    private static final String USABLE_SQL_LIST =
            USABLE.stream().map(s -> "'" + s + "'").collect(Collectors.joining(",", "(", ")"));

    public static boolean usable(String status) {
        return status != null && USABLE.contains(status);
    }

    /** SQL 条件：{@code <column> IN ('ACTIVE','NORMAL')}。 */
    public static String usableSql(String column) {
        return column + " IN " + USABLE_SQL_LIST;
    }
}
