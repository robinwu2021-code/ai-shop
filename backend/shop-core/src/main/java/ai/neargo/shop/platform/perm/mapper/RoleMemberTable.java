package ai.neargo.shop.platform.perm.mapper;

import com.baomidou.mybatisplus.core.toolkit.PluginUtils;
import com.baomidou.mybatisplus.extension.plugins.inner.InnerInterceptor;
import java.sql.Connection;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.mapping.SqlCommandType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 运营账号角色表按库选（TDD-运营角色表名可配）：旧版全量库是 {@code sys_role_member}，n_base 是设计表 {@code sys_grant}。
 *
 * <p>{@code sys_grant} 是 {@code sys_role_member} 的超集（列都在、唯一键相同），多出 {@code grant_type}（ROLE / POINT）与
 * {@code status}（ACTIVE / REVOKED）。所以只改写 {@link PermMappers.RoleMemberMapper} 的 SQL，实体与业务代码不动：
 * <ul>
 *   <li>查询：读 {@code sys_grant} 里的角色授权（{@code grant_type} 为 ROLE 或空），不把直授功能点当成角色；</li>
 *   <li>新增：补 {@code grant_type='ROLE'}、{@code status='ACTIVE'}，没带租户时补 {@code tenant_no='MAIN'}（该列非空无默认）；</li>
 *   <li>撤销（逻辑删除）：同时记 {@code status='REVOKED'}、{@code revoked_at}。</li>
 * </ul>
 * 配成 {@code sys_role_member} 或不配时不改写，行为与原来一样。
 */
@Component("roleMemberTableInterceptor")
@ConditionalOnProperty(name = "shop.perm.role-member-table")
public class RoleMemberTable implements InnerInterceptor {
    static final String LEGACY = "sys_role_member", DESIGN = "sys_grant";
    private static final String MAPPER = PermMappers.RoleMemberMapper.class.getName() + ".";
    private static final Pattern NAME = Pattern.compile("(?i)\\bsys_role_member\\b");
    private static final Pattern FROM = Pattern.compile("(?i)\\bFROM\\s+sys_role_member\\b");
    private static final Pattern INSERT = Pattern.compile(
            "(?is)^\\s*INSERT\\s+INTO\\s+sys_role_member\\s*\\((.*?)\\)\\s*VALUES\\s*\\(");
    private static final Pattern TENANT = Pattern.compile("(?i)\\btenant_no\\b");
    static final String PLATFORM_TENANT = "MAIN";
    private static final Pattern REVOKE = Pattern.compile("(?is)\\bdeleted\\s*=\\s*1\\b(?=.*\\bWHERE\\b)");

    private final boolean design;

    public RoleMemberTable(@Value("${shop.perm.role-member-table}") String table) {
        String name = table == null ? "" : table.trim();
        if (!List.of(LEGACY, DESIGN).contains(name)) {
            throw new IllegalStateException("shop.perm.role-member-table=" + table + " 不认识：只能是 " + List.of(LEGACY, DESIGN));
        }
        this.design = DESIGN.equals(name);
    }

    @Override
    public void beforePrepare(StatementHandler handler, Connection connection, Integer transactionTimeout) {
        if (!design) {
            return;
        }
        var statement = PluginUtils.mpStatementHandler(handler);
        var mapped = statement.mappedStatement();
        if (!mapped.getId().startsWith(MAPPER)) {
            return;
        }
        var bound = statement.mPBoundSql();
        bound.sql(rewrite(bound.sql(), mapped.getSqlCommandType()));
    }

    static String rewrite(String sql, SqlCommandType type) {
        return switch (type) {
            case SELECT -> FROM.matcher(sql).replaceAll(Matcher.quoteReplacement(
                    "FROM (SELECT * FROM sys_grant WHERE grant_type IS NULL OR grant_type = 'ROLE') sys_role_member"));
            case INSERT -> {
                Matcher m = INSERT.matcher(sql);
                if (!m.find()) {
                    throw new IllegalStateException("运营角色新增 SQL 形状变了，无法改写到 sys_grant：" + sql);
                }
                String columns = m.group(1).trim();
                // sys_grant.tenant_no 非空无默认；运营端授权只有平台一个租户（n_base 现有行全是 MAIN）
                boolean tenant = TENANT.matcher(columns).find();
                yield "INSERT INTO sys_grant (grant_type, status, " + (tenant ? "" : "tenant_no, ") + columns
                        + ") VALUES ('ROLE', 'ACTIVE', " + (tenant ? "" : "'" + PLATFORM_TENANT + "', ")
                        + sql.substring(m.end());
            }
            // 逻辑删除（deleteById 等）送出 UPDATE … SET updated_at=?, …, deleted=1 WHERE …：SET 里的 deleted=1 即撤销
            case UPDATE, DELETE -> NAME.matcher(REVOKE.matcher(sql).replaceAll(
                    Matcher.quoteReplacement("deleted=1, status='REVOKED', revoked_at=CURRENT_TIMESTAMP")))
                    .replaceAll(DESIGN);
            default -> NAME.matcher(sql).replaceAll(DESIGN);
        };
    }
}
