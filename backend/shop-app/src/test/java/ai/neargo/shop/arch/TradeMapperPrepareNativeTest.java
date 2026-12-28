package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.common.config.TradeSqlMapper;
import ai.neargo.shop.common.config.TradeTableMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.apache.ibatis.mapping.MappedStatement;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.core.type.filter.AssignableTypeFilter;

/**
 * 交易句柄上的每条语句都能在门店交易库的设计结构上预编译（TDD-零售域对齐门店交易库 §2.12 R0、§5 R3）。
 *
 * <p>不启动 Spring：只把标了 {@link TradeTableMapper} / {@link TradeSqlMapper} 的 Mapper 交给 MyBatis 拼 SQL，
 * 再用服务端预编译（{@code useServerPrepStmts=true}、{@code emulateUnsupportedPstmts=false}）发到库上 —— 表、列不存在在预编译时就报错，不需要数据。
 * 参数展不开的动态 SQL（空 {@code foreach} 等）记为「未判定」，不算失败。
 *
 * <p>结果与 {@code backend/known-trade-prepare-failures.txt}（每行一条语句 id）比，只准变短：
 * 每完成计划里的一步，对应的语句应当从基线里删掉。
 *
 * <pre>
 * TRADE_PREPARE_MYSQL_URL='jdbc:mysql://127.0.0.1:3441/n_trade_full?useSSL=false&amp;allowPublicKeyRetrieval=true' \
 * TRADE_PREPARE_MYSQL_USER=root TRADE_PREPARE_MYSQL_PASSWORD=… \
 *   mvn -o -pl shop-app -am test -Dtest=TradeMapperPrepareNativeTest
 * </pre>
 * 库结构取自 .61 的只读结构导出（{@code mysqldump --no-data}），见 §2.12 R0。
 */
class TradeMapperPrepareNativeTest {

    private static final Path BACKEND = Paths.get(System.getProperty("user.dir")).getParent();
    private static final Path KNOWN = BACKEND.resolve("known-trade-prepare-failures.txt");
    private static final Path REPORT = Paths.get(System.getProperty("user.dir"), "target", "trade-prepare-report.tsv");

    @Test
    @EnabledIfEnvironmentVariable(named = "TRADE_PREPARE_MYSQL_URL", matches = "jdbc:mysql://127[.]0[.]0[.]1:.*")
    void every_trade_statement_prepares_on_the_trade_schema() throws Exception {
        var failed = prepare(System.getenv("TRADE_PREPARE_MYSQL_URL"));
        checkLegacy(failed);
    }

    /** 本机 V2 迁移库和 .61 存量结构分别验。对 V2 精确核对命名空间、语句和报错表，缺列一律不允许。 */
    @Test
    @EnabledIfEnvironmentVariable(named = "TRADE_V2_MYSQL_URL", matches = "jdbc:mysql://127[.]0[.]0[.]1:.*")
    void v2FailuresMatchReviewedBindingsAndStatements() throws Exception {
        var failed = prepare(System.getenv("TRADE_V2_MYSQL_URL"));
        var expected = new TreeMap<String, String>();
        var manifest = BACKEND.getParent().resolve("docs/technical/design/数据库设计/数据库v2/08-Mapper待核.tsv");
        var crud = List.of("delete", "deleteById", "insert", "selectById", "selectCount", "selectList",
                "selectMaps", "selectObjs", "selectWithCursor", "updateById");
        for (var line : Files.readAllLines(manifest).stream().skip(1).toList()) {
            var cols = line.split("\t");
            if (!"n_trade_full".equals(cols[4])) continue;
            var type = cols[1].split("/src/main/java/")[1].replace(".java", "").replace('/', '.');
            var location = cols[2].split("[.]");
            if (!type.endsWith("." + location[0])) type += "$" + location[0];
            var methods = location.length == 1 ? crud : List.of(location[1]);
            for (var method : methods) expected.put(type + "." + method, cols[5]);
        }
        assertThat(failed.keySet()).containsExactlyInAnyOrderElementsOf(expected.keySet());
        failed.forEach((name, error) -> assertThat(error).as(name)
                .endsWith("." + expected.get(name) + "' doesn't exist"));
    }

    private static TreeMap<String, String> prepare(String url) throws Exception {
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        var global = new GlobalConfig().setDbConfig(new GlobalConfig.DbConfig());
        global.getDbConfig().setLogicDeleteField("deleted");
        global.getDbConfig().setLogicDeleteValue("1");
        global.getDbConfig().setLogicNotDeleteValue("0");
        GlobalConfigUtils.setGlobalConfig(configuration, global);
        for (Class<?> mapper : tradeMappers()) {
            configuration.addMapper(mapper);
        }

        var failed = new TreeMap<String, String>();
        int prepared = 0, undecided = 0;
        // 服务端预编译失败时驱动默认退回客户端模拟（不查表），必须关掉，否则缺表也「通过」
        url = url + (url.contains("?") ? "&" : "?") + "useServerPrepStmts=true&emulateUnsupportedPstmts=false";
        try (Connection db = DriverManager.getConnection(url, System.getenv("TRADE_PREPARE_MYSQL_USER"),
                System.getenv("TRADE_PREPARE_MYSQL_PASSWORD"))) {
            for (Object o : configuration.getMappedStatements().toArray()) {
                if (!(o instanceof MappedStatement ms) || ms.getId().endsWith("!selectKey")) continue;
                String sql;
                try {
                    sql = ms.getBoundSql(null).getSql();
                } catch (RuntimeException unexpandable) {
                    undecided++;
                    continue;
                }
                try (var statement = db.prepareStatement(sql)) {
                    prepared++;
                } catch (SQLException e) {
                    if (e.getErrorCode() == 1146 || e.getErrorCode() == 1054) {
                        failed.put(ms.getId(), e.getMessage());
                    } else {
                        undecided++;
                    }
                }
            }
        }

        Files.createDirectories(REPORT.getParent());
        var report = new ArrayList<String>();
        failed.forEach((id, message) -> report.add(id + "\t" + message.replace('\t', ' ')));
        Files.write(REPORT, report, StandardCharsets.UTF_8);

        assertThat(prepared).as("一条都没预编译 —— 扫描或连库失效了").isPositive();
        System.out.printf("trade prepare: prepared=%d failed=%d undecided=%d%n", prepared, failed.size(), undecided);
        return failed;
    }

    private static void checkLegacy(TreeMap<String, String> failed) throws Exception {
        Set<String> known = new TreeSet<>();
        if (Files.exists(KNOWN)) {
            for (String line : Files.readAllLines(KNOWN, StandardCharsets.UTF_8)) {
                if (!line.isBlank() && !line.startsWith("#")) known.add(line.trim());
            }
        }
        Set<String> added = new TreeSet<>(failed.keySet());
        added.removeAll(known);
        Set<String> gone = new TreeSet<>(known);
        gone.removeAll(failed.keySet());
        assertThat(added).as("新的预编译失败（表或列不在门店交易库），详情见 %s：\n  %s", REPORT,
                String.join("\n  ", added)).isEmpty();
        assertThat(gone).as("这些已经能预编译了，从 known-trade-prepare-failures.txt 删掉：\n  %s",
                String.join("\n  ", gone)).isEmpty();
    }

    private static List<Class<?>> tradeMappers() throws ClassNotFoundException {
        var scanner = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(AnnotatedBeanDefinition definition) {
                return definition.getMetadata().isInterface();
            }
        };
        scanner.addIncludeFilter(new AssignableTypeFilter(TradeTableMapper.class));
        scanner.addIncludeFilter(new AssignableTypeFilter(TradeSqlMapper.class));
        var out = new ArrayList<Class<?>>();
        var seen = new TreeSet<String>();
        // 门店交易库生成的商品 Mapper 用商品句柄标记，也指向 n_trade_full（重构方案 M0）
        var store = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(AnnotatedBeanDefinition definition) {
                return definition.getMetadata().isInterface();
            }
        };
        store.addIncludeFilter(new AssignableTypeFilter(ProductTableMapper.class));
        var candidates = new ArrayList<>(scanner.findCandidateComponents("ai.neargo.shop"));
        candidates.addAll(store.findCandidateComponents("ai.neargo.shop.store"));
        for (BeanDefinition definition : candidates) {
            String name = definition.getBeanClassName();
            if (name == null || !seen.add(name)) continue;
            Class<?> type = Class.forName(name);
            if (type == TradeTableMapper.class || type == TradeSqlMapper.class || type == ProductTableMapper.class) continue;
            out.add(type);
        }
        return out;
    }
}
