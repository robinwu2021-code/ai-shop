package ai.neargo.shop.infra;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import java.util.Arrays;
import static org.assertj.core.api.Assertions.assertThat;

/** Multiple Spring test contexts must preserve shared seeds without key collisions. */
class SchemaSeedReplayTest {
    @Test void full_schema_and_extra_seeds_can_be_replayed() throws Exception {
        // Real SQL-init and pooled callers use different physical sessions. Closing
        // the creator must not leave CHECK comparators bound to that dead session.
        var ds = new DriverManagerDataSource(
            "jdbc:h2:mem:seed-replay-cross-connection;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
            "sa", "");
        // 脚本与顺序直接读测试环境自己的配置：这里另抄一份的话，那边加了脚本这边不会知道
        var locations = new YamlPropertySourceLoader().load("h2db", new ClassPathResource("application-h2db.yml"))
                .getFirst().getProperty("spring.sql.init.schema-locations").toString();
        var script = new ResourceDatabasePopulator(Arrays.stream(locations.split(","))
                .map(l -> new ClassPathResource(l.trim().substring("classpath:".length()))).toArray(Resource[]::new));
        script.execute(ds);
        var sql=new JdbcTemplate(ds);
        sql.update("UPDATE mch_admission_policy SET daily_amount_limit_minor=12345 WHERE legal_form='NATURAL_PERSON'");
        script.execute(ds);
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM mch_admission_policy WHERE legal_form='MICRO'",Long.class)).isZero();
        assertThat(sql.queryForObject("SELECT daily_amount_limit_minor FROM mch_admission_policy WHERE legal_form='NATURAL_PERSON'",Long.class)).isEqualTo(12345);
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM sys_pay_channel_market WHERE pay_channel IN ('WECHAT','ALIPAY')",Long.class)).isEqualTo(2);
        // V763 补单码、V764 改成组合鉴权：重放后不能多出一条只要建单权限就放行的规则
        assertThat(sql.queryForList("SELECT a.selector FROM sys_api_action_rule a JOIN sys_api_resource r ON r.id=a.resource_id "
                + "WHERE r.pattern='/biz/store/snapshots/members' AND a.match_value='biz:order:create'", String.class))
                .containsExactly("ALL");
    }
}
