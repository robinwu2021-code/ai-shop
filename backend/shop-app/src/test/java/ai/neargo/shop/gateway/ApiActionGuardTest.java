package ai.neargo.shop.gateway;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.gateway.biz.ApiActionGuard;
import ai.neargo.shop.gateway.biz.OfflineRecordSelector;
import ai.neargo.shop.gateway.core.end.GatewayEndRuntimes;
import ai.neargo.shop.gateway.iam.resource.JdbcResourceStore;
import ai.neargo.shop.trade.api.biz.BizOfflineRecordController;
import ai.neargo.shop.trade.api.biz.BizOfflineRecordController.RecordBody;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ApiActionGuardTest {
    private final MockHttpServletRequest request = new MockHttpServletRequest();
    private ApiActionGuard guard;
    private JdbcTemplate jdbc;

    @BeforeEach
    void setup() throws Exception {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:guard;MODE=MySQL;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("DROP ALL OBJECTS");
        String schema = Files.readString(Path.of("src/test/resources/schema-test.sql"));
        for (String table : List.of("sys_api_resource", "sys_function", "sys_function_point")) {
            int start = schema.indexOf("CREATE TABLE IF NOT EXISTS " + table + "\n");
            jdbc.execute(schema.substring(start, schema.indexOf(");", start) + 1));
        }
        var migration = new ResourceDatabasePopulator(new ClassPathResource("db/migration/V762__api_action_rule.sql"));
        migration.execute(ds);
        migration.execute(ds);
        guard = new ApiActionGuard(new JdbcResourceStore(ds, mock(GatewayEndRuntimes.class)),
                List.of(new OfflineRecordSelector()));
        request.setMethod("POST");
        request.addHeader("X-Store-No", "S1");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/biz/payment/offline-records");
        request.setAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE, new HandlerMethod(
                new BizOfflineRecordController(null, null), "record", String.class, RecordBody.class));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void clear() {
        BizContext.clear();
        RequestContextHolder.resetRequestAttributes();
    }

    private void login(Set<String> codes) {
        BizContext.set(new BizContext("E", Set.of(), Set.of(), Set.of("S1"), "S1", false,
                Map.of(), Map.of("S1", codes)));
    }

    private boolean allowed(String method) {
        try {
            return guard.check(new RecordBody(100, "TWD", method, null, null, null, null, null));
        } catch (BizException denied) {
            assertThat(denied.getMessage()).isEqualTo("BIZ_ROLE_FORBIDDEN");
            return false;
        }
    }

    public record LegacyPermissions(Set<String> grants) {
        public boolean canBiz(String requested) {
            return grants.contains(requested);
        }
    }

    // 冻结迁移前的表达式作为独立基线。生产选择器和数据库映射都不能作为测试预期。
    private boolean legacyAllows(String method, Set<String> grants) {
        var context = new StandardEvaluationContext();
        context.setBeanResolver((ignored, name) -> new LegacyPermissions(grants));
        context.setVariable("body", new RecordBody(100, "TWD", method, null, null, null, null, null));
        return Boolean.TRUE.equals(new SpelExpressionParser().parseExpression(
                "(#body.method() == 'CASH' and @perm.canBiz('pay:cash:receive')) or "
                        + "(#body.method() != 'CASH' and @perm.canBiz('mch:pay:offline:record'))").getValue(context));
    }

    @Test
    void everyDecisionMatchesLegacy() {
        assertThat(jdbc.queryForObject("select count(*) from sys_api_action_rule", Integer.class)).isEqualTo(4);
        for (Set<String> grants : List.of(Set.<String>of(), Set.of(BizPerms.PAY_COLLECT), Set.of(BizPerms.CASH_RECEIVE),
                Set.of(BizPerms.PAY_OFFLINE_RECORD), Set.of(BizPerms.CASH_RECEIVE, BizPerms.PAY_OFFLINE_RECORD))) {
            login(grants);
            for (String method : List.of("CASH", "OTHER", "EXTERNAL_POS", "BANK_TRANSFER")) {
                boolean legacy = legacyAllows(method, grants);
                assertThat(allowed(method)).as("%s %s", grants, method).isEqualTo(legacy);
            }
        }
        assertThat(guard.mismatches()).isZero();
    }

    @Test
    void routeAndActiveCatalogAreRequiredEvenForWildcard() {
        login(Set.of("*"));
        request.setMethod("GET");
        assertThat(allowed("CASH")).isFalse();
        request.setMethod("POST");
        jdbc.update("update sys_api_resource set status='DISABLED'");
        assertThat(allowed("CASH")).isFalse();
        jdbc.update("update sys_api_resource set status='ENABLED'");
        jdbc.update("update sys_function set enabled=0");
        assertThat(allowed("CASH")).isFalse();
        jdbc.update("update sys_function set enabled=1");
        jdbc.update("update sys_api_action_rule set selector='INVALID' where match_value='OTHER'");
        assertThat(allowed("CASH")).isFalse();
    }

    @Test
    void driftInEitherDirectionNeverAllows() {
        jdbc.update("update sys_api_action_rule set perm_code='mch:pay:offline:record' where match_value='CASH'");
        login(Set.of(BizPerms.CASH_RECEIVE));
        assertThat(allowed("CASH")).isFalse();
        login(Set.of(BizPerms.PAY_OFFLINE_RECORD));
        assertThat(allowed("CASH")).isFalse();
        assertThat(guard.mismatches()).isEqualTo(2);
    }

    @Test
    void wrongStoreUnknownMethodAndMissingPolicyFailClosed() {
        login(Set.of("*"));
        assertThat(allowed("INVALID")).isFalse();
        request.removeHeader("X-Store-No");
        assertThat(allowed("CASH")).isFalse();
        request.addHeader("X-Store-No", "S2");
        assertThat(allowed("CASH")).isFalse();
        request.removeHeader("X-Store-No");
        request.addHeader("X-Store-No", "S1");
        jdbc.update("update sys_api_resource set stale=1");
        assertThat(allowed("CASH")).isFalse();
        jdbc.update("update sys_api_resource set stale=0");
        assertThat(allowed("CASH")).isTrue();
        jdbc.update("update sys_function_point set deleted=1");
        assertThat(allowed("CASH")).isFalse();
        jdbc.update("update sys_function_point set deleted=0");
        jdbc.update("delete from sys_api_action_rule");
        assertThat(allowed("CASH")).isFalse();
        jdbc.execute("drop table sys_api_action_rule");
        assertThat(allowed("CASH")).isFalse();
    }
}
