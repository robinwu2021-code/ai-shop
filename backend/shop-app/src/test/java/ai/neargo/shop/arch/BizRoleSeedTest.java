package ai.neargo.shop.arch;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.merchant.entity.MchStoreRole;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 库里的**预置角色**必须与 {@link BizPerms#ROLE_PERMS} 逐条相同。
 *
 * <p><b>为什么这条守卫必须存在</b>：V71 之后判权读的是 {@code mch_role}，
 * 而「这个角色能做什么」的说明、两份矩阵产物、以及 {@code BizPermsTest} 的 9 条断言
 * 读的都还是 {@code BizPerms}。两边一旦分叉，症状是
 * <b>「界面上写着店长能改库存，实际打不通」</b> —— 而两边各自看都对。
 *
 * <p>分叉最可能发生在「加一个权限码」的时候：改了 Java 常量表，忘了改迁移里的那行 INSERT。
 * 那一刻没有任何东西会报错。
 */
class BizRoleSeedTest {

    private static final Path MIGRATION = Path.of(
            "src/main/resources/db/migration/V71__mch_role.sql");

    /** `('*', 'MANAGER', '店长', '["biz:receive",...]', 1, ...` */
    private static final Pattern SEED = Pattern.compile(
            "\\('\\*',\\s*'([A-Z_]+)',\\s*'[^']*',\\s*'(\\[[^\\]]*\\])'");

    @Test
    @DisplayName("★★★ 迁移里的预置角色 = BizPerms.ROLE_PERMS —— 加权限码时最容易漏的一处")
    void seedMatchesBizPerms() throws IOException {
        Map<String, List<String>> seeded = parseSeed();
        Map<String, Set<String>> expected = expectedFromCode();

        assertThat(seeded.keySet())
                .as("迁移里的预置角色码与 BizPerms 的角色常量对不上")
                .containsExactlyInAnyOrderElementsOf(expected.keySet());

        for (var e : expected.entrySet()) {
            String role = e.getKey();
            assertThat(new TreeSet<>(seeded.get(role)))
                    .as("角色 %s 的权限码：迁移与 BizPerms 不一致。\n"
                            + "  改了 BizPerms.ROLE_PERMS 就要核对 n_base 增量 ——\n"
                            + "  漏改的后果是「界面说他能做，实际打不通」，而两边各自看都对", role)
                    .isEqualTo(new TreeSet<>(e.getValue()));
        }
    }

    /** 追加预置角色权限的模块迁移序列（在平台序列之后执行）。 */
    private static final List<Path> MODULE_SERIES = List.of(
            Path.of("../invoice/invoice-domain/src/main/resources/db/invoice"));

    private static final Path BACKFILL = Path.of(
            "src/main/resources/db/migration/V642__builtin_role_backfill.sql");

    /** `INSERT IGNORE INTO mch_role (...) VALUES ('*', 'MANAGER', '店长', '[...]', 1, ...);` */
    private static final Pattern BACKFILL_ROW = Pattern.compile(
            "INSERT IGNORE INTO mch_role \\([^)]*\\)\\s*VALUES\\s*\\('\\*',\\s*'([A-Z_]+)',\\s*'[^']*',\\s*'(\\[[^\\]]*\\])',\\s*1,");

    @Test
    @DisplayName("★★★ V642 补齐预置角色：六个都在，权限 = V642 之前所有迁移叠加的结果（W1.1，166 缺预置行时用）")
    void backfillMatchesTheSeedStateBeforeIt() throws IOException {
        String sql = Files.readString(BACKFILL);
        Map<String, List<String>> rows = new LinkedHashMap<>();
        Matcher m = BACKFILL_ROW.matcher(sql);
        while (m.find()) {
            rows.put(m.group(1), java.util.Arrays.stream(m.group(2).replaceAll("[\\[\\]\"]", "").split(","))
                    .map(String::trim).filter(x -> !x.isEmpty()).toList());
        }
        Map<String, List<String>> before = parseSeedBefore(642);
        assertThat(rows.keySet()).containsExactlyInAnyOrderElementsOf(before.keySet());
        for (var e : before.entrySet()) {
            assertThat(new TreeSet<>(rows.get(e.getKey()))).as("V642 的 %s", e.getKey())
                    .isEqualTo(new TreeSet<>(e.getValue()));
        }
        assertThat(sql).as("只补缺失行：已有预置行（含商家已见到的版本号）一律不动")
                .doesNotContainPattern("(?im)^\\s*(UPDATE|DELETE|REPLACE)\\b");
    }

    @Test
    @DisplayName("★★ 预置角色之外没有别的 builtin —— 自定义角色不许伪装成预置")
    void onlyEightBuiltinRoles() throws IOException {
        var seeded = parseSeed();
        assertThat(seeded).hasSize(8).containsKey(BizPerms.OWNER);
        seeded.remove(BizPerms.OWNER);
        assertThat(seeded.keySet()).containsExactlyInAnyOrderElementsOf(MchStoreRole.GRANTABLE);
    }

    @Test
    @DisplayName("★★★ 只有 OWNER 能带通配 —— 其余预置角色都是显式清单")
    void onlyOwnerHasWildcard() throws IOException {
        Map<String, List<String>> seeded = parseSeed();
        for (var e : seeded.entrySet()) {
            if (e.getValue().contains("*")) {
                assertThat(e.getKey())
                        .as("通配只属于 OWNER。别的角色带上它，等于绕过整张权限表")
                        .isEqualTo(BizPerms.OWNER);
            }
        }
    }

    // ---------------------------------------------------------------- 两侧解析

    /** `UPDATE mch_role SET perms=JSON_REMOVE(perms,JSON_UNQUOTE(JSON_SEARCH(perms,'one','biz:stock')))... role_code='CLERK'...;` */
    private static final Pattern REMOVE = Pattern.compile(
            "UPDATE mch_role SET perms=JSON_REMOVE\\(perms,JSON_UNQUOTE\\(JSON_SEARCH\\(perms,'one','([^']+)'\\)\\)\\)[^;]*role_code='([^']+)'[^;]*;");

    private static Map<String, List<String>> parseSeed() throws IOException {
        Map<String, List<String>> seeded = parseSeedBefore(Integer.MAX_VALUE);
        // n_base 的角色点表在历史迁移后由增量脚本重建七个员工模板。
        String sql = Files.readString(Path.of("../../deploy/ume/n-base-four-domains/18-role-p0.sql"));
        var roles = Pattern.compile("\\('([A-Z_]+)',").matcher(sql.split("INSERT INTO p0_role")[1].split(";")[0]);
        while (roles.find()) seeded.put(roles.group(1), new java.util.ArrayList<>());
        var points = Pattern.compile("\\('([A-Z_]+)','([^']+)'\\)").matcher(
                sql.split("INSERT INTO p0_point VALUES")[1].split(";")[0]);
        while (points.find()) seeded.get(points.group(1)).add(points.group(2));
        return seeded;
    }

    /** V71 起，逐个叠加版本号小于 {@code before} 的追加迁移后的预置角色状态 */
    private static Map<String, List<String>> parseSeedBefore(int before) throws IOException {
        String sql = Files.readString(MIGRATION);
        Map<String, List<String>> out = new LinkedHashMap<>();
        Matcher m = SEED.matcher(sql);
        while (m.find()) {
            List<String> perms = java.util.Arrays.stream(
                            m.group(2).replaceAll("[\\[\\]\"]", "").split(","))
                    .map(String::trim).filter(s -> !s.isEmpty()).toList();
            out.put(m.group(1), perms);
        }
        // Later migrations append permissions to builtin roles; compare the final seed state.
        var append = Pattern.compile("UPDATE mch_role SET perms=JSON_ARRAY_APPEND\\(perms,'\\$','([^']+)'\\)[^;]*role_code='([^']+)'[^;]*;");
        try (var files = Files.list(MIGRATION.getParent())) {
            for (var file : files.filter(f -> f.getFileName().toString().matches("V[0-9]+__.*[.]sql"))
                    .filter(f -> Integer.parseInt(f.getFileName().toString().split("__")[0].substring(1)) < before)
                    .sorted(java.util.Comparator.comparingInt(f -> Integer.parseInt(f.getFileName().toString().split("__")[0].substring(1)))).toList()) {
                String body = Files.readString(file);
                var updates = append.matcher(body);
                while (updates.find()) {
                    var permissions = new java.util.ArrayList<>(out.getOrDefault(updates.group(2), List.of()));
                    if (!permissions.contains(updates.group(1))) permissions.add(updates.group(1));
                    out.put(updates.group(2), permissions);
                }
                // 去掉预置角色的码（V748 起：店员去掉 biz:stock）
                var removals = REMOVE.matcher(body);
                while (removals.find()) {
                    var permissions = new java.util.ArrayList<>(out.getOrDefault(removals.group(2), List.of()));
                    permissions.remove(removals.group(1));
                    out.put(removals.group(2), permissions);
                }
            }
        }
        // 模块自带的迁移序列在平台迁移之后跑（InvoiceSchemaConfig 等），它们追加的权限码属于终态
        if (before == Integer.MAX_VALUE)
            for (var dir : MODULE_SERIES)
                try (var files = Files.list(dir)) {
                    for (var file : files.filter(f -> f.getFileName().toString().matches("V[0-9]+__.*[.]sql"))
                            .sorted(java.util.Comparator.comparingInt(f -> Integer.parseInt(
                                    f.getFileName().toString().split("__")[0].substring(1)))).toList()) {
                        var updates = append.matcher(Files.readString(file));
                        while (updates.find()) {
                            var permissions = new java.util.ArrayList<>(out.getOrDefault(updates.group(2), List.of()));
                            if (!permissions.contains(updates.group(1))) permissions.add(updates.group(1));
                            out.put(updates.group(2), permissions);
                        }
                    }
                }
        assertThat(out).as("一条预置角色都没解析到 —— 正则或迁移文件变了？").isNotEmpty();
        return out;
    }

    /**
     * 从 {@code BizPerms} 反射出角色 → 权限码。
     *
     * <p>{@code ROLE_PERMS} 是私有的，这里刻意用反射而不是给它开个 getter ——
     * 开 getter 会让「判权表」变成一个可被业务代码读的东西，
     * 而它只该被 {@code can()} 用。守卫是唯一的例外，例外就该长得像例外。
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Set<String>> expectedFromCode() {
        try {
            var f = BizPerms.class.getDeclaredField("ROLE_PERMS");
            f.setAccessible(true);
            Map<String, List<String>> raw = (Map<String, List<String>>) f.get(null);
            Map<String, Set<String>> out = new LinkedHashMap<>();
            raw.forEach((role, perms) -> out.put(role, new TreeSet<>(perms)));
            return out;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("读不到 BizPerms.ROLE_PERMS", e);
        }
    }
}
