package ai.neargo.shop.printbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import ai.neargo.shop.print.api.FrozenJson;
import ai.neargo.shop.print.api.PrintHashes;
import ai.neargo.shop.printing.center.support.PrintJsonCodec;
import ai.neargo.shop.trade.order.printing.PrintSnapshotJson;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.json.JsonMapper;

/**
 * P3 review B7 / 事项 19：交易库 {@code biz_print_fact.snapshot} 是 MySQL JSON 列（测试 schema 是 TEXT，测不出来）。
 * 存进去的规范文本读回后格式变了；读回先规范化，hash 才与写入时一致，打印中心的校验才过。
 */
class PrintSnapshotJsonMysqlTest {

    @Test
    void snapshotReadBackFromAMysqlJsonColumnMatchesItsHashAfterCanonicalization() {
        String url = System.getenv("COMMERCE_MYSQL_URL");
        assumeTrue(url != null && url.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/\\?.*"));
        String schema = "print_json_test_" + UUID.randomUUID().toString().replace("-", "");
        var root = new JdbcTemplate(new DriverManagerDataSource(url, System.getenv("COMMERCE_MYSQL_USER"),
                System.getenv("COMMERCE_MYSQL_PASSWORD")));
        root.execute("CREATE DATABASE " + schema);
        try {
            var db = new JdbcTemplate(new DriverManagerDataSource(url.replace("/?", "/" + schema + "?"),
                    System.getenv("COMMERCE_MYSQL_USER"), System.getenv("COMMERCE_MYSQL_PASSWORD")));
            db.execute("CREATE TABLE biz_print_fact (id BIGINT PRIMARY KEY, snapshot JSON NOT NULL, "
                    + "snapshot_hash CHAR(64) NOT NULL)");
            var json = JsonMapper.builder().build();
            String written = PrintSnapshotJson.canonical(json, "{\"payments\":[{\"tradeNo\":\"PYO1\",\"amountMinor\":1000,"
                    + "\"card\":{\"last4\":\"4242\",\"brand\":\"VISA\"}}],\"store\":\"ume早餐店\",\"a\":0.5,\"total\":null}");
            String hash = PrintHashes.sha256(written);
            db.update("INSERT INTO biz_print_fact VALUES (1, ?, ?)", written, hash);

            String raw = db.queryForObject("SELECT snapshot FROM biz_print_fact WHERE id=1", String.class);
            assertThat(raw).as("MySQL JSON 列按自己的格式返回").isNotEqualTo(written);
            assertThat(PrintHashes.sha256(raw)).isNotEqualTo(hash);

            String normalized = PrintSnapshotJson.canonical(json, raw);
            assertThat(normalized).isEqualTo(written);
            assertThat(PrintHashes.sha256(normalized)).isEqualTo(hash);
            // 打印中心按 PrintJsonCodec 再核一次：与交易侧的规范化同一口径
            var codec = new PrintJsonCodec();
            codec.verify(new FrozenJson(normalized, hash));
            assertThat(codec.freeze(raw)).isEqualTo(new FrozenJson(written, hash));
        } finally {
            root.execute("DROP DATABASE " + schema);
        }
    }
}
