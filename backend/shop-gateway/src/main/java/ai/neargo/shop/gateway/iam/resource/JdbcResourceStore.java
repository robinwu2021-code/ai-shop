package ai.neargo.shop.gateway.iam.resource;

import ai.neargo.shop.common.config.ModuleDataSources;
import org.springframework.beans.factory.annotation.Qualifier;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.gateway.core.end.GatewayEndRuntimes;
import ai.neargo.shop.gateway.core.end.Access;
import ai.neargo.shop.gateway.core.resource.ApiResource;
import ai.neargo.shop.gateway.core.resource.PermRule;
import ai.neargo.shop.gateway.core.resource.PermRuleText;
import ai.neargo.shop.gateway.core.resource.ResourceStore;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * 接口资源表的存取：{@code sys_api_resource} 与 {@code sys_api_resource_point} 只在这里读写。
 *
 * <p>运营端有自己的数据源时用它自己的，没有就用主库（ADR-061）。
 * 用 JdbcClient 手写 SQL：两张表的读写就这几句，不值得再建一套实体与 Mapper。
 */
@Component
public class JdbcResourceStore implements ResourceStore {

    private record Row(long id, String access, String ruleText, String handler, String location, boolean stale) {
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate snapshot;

    /** 接口资源两张表在基础能力库：本进程直连时走 {@code common} 句柄（TDD-基础能力库对齐 2a） */
    public JdbcResourceStore(@Qualifier(ModuleDataSources.COMMON_DATA_SOURCE) DataSource dataSource,
                             GatewayEndRuntimes runtimes) {
        var source = runtimes.dataSource(Realm.OPERATOR).orElse(dataSource);
        this.jdbc = JdbcClient.create(source);
        snapshot = new TransactionTemplate(new DataSourceTransactionManager(source));
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        snapshot.setReadOnly(true);
    }

    private record ActionRow(String selector, String value, String code, String handler, String pattern,
                             String method, String status) {}

    /** 全量读取一个资源的规则。禁用或缺失功能点不能从 AND 集合中过滤掉后继续授权。 */
    public Optional<PermRule> fixedPermission(String method, String pattern, String handler) {
        return snapshot.execute(status -> readFixed(method, pattern, handler));
    }

    private Optional<PermRule> readFixed(String method, String pattern, String handler) {
        var rows = jdbc.sql("""
                SELECT a.selector,a.match_value,a.perm_code,r.handler,r.pattern,r.method,a.status
                FROM sys_api_resource r
                JOIN sys_api_action_rule a ON a.resource_id=r.id
                WHERE r.end_code='biz' AND r.method=? AND r.pattern=? AND r.handler=?
                  AND r.source='SCAN' AND r.location='LOCAL' AND r.status='ENABLED' AND r.stale=0
                  AND r.access IN ('POINT','DEFER') AND r.adjusted_access IS NULL
                ORDER BY a.id
                """).params(method, pattern, handler)
                .query((rs, n) -> new ActionRow(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7))).list();
        if (rows.isEmpty()) return Optional.empty();
        String mode = rows.getFirst().selector();
        Set<String> seen = new HashSet<>();
        for (var row : rows) {
            if (!mode.equals(row.selector()) || !method.equals(row.method()) || !pattern.equals(row.pattern())
                    || !handler.equals(row.handler()) || !"ENABLED".equals(row.status()) || row.code() == null
                    || row.code().isBlank() || "*".equals(row.code()) || !seen.add(row.value())) {
                return Optional.empty();
            }
        }
        if (!implemented(rows.stream().map(ActionRow::code).distinct().toList())) {
            return Optional.empty();
        }
        var codes = rows.stream().map(row -> PermRule.code(row.code())).toList();
        return switch (mode) {
            case "STATIC" -> codes.size() == 1 ? Optional.of(codes.getFirst()) : Optional.empty();
            case "ANY" -> codes.size() > 1 ? Optional.of(PermRule.any(codes)) : Optional.empty();
            case "ALL" -> codes.size() > 1 ? Optional.of(PermRule.all(codes)) : Optional.empty();
            default -> Optional.empty();
        };
    }

    /** 读取商家本地接口的有效规则。关联目录只认 B 端已实现功能点，避免把失效映射当成登录即可。 */
    public Optional<String> actionPermission(String method, String pattern, String handler,
                                             String selector, String value) {
        return snapshot.execute(status -> readAction(method, pattern, handler, selector, value));
    }

    private Optional<String> readAction(String method, String pattern, String handler, String selector, String value) {
        var rows = jdbc.sql("""
                SELECT a.selector, a.match_value, a.perm_code, r.handler, r.pattern, r.method
                FROM sys_api_resource r
                JOIN sys_api_action_rule a ON a.resource_id=r.id
                WHERE r.end_code='biz' AND r.method=? AND r.pattern=? AND r.handler=?
                  AND r.source='SCAN' AND r.location='LOCAL' AND r.status='ENABLED' AND r.stale=0
                  AND r.access='DEFER' AND r.adjusted_access IS NULL
                  AND a.status='ENABLED' AND a.selector=? AND a.match_value=?
                  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule x
                                  WHERE x.resource_id=r.id AND x.selector<>a.selector)
                """).params(method, pattern, handler, selector, value)
                .query((rs, n) -> selector.equals(rs.getString(1)) && value.equals(rs.getString(2))
                        && handler.equals(rs.getString(4)) && pattern.equals(rs.getString(5))
                        && method.equals(rs.getString(6)) ? rs.getString(3) : "").list();
        return rows.size() == 1 && rows.getFirst() != null && !rows.getFirst().isBlank()
                && !"*".equals(rows.getFirst()) && implemented(rows) ? Optional.of(rows.getFirst()) : Optional.empty();
    }

    // 按本次规则集批量核对。任何缺项或重复映射都不能把 ALL / ANY 退化成部分匹配。
    private boolean implemented(List<String> codes) {
        var points = jdbc.sql("""
                SELECT p.point_code FROM sys_function_point p
                JOIN sys_function f ON f.function_code=p.function_code AND f.tenant_no=p.tenant_no
                WHERE p.tenant_no='MAIN' AND p.deleted=0 AND p.backend_status='IMPLEMENTED'
                  AND f.end_code='BIZ' AND f.enabled=1 AND f.deleted=0
                  AND p.point_code=p.perm_code AND p.point_code IN (:codes)
                """).param("codes", codes).query(String.class).list();
        return points.size() == codes.size() && new HashSet<>(points).containsAll(codes);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.COMMON_TX_MANAGER)
    public SyncResult syncScanned(String endCode, List<ApiResource> scanned, String appVersion) {
        Map<String, Row> existing = new HashMap<>();
        jdbc.sql("SELECT id, method, pattern, access, rule_text, handler, location, stale FROM sys_api_resource"
                        + " WHERE end_code = ? AND source = 'SCAN'")
                .param(endCode)
                .query((rs, n) -> {
                    existing.put(rs.getString("method") + " " + rs.getString("pattern"),
                            new Row(rs.getLong("id"), rs.getString("access"), rs.getString("rule_text"),
                                    rs.getString("handler"), rs.getString("location"), rs.getInt("stale") == 1));
                    return n;
                }).list();

        int inserted = 0;
        int updated = 0;
        Set<String> seen = new HashSet<>();
        for (ApiResource resource : scanned) {
            String key = resource.method() + " " + resource.pattern();
            seen.add(key);
            String access = resource.access().name();
            String rule = resource.rule() == null ? resource.basis() : resource.rule().toString();
            Row row = existing.get(key);
            if (row == null) {
                // status / stale 写明：n_base 设计表这两列没有默认值（旧库 V679 有）
                jdbc.sql("INSERT INTO sys_api_resource (end_code, method, pattern, source, location, access,"
                                + " rule_text, handler, app_version, status, stale)"
                                + " VALUES (?, ?, ?, 'SCAN', ?, ?, ?, ?, ?, 'ENABLED', 0)")
                        .params(endCode, resource.method(), resource.pattern(), resource.location(), access, rule,
                                resource.handler(), appVersion)
                        .update();
                long id = jdbc.sql("SELECT id FROM sys_api_resource WHERE end_code = ? AND method = ? AND pattern = ?")
                        .params(endCode, resource.method(), resource.pattern()).query(Long.class).single();
                writePoints(id, resource);
                inserted++;
            } else if (row.stale() || !row.access().equals(access) || !Objects.equals(row.ruleText(), rule)
                    || !Objects.equals(row.handler(), resource.handler())
                    || !row.location().equals(resource.location())) {
                // status 与 updated_by 是人改的，这里不碰
                jdbc.sql("UPDATE sys_api_resource SET location = ?, access = ?, rule_text = ?, handler = ?, stale = 0,"
                                + " app_version = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ?")
                        .params(resource.location(), access, rule, resource.handler(), appVersion, row.id())
                        .update();
                // 这一行在库里调整过规则的话，关联表跟着调整后的规则走，不被注解的那一份冲掉
                rewritePoints(row.id());
                updated++;
            }
        }
        int stale = 0;
        for (Map.Entry<String, Row> entry : existing.entrySet()) {
            if (!seen.contains(entry.getKey()) && !entry.getValue().stale()) {
                jdbc.sql("UPDATE sys_api_resource SET stale = 1, updated_at = CURRENT_TIMESTAMP WHERE id = ?")
                        .param(entry.getValue().id()).update();
                stale++;
            }
        }
        return new SyncResult(inserted, updated, stale);
    }

    private void writePoints(long resourceId, ApiResource resource) {
        if (resource.rule() == null) {
            return;
        }
        for (String code : new java.util.LinkedHashSet<>(resource.rule().codes())) {
            jdbc.sql("INSERT INTO sys_api_resource_point (resource_id, perm_code) VALUES (?, ?)")
                    .params(resourceId, code).update();
        }
    }

    @Override
    public List<ApiResource> loadManual(String endCode) {
        Map<Long, List<String>> codes = new HashMap<>();
        jdbc.sql("SELECT p.resource_id, p.perm_code FROM sys_api_resource_point p JOIN sys_api_resource r"
                        + " ON r.id = p.resource_id WHERE r.end_code = ? AND r.source = 'MANUAL' ORDER BY p.id")
                .param(endCode)
                .query((rs, n) -> codes.computeIfAbsent(rs.getLong(1), k -> new java.util.ArrayList<>())
                        .add(rs.getString(2))).list();
        return jdbc.sql("SELECT id, method, pattern, location, target_path, access FROM sys_api_resource"
                        + " WHERE end_code = ? AND source = 'MANUAL' AND stale = 0")
                .param(endCode)
                .query((rs, n) -> {
                    Access access = Access.valueOf(rs.getString("access"));
                    List<String> required = codes.getOrDefault(rs.getLong("id"), List.of());
                    // 录入的链接：列出的权限码全部都要有。要「任一即可」就录成多条功能点对应的一个码
                    PermRule rule = access == Access.POINT
                            ? PermRule.all(required.stream().map(PermRule::code).toList()) : null;
                    return new ApiResource(rs.getString("method"), rs.getString("pattern"), rs.getString("location"),
                            access, rule, null, rs.getString("target_path"));
                }).list();
    }

    @Override
    public List<ApiResource> loadEffective(String endCode) {
        return jdbc.sql("SELECT method, pattern, location, access, rule_text, handler, adjusted_access, adjusted_rule"
                        + " FROM sys_api_resource WHERE end_code = ? AND source = 'SCAN' AND stale = 0")
                .param(endCode)
                .query((rs, n) -> {
                    String adjusted = rs.getString("adjusted_access");
                    Access access = Access.valueOf(adjusted == null ? rs.getString("access") : adjusted);
                    String text = adjusted == null ? rs.getString("rule_text") : rs.getString("adjusted_rule");
                    String method = rs.getString("method");
                    String pattern = rs.getString("pattern");
                    String handler = rs.getString("handler");
                    if (access != Access.POINT) {
                        // 不带权限式的行，rule_text 里放的是「凭什么是这个类别」
                        return ApiResource.local(method, pattern, access, handler, text);
                    }
                    // 式子读不懂就按「留给入口判」：不猜，也不因为库里一行写坏了而放行
                    return PermRuleText.parse(text)
                            .map(rule -> new ApiResource(method, pattern, ApiResource.LOCAL, Access.POINT, rule, handler))
                            .orElseGet(() -> ApiResource.local(method, pattern, Access.DEFER, handler, null));
                }).list();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.COMMON_TX_MANAGER)
    public void adjust(long id, String access, String rule, String operator) {
        jdbc.sql("UPDATE sys_api_resource SET adjusted_access = ?, adjusted_rule = ?, adjusted_by = ?,"
                        + " adjusted_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP WHERE id = ?")
                .params(access, access == null ? null : rule, operator, id).update();
        rewritePoints(id);
    }

    /**
     * 按这一行<b>生效</b>的规则重写「入口—权限码」关联：有调整用调整后的式子，没有用入口注解抄进来的。
     * 这张关联表回答的是「哪个角色能访问哪些接口」，必须与网关实际判的那一份一致。
     */
    private void rewritePoints(long id) {
        jdbc.sql("DELETE FROM sys_api_resource_point WHERE resource_id = ?").param(id).update();
        jdbc.sql("SELECT access, rule_text, adjusted_access, adjusted_rule FROM sys_api_resource WHERE id = ?")
                .param(id)
                .query((rs, n) -> {
                    String adjusted = rs.getString("adjusted_access");
                    String access = adjusted == null ? rs.getString("access") : adjusted;
                    String text = adjusted == null ? rs.getString("rule_text") : rs.getString("adjusted_rule");
                    return "POINT".equals(access) ? text : null;
                }).optional().flatMap(PermRuleText::parse)
                .ifPresent(rule -> new java.util.LinkedHashSet<>(rule.codes()).forEach(code ->
                        jdbc.sql("INSERT INTO sys_api_resource_point (resource_id, perm_code) VALUES (?, ?)")
                                .params(id, code).update()));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.COMMON_TX_MANAGER)
    public int seedManual(String endCode, List<ApiResource> seeds) {
        int inserted = 0;
        for (ApiResource seed : seeds) {
            Integer present = jdbc.sql("SELECT COUNT(*) FROM sys_api_resource WHERE end_code = ? AND method = ?"
                    + " AND pattern = ?").params(endCode, seed.method(), seed.pattern()).query(Integer.class).single();
            if (present != null && present > 0) {
                continue;
            }
            jdbc.sql("INSERT INTO sys_api_resource (end_code, method, pattern, source, location, target_path, access,"
                            + " rule_text) VALUES (?, ?, ?, 'MANUAL', ?, ?, ?, ?)")
                    .params(endCode, seed.method(), seed.pattern(), seed.location(), seed.targetPath(),
                            seed.access().name(), seed.rule() == null ? null : seed.rule().toString())
                    .update();
            long id = jdbc.sql("SELECT id FROM sys_api_resource WHERE end_code = ? AND method = ? AND pattern = ?")
                    .params(endCode, seed.method(), seed.pattern()).query(Long.class).single();
            writePoints(id, seed);
            inserted++;
        }
        return inserted;
    }

    private static final String ADMIN_COLUMNS = "id, end_code, method, pattern, source, location, target_path,"
            + " access, rule_text, handler, status, stale, app_version, updated_by, updated_at,"
            + " adjusted_access, adjusted_rule, adjusted_by, adjusted_at";

    private static AdminRow adminRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new AdminRow(rs.getLong("id"), rs.getString("end_code"), rs.getString("method"),
                rs.getString("pattern"), rs.getString("source"), rs.getString("location"),
                rs.getString("target_path"), rs.getString("access"), rs.getString("rule_text"),
                rs.getString("handler"), rs.getString("status"), rs.getInt("stale") == 1,
                rs.getString("app_version"), rs.getString("updated_by"),
                rs.getObject("updated_at", java.time.LocalDateTime.class),
                rs.getString("adjusted_access"), rs.getString("adjusted_rule"), rs.getString("adjusted_by"),
                rs.getObject("adjusted_at", java.time.LocalDateTime.class));
    }

    /** 拼筛选条件；参数按顺序放进 args。 */
    private static String where(AdminQuery query, List<Object> args) {
        StringBuilder sql = new StringBuilder(" WHERE 1 = 1");
        if (hasText(query.endCode())) {
            sql.append(" AND end_code = ?");
            args.add(query.endCode());
        }
        if (hasText(query.source())) {
            sql.append(" AND source = ?");
            args.add(query.source());
        }
        if (hasText(query.status())) {
            sql.append(" AND status = ?");
            args.add(query.status());
        }
        if (hasText(query.keyword())) {
            sql.append(" AND (pattern LIKE ? OR rule_text LIKE ?)");
            String like = "%" + query.keyword().trim() + "%";
            args.add(like);
            args.add(like);
        }
        return sql.toString();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    @Override
    public List<AdminRow> page(AdminQuery query, long page, long size) {
        List<Object> args = new java.util.ArrayList<>();
        String where = where(query, args);
        args.add(size);
        args.add((page - 1) * size);
        return jdbc.sql("SELECT " + ADMIN_COLUMNS + " FROM sys_api_resource" + where
                        + " ORDER BY pattern, method, id LIMIT ? OFFSET ?")
                .params(args).query((rs, n) -> adminRow(rs)).list();
    }

    @Override
    public long count(AdminQuery query) {
        List<Object> args = new java.util.ArrayList<>();
        String where = where(query, args);
        return jdbc.sql("SELECT COUNT(*) FROM sys_api_resource" + where).params(args).query(Long.class).single();
    }

    @Override
    public AdminCounts counts() {
        return jdbc.sql("SELECT COUNT(*) AS total,"
                        + " COALESCE(SUM(CASE WHEN status = 'DISABLED' THEN 1 ELSE 0 END), 0) AS disabled,"
                        + " COALESCE(SUM(CASE WHEN stale = 1 THEN 1 ELSE 0 END), 0) AS stale_rows,"
                        + " COALESCE(SUM(CASE WHEN source = 'MANUAL' THEN 1 ELSE 0 END), 0) AS manual"
                        + " FROM sys_api_resource")
                .query((rs, n) -> new AdminCounts(rs.getLong("total"), rs.getLong("disabled"),
                        rs.getLong("stale_rows"), rs.getLong("manual"))).single();
    }

    @Override
    public java.util.Optional<AdminRow> find(long id) {
        return jdbc.sql("SELECT " + ADMIN_COLUMNS + " FROM sys_api_resource WHERE id = ?").param(id)
                .query((rs, n) -> adminRow(rs)).optional();
    }

    @Override
    public void setStatus(long id, String status, String operator) {
        jdbc.sql("UPDATE sys_api_resource SET status = ?, updated_by = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ?")
                .params(status, operator, id).update();
    }

    @Override
    public Set<String> disabledKeys(String endCode) {
        return new HashSet<>(jdbc.sql("SELECT method, pattern FROM sys_api_resource"
                        + " WHERE end_code = ? AND status = 'DISABLED'")
                .param(endCode)
                .query((rs, n) -> rs.getString("method") + " " + rs.getString("pattern")).list());
    }
}
