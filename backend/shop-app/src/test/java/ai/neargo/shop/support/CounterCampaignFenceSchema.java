package ai.neargo.shop.support;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;

/**
 * MySQL 测试库由 H2 版转换，不带柜台活动围栏的触发器，{@code CounterCampaignFence.validateSchema()} 因此不会通过。
 * 要用这项能力的测试在这里按它唯一的出处 V603 装上围栏表与 21 个触发器。
 */
public final class CounterCampaignFenceSchema {

    private CounterCampaignFenceSchema() {
    }

    public static void install(DataSource source) throws IOException {
        String text = new ClassPathResource("db/migration/V603__counter_campaign_owner_fence.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        int open = text.indexOf("DELIMITER $$"), close = text.lastIndexOf("DELIMITER ;");
        var sql = new JdbcTemplate(source);
        remove(source);
        sql.execute("DROP TABLE IF EXISTS mkt_counter_campaign_fence");
        // 先去注释再按分号切：文件头注释里自带分号
        String head = text.substring(0, open).lines().filter(l -> !l.strip().startsWith("--"))
                .collect(Collectors.joining("\n"));
        for (String statement : head.split(";")) if (!statement.isBlank()) sql.execute(statement.strip());
        var triggers = new EncodedResource(new ByteArrayResource(text.substring(open + "DELIMITER $$".length(), close)
                .getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8);
        sql.execute((ConnectionCallback<Void>) c -> {
            ScriptUtils.executeSqlScript(c, triggers, false, false, "--", "$$", "/*", "*/");
            return null;
        });
    }

    /** 拆掉触发器：同一个测试库还给别的用例用时，免得它们的写入被围栏拦下 */
    public static void remove(DataSource source) {
        var sql = new JdbcTemplate(source);
        sql.queryForList("SELECT trigger_name FROM information_schema.triggers WHERE trigger_schema=DATABASE()"
                + " AND trigger_name LIKE 'trg\\_ccf\\_%'", String.class)
                .forEach(name -> sql.execute("DROP TRIGGER " + name));
    }
}
