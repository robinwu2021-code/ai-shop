package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.config.ModuleMapperScanConfig;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;

/**
 * 会员营销库的表只能从会员营销的数据源和事务访问。漏绑时不报错，会静默落到主库，所以读源码守住：
 *
 * <ol>
 *   <li>实体或注解 SQL 用到会员营销表的 Mapper，要带会员营销标记，并且所在的包被扫描配置收到；</li>
 *   <li>手写 SQL 用到会员营销表的类，要点名会员营销的数据源；图片引用清单里的会员营销表要写明模块；</li>
 *   <li>注入会员营销 Mapper 的类，{@code @Transactional} 要点名会员营销的事务。</li>
 * </ol>
 *
 * <p>表的清单取自会员营销库自己的迁移。例外写在本类里，每条写明原因；不再需要的例外也会变红。
 */
@DisplayName("架构 · 会员营销库的表只走会员营销的数据源和事务")
class MemberDatabaseBindingTest {
    private static final Path ROOT = Paths.get(System.getProperty("user.dir")).getParent().getParent();
    private static final Path MIGRATIONS = ROOT.resolve("backend/shop-core/src/main/resources/db/n_member");

    /** 建在会员营销库的基线里，但归属已改到门店交易库（库-09）。 */
    private static final Set<String> MOVED_TO_TRADE = Set.of("prd_topic", "prd_topic_goods");

    private static final Map<String, String> SQL_EXCEPTIONS = Map.of(
            "BrandPromotionCostServiceImpl", "连锁费用分摊：同一段事务还读写订单表和三张没有归属的旧表，要先定设计",
            "BrandMarketingApplicationServiceImpl", "连锁费用分摊的查询，与上一条一起改");

    private static final Map<String, String> TX_EXCEPTIONS = Map.of(
            "ActivityPricingServiceImpl", "加入下单事务；名额由 ActivityOrderQuota 自己开会员营销事务",
            "UnifiedOrderActivityPricingServiceImpl", "加入下单事务；名额由 ActivityOrderQuota 自己开会员营销事务",
            "CouponTemplateServiceImpl", "外层锁商家归属，会员营销的写在里层 memberTx",
            "TimesCardTemplateServiceImpl", "外层锁商家归属，会员营销的写在里层 memberTx",
            "CouponUseServiceImpl", "外层锁门店归属，会员营销的写在里层 redeemTx",
            "MemberCodeResolveServiceImpl", "写的是平台基础库的会员码票据，会员只读");

    private static final Pattern COMMENT = Pattern.compile("(?s)/\\*.*?\\*/|(?m)^\\s*//[^\\n]*");
    private static final Pattern MAPPER = Pattern.compile(
            "\\binterface\\s+(\\w+)\\s+extends\\s+([\\w.]+)\\s*(?:<\\s*([\\w.]+)\\s*>)?");
    private static final Pattern ENTITY = Pattern.compile(
            "@TableName\\(\\s*(?:value\\s*=\\s*)?\"(\\w+)\"(?s:.{0,400}?)\\bclass\\s+(\\w+)");
    private static final Pattern SQL_TABLE = Pattern.compile("(?i)\\b(?:from|join|into|update)\\s+`?([a-z]\\w*)`?");
    private static final Pattern LITERAL = Pattern.compile("(?s)\"\"\".*?\"\"\"|\"(?:\\\\.|[^\"\\\\\\n])*\"");
    /** 自己拿连接执行 SQL 的类；交给已绑库 Mapper 的查询片段不算 */
    private static final Pattern OWN_CONNECTION = Pattern.compile(
            "\\b(?:\\w*JdbcTemplate|JdbcClient|JdbcTransactionStore|ManagementRepository|DataSource)\\b"
                    + "|@(?:Select|Insert|Update|Delete)\\s*\\(");
    private static final Pattern MAIN_MEDIA = Pattern.compile("(?<!\\w)of\\(\"(\\w+)\"");
    private static final Pattern TX = Pattern.compile("@Transactional\\b(\\([^)]*\\))?");

    private final Set<String> tables = memberTables();
    private final Map<Path, String> sources = sources();

    @Test
    @DisplayName("用到会员营销表的 Mapper 都带标记，并被会员营销的扫描收到")
    void mappersAreBound() {
        Map<String, String> entities = new HashMap<>();
        sources.values().forEach(text -> ENTITY.matcher(text).results()
                .forEach(m -> entities.put(m.group(2), m.group(1))));
        List<String> wrong = new ArrayList<>();
        int seen = 0;
        for (var source : sources.entrySet()) {
            Matcher m = MAPPER.matcher(source.getValue());
            while (m.find()) {
                String entity = m.group(3) == null ? "" : m.group(3).substring(m.group(3).lastIndexOf('.') + 1);
                if (!tables.contains(entities.getOrDefault(entity, ""))) {
                    continue;
                }
                seen++;
                String marker = m.group(2).substring(m.group(2).lastIndexOf('.') + 1);
                if (!marker.startsWith("MemberMarketing") || !scanned(source.getValue(), marker)) {
                    wrong.add(m.group(1) + "（" + entities.get(entity) + "）继承 " + marker);
                }
            }
        }
        assertThat(seen).as("一个 Mapper 都没认出来，这条守卫等于没跑").isGreaterThan(30);
        assertThat(wrong).as("这些 Mapper 会静默落到别的库").isEmpty();
    }

    @Test
    @DisplayName("手写 SQL 与图片引用清单点名会员营销的数据源")
    void handWrittenSqlNamesTheMemberDatabase() {
        Map<String, Set<String>> wrong = new TreeMap<>();
        sources.forEach((path, text) -> {
            Set<String> hits = new TreeSet<>();
            if (OWN_CONNECTION.matcher(text).find() && !text.contains("MEMBER_MARKETING_") && !text.contains("MemberMarketing")
                    && !text.contains("MemberScopeRepository")) {
                hits.addAll(sqlTables(text));
            }
            MAIN_MEDIA.matcher(text).results().map(m -> m.group(1)).filter(tables::contains).forEach(hits::add);
            if (!hits.isEmpty()) {
                wrong.put(className(path), hits);
            }
        });
        assertOnlyExceptions(wrong, SQL_EXCEPTIONS);
    }

    @Test
    @DisplayName("注入会员营销 Mapper 的类，事务点名会员营销")
    void transactionsNameTheMemberDatabase() {
        Set<String> mappers = new TreeSet<>();
        sources.values().forEach(text -> MAPPER.matcher(text).results()
                .filter(m -> m.group(2).contains("MemberMarketing")).forEach(m -> mappers.add(m.group(1))));
        // 同名的 SettingMapper 在平台设置里也有一个，按 import 认
        Pattern injected = Pattern.compile("\\b(" + String.join("|", mappers) + ")\\s+\\w+\\s*[;,)]");
        Map<String, Set<String>> wrong = new TreeMap<>();
        sources.forEach((path, text) -> {
            if (!injected.matcher(text).find() || text.contains("ai.neargo.shop.platform.mapper")) {
                return;
            }
            Set<String> plain = new TreeSet<>();
            TX.matcher(text).results().filter(m -> !m.group().contains("MEMBER_MARKETING_TX_MANAGER"))
                    .forEach(m -> plain.add(m.group()));
            if (!plain.isEmpty()) {
                wrong.put(className(path), plain);
            }
        });
        assertOnlyExceptions(wrong, TX_EXCEPTIONS);
    }

    private static void assertOnlyExceptions(Map<String, Set<String>> found, Map<String, String> exceptions) {
        Map<String, Set<String>> added = new TreeMap<>(found);
        added.keySet().removeAll(exceptions.keySet());
        assertThat(added).as("没有点名会员营销库，会静默落到主库").isEmpty();
        Set<String> stale = new TreeSet<>(exceptions.keySet());
        stale.removeAll(found.keySet());
        assertThat(stale).as("这些例外已经不需要了，从本类删掉").isEmpty();
    }

    private Set<String> sqlTables(String text) {
        Set<String> hits = new TreeSet<>();
        LITERAL.matcher(text).results().forEach(literal -> SQL_TABLE.matcher(literal.group()).results()
                .map(m -> m.group(1).toLowerCase()).filter(tables::contains).forEach(hits::add));
        return hits;
    }

    private static boolean scanned(String text, String marker) {
        Matcher p = Pattern.compile("(?m)^package ([\\w.]+);").matcher(text);
        assertThat(p.find()).isTrue();
        for (MapperScan scan : ModuleMapperScanConfig.class.getAnnotationsByType(MapperScan.class)) {
            if (ModuleDataSources.MEMBER_MARKETING_SQL_SESSION_FACTORY.equals(scan.sqlSessionFactoryRef())
                    && scan.markerInterface().getSimpleName().equals(marker)
                    && Stream.of(scan.basePackages())
                            .anyMatch(b -> p.group(1).equals(b) || p.group(1).startsWith(b + "."))) {
                return true;
            }
        }
        return false;
    }

    private static String className(Path path) {
        return path.getFileName().toString().replace(".java", "");
    }

    private static Set<String> memberTables() {
        Set<String> out = new TreeSet<>();
        try (Stream<Path> files = Files.list(MIGRATIONS)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".sql")).toList()) {
                Pattern.compile("(?i)CREATE TABLE\\s+(?:IF NOT EXISTS\\s+)?`?(\\w+)`?")
                        .matcher(Files.readString(file, StandardCharsets.UTF_8)).results()
                        .forEach(m -> out.add(m.group(1).toLowerCase()));
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        out.removeAll(MOVED_TO_TRADE);
        assertThat(out).as("会员营销库的迁移里没解析到表").hasSizeGreaterThan(30);
        return out;
    }

    private static Map<Path, String> sources() {
        Map<Path, String> out = new TreeMap<>();
        for (String top : List.of("backend", "backend-plugins")) {
            try (Stream<Path> files = Files.walk(ROOT.resolve(top))) {
                for (Path file : files.filter(f -> f.toString().endsWith(".java")
                        && f.toString().contains("/src/main/java/")).toList()) {
                    out.put(file, COMMENT.matcher(Files.readString(file, StandardCharsets.UTF_8)).replaceAll(""));
                }
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
        return out;
    }
}
