package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.media.MediaRefColumn;
import ai.neargo.shop.media.MediaRefSource;
import ai.neargo.shop.support.RenamedMediaTables;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/**
 * V347：图片地址从 COS 公网域名迁到规范地址 img.hxmall.top（ADR-026，TDD-图片走服务器与流量切换 T5）。
 *
 * <p>两件事分开证：
 * <ol>
 *   <li><b>覆盖面</b>：迁移里的字段 = 回收扫描登记表的字段，一个不多一个不少。
 *       将来加了图片列而这份迁移没覆盖到，那一列里的 COS 地址会一直直连 COS —— 流量费照旧，而且不报错；</li>
 *   <li><b>替换语义</b>：单值、JSON 数组、富文本里嵌着的都换，相似域名不动。</li>
 * </ol>
 *
 * <p>H2 与 MySQL 在 JSON 列上的行为不同，这条测试只证 H2 上的语义；
 * MySQL 9.7 上另在本机副本库跑过一次（见 TDD §五 T5 的偏差说明）。
 *
 * <p><b>不留下共享种子</b>：改动的每一行在 finally 里还原（仓库里吃过「单独跑绿、全量红」的亏）。
 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("V347 图片地址迁到 img.hxmall.top")
class MediaHostMigrationTest {

    private static final String OLD = "https://hxmall-merchant-1301656997.cos.ap-guangzhou.myqcloud.com/";
    private static final String NEW = "https://img.hxmall.top/";
    private static final Pattern UPDATE = Pattern.compile(
            "UPDATE (\\w+) SET (\\w+) = REPLACE\\(\\2, '([^']+)', '([^']+)'\\) WHERE \\2 LIKE '%\\3%';");

    /** 主迁移 + 各条补充。新增图片列时在这里加上它那条 —— 漏了的话覆盖面断言当场变红 */
    private static final List<String> MIGRATIONS = List.of(
            "V347__media_host_img.sql",
            "V369__media_host_store_banner.sql",
            "V586__media_host_brand_logo.sql",
            "V661__media_host_payment_evidence.sql");

    /** 随内嵌支付删除的表（2026-12-03）：当年换过域名，现在主应用不读写，也不再登记 */
    private static final Set<String> RETIRED = Set.of(
            "stl_payment_operation.evidence_ref", "stl_purchase_invoice.image_url");

    /**
     * 换域名（2026-09-25）之后才有、旧主库里不存在的列，旧库迁移覆盖不到也不该覆盖。
     * 加进来之前先确认它没有接过换域名之前的数据：prd_goods.industry_ext 是门店交易库的新列，
     * 内容来自 2026-10-20 才建的菜品表 fnb_dish.presentation。
     */
    private static final Set<String> ADDED_AFTER = Set.of("prd_goods.industry_ext");

    @Autowired ApplicationContext ctx;
    @Autowired JdbcTemplate jdbc;

    /** 迁移文件里的每条 UPDATE：「现在的表名.列」→ 那条 SQL（表改过名的，SQL 也换成现在的表名）。 */
    private static Map<String, String> statements() throws Exception {
        /*
         * V347 是主迁移；**后来新增的图片列各带一条补充迁移** —— V347 已应用，
         * 回去改它 checksum 就对不上，线上起不来。这里把两者合起来看，
         * 「登记表的每一列都换过域名」这条判据才不会因为文件拆开而漏掉新列。
         */
        StringBuilder sb = new StringBuilder();
        for (String f : MIGRATIONS) {
            sb.append(new ClassPathResource("db/migration/" + f).getContentAsString(StandardCharsets.UTF_8))
                    .append('\n');
        }
        String sql = sb.toString();
        Map<String, String> out = new LinkedHashMap<>();
        Matcher m = UPDATE.matcher(sql);
        while (m.find()) {
            assertThat(m.group(3)).as("旧前缀").isEqualTo(OLD);
            assertThat(m.group(4)).as("新前缀").isEqualTo(NEW);
            String table = RenamedMediaTables.currentName(m.group(1));
            out.put(table + "." + m.group(2),
                    m.group().replaceFirst("UPDATE " + m.group(1), "UPDATE " + table));
        }
        return out;
    }

    private List<MediaRefColumn> registry() {
        List<MediaRefColumn> all = new ArrayList<>();
        ctx.getBeansOfType(MediaRefSource.class).values().forEach(s -> all.addAll(s.columns()));
        return all;
    }

    @Test
    @DisplayName("★★★ 覆盖面：迁移的字段 = 回收扫描登记表的字段 —— 漏一列，那一列就一直直连 COS")
    void coversExactlyTheRegistry() throws Exception {
        Set<String> registered = new TreeSet<>();
        registry().forEach(c -> registered.add(c.table() + "." + c.column()));
        Set<String> migrated = new TreeSet<>(statements().keySet());

        assertThat(registered).as("登记表本身不能是空的 —— 空集会让下面这条断言恒真").hasSizeGreaterThan(20);
        assertThat(migrated).as("退役名单里有迁移没覆盖过的列，删掉").containsAll(RETIRED);
        migrated.removeAll(RETIRED);
        assertThat(registered).as("新增列名单里有已不登记的列，删掉").containsAll(ADDED_AFTER);
        registered.removeAll(ADDED_AFTER);
        assertThat(migrated).isEqualTo(registered);
    }

    @Test
    @Transactional // 真实 UPDATE 扫整表；其他已有品牌即使带旧地址也随测试回滚。
    @DisplayName("品牌单值标识图换规范域名，NULL、规范地址与相似域名不变")
    void migratesBrandLogoWithoutChangingOtherHostsOrNull() throws Exception {
        String brandNo = "MEDIA_HOST_" + UUID.randomUUID().toString().replace("-", "");
        String where = " WHERE tenant_no = ? AND brand_no = ?";
        try {
            jdbc.update("INSERT INTO mch_brand (tenant_no,brand_no,management_no,name,logo,status,"
                            + "scope_revision,name_key,created_at,updated_at,created_by,updated_by)"
                            + " VALUES ('MAIN',?,?,'Media host fixture',?,'DRAFT',0,'Media host fixture',"
                            + "CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'TEST','TEST')",
                    brandNo, brandNo, OLD + "brand/logo.png");
            String migration = statements().get("mch_brand.logo");
            assertThat(migration).as("品牌标识图必须有独立补充迁移").isNotNull();
            jdbc.execute(migration);
            assertThat(jdbc.queryForObject("SELECT logo FROM mch_brand" + where, String.class, "MAIN", brandNo))
                    .isEqualTo(NEW + "brand/logo.png");

            String similar = "https://hxmall-merchant-1301656997.cos.ap-guangzhou.myqcloud.comx/brand/logo.png";
            for (String untouched : new String[] {NEW + "brand/logo.png", similar, null}) {
                jdbc.update("UPDATE mch_brand SET logo = ?" + where, untouched, "MAIN", brandNo);
                jdbc.execute(migration);
                assertThat(jdbc.queryForObject("SELECT logo FROM mch_brand" + where, String.class, "MAIN", brandNo))
                        .as("规范地址、相似域名和 NULL 必须保持原值").isEqualTo(untouched);
            }
        } finally {
            jdbc.update("DELETE FROM mch_brand" + where, "MAIN", brandNo);
        }
    }

    @Test
    @DisplayName("★★★ 替换语义：单值、JSON 数组、富文本都换，相似域名不动；每一行用完还原")
    void replacesEveryForm() throws Exception {
        Map<String, String> sqlByColumn = statements();
        String value = "[\"" + OLD + "a/b.jpg\",\"" + OLD + "c/d.png\"]";
        String expected = "[\"" + NEW + "a/b.jpg\",\"" + NEW + "c/d.png\"]";
        String untouched = "[\"https://hxmall-merchant-1301656997.cos.ap-guangzhou.myqcloud.comx/e.jpg\"]";
        List<String> exercised = new ArrayList<>();

        for (MediaRefColumn c : registry()) {
            if (ADDED_AFTER.contains(c.table() + "." + c.column())) {
                continue;
            }
            /*
             * keyColumn 不保证只对应一行：ord_item 一个 sub_order_no 有多件。
             * 直接 LIMIT 1 再按它去 queryForObject，碰上「这一单有两件」就抛 IncorrectResultSize，
             * 而这取决于本测试之前哪条用例往同一张 H2 库里插过多件单 —— 表现成与本测试无关的随机串台
             * （报表用例落多件单后，全量里它恰好排在前面就红）。所以挑一个只对应一行的键。
             * 都对应多行时跳过该列（与这张表为空时同样处理），下面的 exercised ≥ 5 仍兜得住。
             * 只挑这一列本来就有值的行：有的列与别的列成对约束（stl_payment_operation 的
             * evidence_ref 与 evidence_json 须同为空或同有值），把空值行改成非空会撞约束，
             * 撞不撞又取决于之前的用例落了什么行 —— 同样表现为全量里随机红。
             */
            List<Object> keys = jdbc.queryForList(
                    "SELECT " + c.keyColumn() + " FROM " + c.table()
                            + " WHERE " + c.column() + " IS NOT NULL"
                            + " GROUP BY " + c.keyColumn() + " HAVING COUNT(*) = 1"
                            + " ORDER BY " + c.keyColumn() + " LIMIT 1", Object.class);
            if (keys.isEmpty()) {
                continue;
            }
            Object key = keys.get(0);
            String where = " WHERE " + c.keyColumn() + " = ?";
            String original = jdbc.queryForObject(
                    "SELECT CAST(" + c.column() + " AS VARCHAR) FROM " + c.table() + where, String.class, key);
            try {
                jdbc.update("UPDATE " + c.table() + " SET " + c.column() + " = ?" + where, value, key);
                jdbc.execute(sqlByColumn.get(c.table() + "." + c.column()));
                assertThat(jdbc.queryForObject("SELECT CAST(" + c.column() + " AS VARCHAR) FROM "
                        + c.table() + where, String.class, key))
                        .as("%s.%s", c.table(), c.column()).isEqualTo(expected);

                jdbc.update("UPDATE " + c.table() + " SET " + c.column() + " = ?" + where, untouched, key);
                jdbc.execute(sqlByColumn.get(c.table() + "." + c.column()));
                assertThat(jdbc.queryForObject("SELECT CAST(" + c.column() + " AS VARCHAR) FROM "
                        + c.table() + where, String.class, key))
                        .as("%s.%s：只差一个字符的别家域名不能被换", c.table(), c.column()).isEqualTo(untouched);
                exercised.add(c.table() + "." + c.column());
            } finally {
                jdbc.update("UPDATE " + c.table() + " SET " + c.column() + " = ?" + where, original, key);
            }
        }
        assertThat(exercised).as("至少要真跑到几列，否则这条测试什么都没证（跑到的：%s）", exercised)
                .hasSizeGreaterThanOrEqualTo(5);
    }
}
