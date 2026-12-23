package ai.neargo.shop.scenario;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 宿主测试的库没有行业库，行业句柄就是主库：按行业库设计 DDL 补建各行业共用的 {@code ind_*} 表。
 * 美业自己的表（{@code bty_*}、{@code rsv_*}）不在这里建，由启动时的美业迁移建（{@code shop.beauty.migration.mode=migrate}）。
 */
final class BeautyIndustrySharedTables {
    private static final Path DESIGN = Path.of("../../backend-plugins/shop-industry-beauty/beauty-core/src/test/"
            + "resources/db/n_industry/V1__industry_design.sql");

    private BeautyIndustrySharedTables() {}

    static void create(JdbcTemplate sql) {
        String text;
        try {
            text = Files.readString(DESIGN, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot read " + DESIGN.toAbsolutePath(), ex);
        }
        for (int start = text.indexOf("CREATE TABLE `ind_"); start >= 0; ) {
            int end = text.indexOf(";\n", start);
            sql.execute(text.substring(start, end).replaceFirst("CREATE TABLE", "CREATE TABLE IF NOT EXISTS"));
            start = text.indexOf("CREATE TABLE `ind_", end);
        }
    }
}
