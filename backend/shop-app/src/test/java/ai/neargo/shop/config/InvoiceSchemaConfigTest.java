package ai.neargo.shop.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 台湾 Q4：发票表结构以 db/invoice 为准；独立库只跑 ivc_*，平台脚本只在共用主库时跑。 */
class InvoiceSchemaConfigTest {
    private static final Path RES = Path.of("../invoice/invoice-domain/src/main/resources");
    private static final Pattern PLATFORM_TABLE = Pattern.compile(
            "(?i)(update|insert(\\s+ignore)?\\s+into|delete\\s+from|alter\\s+table|create\\s+table)\\s+`?(mch_|sys_)");

    @Test
    @DisplayName("共用主库跑两个目录，独立库只跑发票自己的表")
    void locationsFollowTheLayout() {
        assertThat(InvoiceSchemaConfig.locations(false)).isEqualTo("classpath:db/invoice,classpath:db/invoice-platform");
        assertThat(InvoiceSchemaConfig.locations(true)).isEqualTo("classpath:db/invoice");
    }

    @Test
    @DisplayName("db/invoice 不碰平台表；改平台表的脚本都在 db/invoice-platform，版本号两边不重复")
    void platformScriptsLiveApart() throws Exception {
        var own = new java.util.TreeSet<Integer>();
        try (var files = Files.list(RES.resolve("db/invoice"))) {
            for (Path f : files.toList()) {
                assertThat(PLATFORM_TABLE.matcher(Files.readString(f)).find())
                        .as("%s 改了平台表：挪到 db/invoice-platform", f.getFileName()).isFalse();
                own.add(Integer.parseInt(f.getFileName().toString().split("__")[0].substring(1)));
            }
        }
        try (var files = Files.list(RES.resolve("db/invoice-platform"))) {
            for (Path f : files.toList()) {
                int v = Integer.parseInt(f.getFileName().toString().split("__")[0].substring(1));
                assertThat(own).as("版本号 V%d 两个目录重复", v).doesNotContain(v);
            }
        }
    }
}
