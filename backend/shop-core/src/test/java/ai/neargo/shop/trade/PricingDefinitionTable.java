package ai.neargo.shop.trade;

import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.jdbc.core.JdbcTemplate;

/** 计价定义表照设计稿建在真 MySQL 上；行里的内容怎么摆，只在这里和 {@code PricingDefinitions} 出现 */
final class PricingDefinitionTable {
    private static final String TABLE = "ord_pricing_definition";
    private static final Path DDL = Path.of("../../docs/technical/design/schema/ddl/05-n_trade.sql");

    private PricingDefinitionTable() { }

    static void create(JdbcTemplate jdbc) throws IOException {
        String all = Files.readString(DDL);
        int start = all.indexOf("CREATE TABLE `" + TABLE + "` (");
        jdbc.execute(all.substring(start, all.indexOf(';', all.indexOf("\n) ENGINE", start))));
    }

    /** 与生产一致的乐观锁插件 */
    static MybatisPlusInterceptor optimisticLock() {
        var interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());
        return interceptor;
    }

    /** 一家餐饮店生效的配置，连同它基于的那一版模板 */
    static void storeWithTemplate(JdbcTemplate jdbc, String entity, String store, String revisionNo,
            String templateRevisionNo, String engine, String effective) {
        String insert = "INSERT INTO ord_pricing_definition(template_no,version_no,revision_no,status,definition_kind,"
                + "scope_type,industry_code,entity_no,store_no,template_code,base_definition_no,base_version_no,"
                + "schema_version,engine_spec_version,rule_catalog_version,content)"
                + " VALUES(?,1,?,'ACTIVE',?,?,'FOOD',?,?,?,?,?,3,?,'CATALOG',?)";
        jdbc.update(insert, "PT1", templateRevisionNo, "TEMPLATE", "INDUSTRY", "", "", "T", null, null, engine,
                "{\"definition\":" + effective + ",\"hash\":\"T\"}");
        jdbc.update(insert, "PC1", revisionNo, "STORE_CONFIG", "STORE", entity, store, "", "PT1", 1, engine,
                "{\"override\":{},\"effective\":" + effective + ",\"hash\":\"E\"}");
    }

    static long templates(JdbcTemplate jdbc) {
        return count(jdbc, "definition_kind='TEMPLATE' AND version_no=1");
    }

    static long stores(JdbcTemplate jdbc) {
        return count(jdbc, "definition_kind='STORE_CONFIG' AND version_no=1");
    }

    static long publishedTemplates(JdbcTemplate jdbc) {
        return count(jdbc, "definition_kind='TEMPLATE' AND status<>'DRAFT'");
    }

    static long publishedStores(JdbcTemplate jdbc) {
        return count(jdbc, "definition_kind='STORE_CONFIG' AND status<>'DRAFT'");
    }

    private static long count(JdbcTemplate jdbc, String where) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + TABLE + " WHERE " + where, Long.class);
    }

    static <T> T ofRevision(JdbcTemplate jdbc, String column, String revisionNo, Class<T> type) {
        return jdbc.queryForObject("SELECT " + column + " FROM " + TABLE + " WHERE revision_no=?", type, revisionNo);
    }

    /** 正在编辑的那一版：最大的版本号 */
    static Integer workingSchema(JdbcTemplate jdbc, String no) {
        return jdbc.queryForObject("SELECT schema_version FROM " + TABLE
                + " WHERE template_no=? ORDER BY version_no DESC LIMIT 1", Integer.class, no);
    }
}
