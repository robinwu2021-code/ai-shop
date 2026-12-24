package ai.neargo.shop.gateway;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.gateway.biz.ApiActionGuard;
import ai.neargo.shop.gateway.core.end.GatewayEndRuntimes;
import ai.neargo.shop.gateway.iam.resource.JdbcResourceStore;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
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
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BizP0PolicyTest {
    private final MockHttpServletRequest request = new MockHttpServletRequest();
    private JdbcTemplate jdbc;
    private ApiActionGuard guard;
    private List<String> baseline;

    @BeforeEach
    void setup() throws Exception {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:p0rules;MODE=MySQL;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("DROP ALL OBJECTS");
        String schema = Files.readString(Path.of("src/test/resources/schema-test.sql"));
        for (String table : List.of("sys_api_resource", "sys_function", "sys_function_point")) {
            int start = schema.indexOf("CREATE TABLE IF NOT EXISTS " + table + "\n");
            jdbc.execute(schema.substring(start, schema.indexOf(");", start) + 1));
        }
        var migrations = new ResourceDatabasePopulator(new ClassPathResource("db/migration/V762__api_action_rule.sql"),
                new ClassPathResource("db/migration/V763__biz_action_p0.sql"),
                new ClassPathResource("db/migration/V764__member_snapshot_all.sql"),
                new ClassPathResource("db/migration/V765__register_products.sql"),
                new ClassPathResource("db/migration/V766__own_shift_cash.sql"),
                new ClassPathResource("db/migration/V767__register_handler.sql"),
                new ClassPathResource("db/migration/V768__work_inboxes.sql"),
                new ClassPathResource("db/migration/V769__pos_hold_actions.sql"),
                new ClassPathResource("db/migration/V770__role_catalog_api.sql"),
                new ClassPathResource("db/migration/V778__cash_shift_actions.sql"),
                new ClassPathResource("db/migration/V781__delivery_task_actions.sql"));
        migrations.execute(ds);
        migrations.execute(ds);
        guard = new ApiActionGuard(new JdbcResourceStore(ds, mock(GatewayEndRuntimes.class)), List.of());
        baseline = new ClassPathResource("gateway/biz-p0-legacy.tsv")
                .getContentAsString(StandardCharsets.UTF_8).lines().toList();
        request.addHeader("X-Store-No", "S");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @Test
    void memberSnapshotNeedsBothPermissions() throws Exception {
        map(baseline.stream().filter(l -> l.startsWith("GET\t/biz/store/snapshots/members\t"))
                .findFirst().orElseThrow().split("\t"));
        assertThat(check(Set.of("biz:order:create"))).isFalse();
        assertThat(check(Set.of("biz:customer"))).isFalse();
        assertThat(check(Set.of("biz:order:create", "biz:customer"))).isTrue();
        assertThat(guard.mismatches()).isZero();
    }

    @AfterEach
    void clear() {
        BizContext.clear();
        RequestContextHolder.resetRequestAttributes();
    }

    public record Legacy(Set<String> codes) {
        public boolean memberOfSelectedStore(String store) { return "S".equals(store); }
        public boolean canBiz(String code) { return codes.contains("*") || codes.contains(code); }
        public boolean canAnyBiz(String... codes) { return Arrays.stream(codes).anyMatch(this::canBiz); }
    }

    private Method map(String[] row) throws Exception {
        request.setMethod(row[0]);
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, row[1]);
        String[] target = row[2].split("#");
        Class<?> type = Class.forName(target[0]);
        Method method = Arrays.stream(type.getDeclaredMethods())
                .filter(m -> m.getName().equals(target[1]) && m.isAnnotationPresent(PreAuthorize.class))
                .findFirst().orElseThrow();
        var handler = mock(HandlerMethod.class);
        when(handler.getMethod()).thenReturn(method);
        org.mockito.Mockito.doReturn(type).when(handler).getBeanType();
        request.setAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE, handler);
        return method;
    }

    private boolean check(Set<String> grants) {
        BizContext.set(new BizContext("E", Set.of(), Set.of(), Set.of("S"), "S", false,
                Map.of(), Map.of("S", grants)));
        try {
            return guard.check();
        } catch (BizException denied) {
            assertThat(denied.getMessage()).isEqualTo("BIZ_ROLE_FORBIDDEN");
            return false;
        }
    }

    @Test
    void compareEveryRouteWithFrozenSpel() throws Exception {
        assertThat(baseline).hasSize(105);
        assertThat(jdbc.queryForObject("select count(*) from sys_api_action_rule", Integer.class)).isEqualTo(118);
        int cases = 0;
        for (String line : baseline) {
            var row = line.split("\t");
            String target = map(row).getAnnotation(PreAuthorize.class).value();
            assertThat(target).isEqualTo(row[3].contains("memberOfSelectedStore")
                    ? "@perm.memberOfSelectedStore(#store) and @apiActionGuard.check()" : "@apiActionGuard.check()");
            var old = new SpelExpressionParser().parseExpression(row[3]);
            var codes = java.util.regex.Pattern.compile("'([^']+)'").matcher(row[3]).results()
                    .map(m -> m.group(1)).toList();
            var inputs = new java.util.ArrayList<Set<String>>();
            inputs.add(Set.of());
            inputs.add(Set.of("*"));
            inputs.add(Set.of("unrelated"));
            codes.forEach(code -> inputs.add(Set.of(code)));
            if (codes.size() > 1) inputs.add(Set.copyOf(codes));
            for (var grants : inputs) {
                var context = new StandardEvaluationContext();
                context.setVariable("store", "S");
                context.setBeanResolver((ignored, name) -> new Legacy(grants));
                assertThat(check(grants)).as("%s %s", line, grants).isEqualTo(old.getValue(context, Boolean.class));
                cases++;
            }
        }
        assertThat(cases).isEqualTo(428);
        assertThat(guard.mismatches()).isZero();
    }

    @Test
    void disabledAndChangedRulesAndWrongStoreDoNotGrantAccess() throws Exception {
        map(baseline.stream().filter(l -> l.startsWith("GET\t/biz/payment/offline-records\t"))
                .findFirst().orElseThrow().split("\t"));
        var view = Set.of("mch:pay:order:view");
        assertThat(check(view)).isTrue();
        String change = "update sys_api_action_rule set perm_code=? where resource_id in "
                + "(select id from sys_api_resource where method='GET' and pattern='/biz/payment/offline-records')";
        assertThat(jdbc.update(change, "biz:order:create")).isOne();
        assertThat(check(view)).isFalse();
        assertThat(check(Set.of("biz:order:create"))).isFalse();
        assertThat(guard.mismatches()).isEqualTo(2);
        jdbc.update(change, "mch:pay:order:view");
        request.removeHeader("X-Store-No");
        request.addHeader("X-Store-No", "OTHER");
        assertThat(check(view)).isFalse();
        request.removeHeader("X-Store-No");
        assertThat(check(view)).isTrue();
        jdbc.update("update sys_api_action_rule set status='DISABLED'");
        assertThat(check(Set.of("*"))).isFalse();
    }
}
