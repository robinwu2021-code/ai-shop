package ai.neargo.shop.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.gateway.core.end.Access;
import ai.neargo.shop.gateway.core.resource.ApiResource;
import ai.neargo.shop.gateway.core.resource.PermRuleParser;
import ai.neargo.shop.gateway.core.resource.ResourceIndex;
import ai.neargo.shop.gateway.core.resource.ResourceIndexes;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * B 端的资源索引与入库（TDD-网关层与统一权限-开发计划 D3）。
 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("网关 · B 端资源索引")
class BizResourceIndexTest {

    @Autowired
    ResourceIndexes indexes;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ai.neargo.shop.gateway.iam.resource.ApiResourceAdmin admin;
    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mapping;

    @Autowired
    ai.neargo.shop.gateway.iam.resource.JdbcResourceStore store;

    @Test
    void scannedP0MethodsRetainDatabaseRules() throws java.io.IOException {
        var index = indexes.of(List.of("/biz"));
        var registered = new TreeSet<String>();
        mapping.getHandlerMethods().forEach((info, handler) -> {
            var guard = handler.getMethodAnnotation(org.springframework.security.access.prepost.PreAuthorize.class);
            if (guard == null || !guard.value().contains("@apiActionGuard.check()")) return;
            for (var path : info.getPatternValues()) {
                for (var verb : info.getMethodsCondition().getMethods()) {
                    var resource = index.all().stream().filter(r -> r.method().equals(verb.name())
                            && path.equals(r.pattern())).findFirst().orElseThrow();
                    var key = verb.name() + " " + path;
                    assertThat(resource.access()).as(key).isEqualTo(guard.value().contains("memberOfSelectedStore")
                            ? Access.DEFER : Access.POINT);
                    var rule = store.fixedPermission(verb.name(), path, resource.handler());
                    var old = ai.neargo.shop.gateway.core.resource.BizLegacyPolicy.find(verb.name(), path, resource.handler());
                    assertThat(rule).as(key).isPresent();
                    assertThat(rule.get().kind()).as(key).isEqualTo(old.orElseThrow().kind());
                    assertThat(rule.get().codes()).as(key).containsExactlyInAnyOrderElementsOf(old.get().codes());
                    registered.add(key);
                }
            }
        });
        var expected = new org.springframework.core.io.ClassPathResource("gateway/biz-p0-legacy.tsv")
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8).lines()
                .map(line -> line.split("\t")).map(row -> row[0] + " " + row[1])
                .collect(java.util.stream.Collectors.toSet());
        // test 配置关闭库存服务和支付事件流。其余路由缺失、增加或降级都应失败。
        expected.remove("GET /biz/order/{subOrderNo}/inventory-trace");
        expected.remove("GET /biz/payment/events");
        assertThat(expected).hasSize(103);
        assertThat(registered).containsExactlyInAnyOrderElementsOf(expected);
    }

    @Test
    @DisplayName("★★★ 索引是全的；留给方法判的只有「是不是商家」那两种写法")
    void indexCoversEveryBizEndpoint() {
        ResourceIndex biz = indexes.of(List.of("/biz"));
        Set<String> registered = new TreeSet<>();
        mapping.getHandlerMethods().keySet().stream()
                .filter(info -> info.getPathPatternsCondition() != null)
                .forEach(info -> info.getPathPatternsCondition().getPatternValues().stream()
                        .filter(p -> p.startsWith("/biz/"))
                        .forEach(p -> {
                            var verbs = info.getMethodsCondition().getMethods();
                            if (verbs.isEmpty()) {
                                registered.add("* " + p);
                            }
                            verbs.forEach(verb -> registered.add(verb.name() + " " + p));
                        }));
        assertThat(biz.all().stream().map(r -> r.method() + " " + r.pattern()).toList())
                .containsExactlyInAnyOrderElementsOf(registered);

        long point = biz.all().stream().filter(r -> r.access() == Access.POINT).count();
        long defer = biz.all().stream().filter(r -> r.access() == Access.DEFER).count();
        long login = biz.all().stream().filter(r -> r.access() == Access.LOGIN).count();
        System.out.println("B 端资源清点：共 " + biz.all().size() + "，需功能点 " + point + "，留给方法判 " + defer
                + "，只需登录 " + login);
        assertThat(point).as("B 端大多数入口带按门店判的权限码").isGreaterThan(biz.all().size() * 2L / 3);

        // 开放应用授权：单个权限码（原用结算单，随内嵌支付下线）
        ApiResource grants = biz.locate("GET", "/biz/payment/app-grant").orElseThrow();
        assertThat(grants.access()).isEqualTo(Access.POINT);
        assertThat(grants.rule().codes()).hasSize(1);
    }

    @Test
    @DisplayName("★★ 运营端的写法与 B 端的写法互不相认：认错一个就会拿错的权限体系去判")
    void parserKeepsTheTwoEndsApart() {
        assertThat(PermRuleParser.parse("@perm.canBiz('biz:order')", PermRuleParser.OPS_METHODS)).isEmpty();
        assertThat(PermRuleParser.parse("@perm.can('order:read')", PermRuleParser.BIZ_METHODS)).isEmpty();
        assertThat(PermRuleParser.parse("@perm.merchantAccount()", PermRuleParser.BIZ_METHODS)).isEmpty();
        assertThat(PermRuleParser.parse("@managementAccess.authenticated()", PermRuleParser.BIZ_METHODS)).isEmpty();
        // 这两种写法不是权限式，另由 bizLoginOnly 认；只认整条表达式，不认组合
        assertThat(PermRuleParser.bizLoginOnly("@perm.merchantAccount()")).isTrue();
        assertThat(PermRuleParser.bizLoginOnly(" @managementAccess.authenticated( ) ")).isTrue();
        assertThat(PermRuleParser.bizLoginOnly("@perm.merchantAccount() and @perm.canBiz('a')")).isFalse();
        assertThat(PermRuleParser.bizLoginOnly("@perm.memberOfSelectedStore(#storeNo)")).isFalse();
        assertThat(PermRuleParser.bizLoginOnly("isAuthenticated()")).isFalse();
        assertThat(PermRuleParser.bizLoginOnly(null)).isFalse();

        var any = PermRuleParser.parse("@perm.canAnyBiz('a','b','c')", PermRuleParser.BIZ_METHODS).orElseThrow();
        assertThat(any.codes()).containsExactly("a", "b", "c");
        assertThat(any.test(Set.of("b")::contains)).isTrue();
        assertThat(any.test(Set.of("x")::contains)).isFalse();

        var mixed = PermRuleParser.parse("@perm.canBiz('a') and (@perm.canBiz('b') or @perm.canBiz('c'))",
                PermRuleParser.BIZ_METHODS).orElseThrow();
        assertThat(mixed.test(Set.of("a", "c")::contains)).isTrue();
        assertThat(mixed.test(Set.of("b", "c")::contains)).isFalse();
    }

    @Test
    @DisplayName("★★★ 只问「是不是商家」的入口归为只要求登录，带着依据入库，且仍可停用")
    void merchantOnlyEndpointsAreLoginWithBasis() {
        // 前提由 CrossRealmRejectionTest 守着：B 端的链只收商家令牌，登录了就一定是商家
        ResourceIndex biz = indexes.of(List.of("/biz"));
        List<ApiResource> merchantOnly = biz.all().stream()
                .filter(r -> r.access() == Access.LOGIN && r.basis() != null).toList();
        assertThat(merchantOnly).isNotEmpty().allSatisfy(r -> {
            assertThat(PermRuleParser.bizLoginOnly(r.basis())).isTrue();
            assertThat(r.rule()).isNull();
        });
        List<ApiResource> deferred = biz.all().stream().filter(r -> r.access() == Access.DEFER).toList();
        System.out.println("B 端只问商家身份 " + merchantOnly.size() + "，仍留给方法判 " + deferred.size() + "："
                + deferred.stream().map(r -> r.method() + " " + r.pattern()).sorted().toList());
        assertThat(deferred).extracting(ApiResource::pattern).containsExactlyInAnyOrder(
                "/biz/auth/manager-grants",
                "/biz/auth/manager-grants/offline",
                "/biz/chain/overview",
                "/biz/chain/peer",
                "/biz/payment/offline-records",
                "/biz/register/products",
                // 限量与临时停售：员工都能看，能不能改由方法按门店权限判（TDD-限量与临时停售）
                "/biz/sale-restriction/limit/cancel",
                "/biz/sale-restriction/limit/update",
                "/biz/sale-restriction/list",
                "/biz/sale-restriction/pause/cancel",
                "/biz/sale-restriction/pause/update",
                "/biz/sku-identity/lookup",
                "/biz/store/snapshots/beauty-products",
                "/biz/store/snapshots/beauty-services",
                "/biz/store/snapshots/dine-menu",
                "/biz/store/snapshots/members",
                "/biz/store/staff-roster");

        assertThat(jdbc.queryForObject("select count(*) from sys_api_resource where end_code='biz' and stale=0"
                + " and access='LOGIN' and rule_text is not null", Integer.class)).isEqualTo(merchantOnly.size());
        // 页面上：带依据的行可以停用；B 端真正不带注解的行（登录、验证码）仍然锁着
        var rows = new java.util.ArrayList<ai.neargo.shop.gateway.iam.resource.ApiResourceAdmin.ApiResourceVO>();
        for (long page = 1; rows.size() < biz.all().size() && page <= 20; page++) {
            rows.addAll(admin.page("biz", null, null, null, page, 200).records());
        }
        assertThat(rows).filteredOn(r -> "LOGIN".equals(r.access()) && r.ruleText() != null)
                .hasSize(merchantOnly.size()).noneMatch(r -> r.locked());
        assertThat(rows).filteredOn(r -> "LOGIN".equals(r.access()) && r.ruleText() == null)
                .isNotEmpty().allMatch(r -> r.locked());
        // 运营端与 C 端不受这条规则影响
        assertThat(indexes.of(List.of("/ops")).all()).noneMatch(r -> r.basis() != null);
    }

    @Test
    @DisplayName("★★ 启动同步：库里 biz 的行与索引条数一致，运营端的行不受影响")
    void bizRowsAreSynced() {
        ResourceIndex biz = indexes.of(List.of("/biz"));
        assertThat(jdbc.queryForObject("select count(*) from sys_api_resource where end_code='biz' and stale=0"
                + " and source='SCAN'", Integer.class)).isEqualTo(biz.all().size());
        assertThat(jdbc.queryForObject("select count(*) from sys_api_resource where end_code='ops' and stale=1",
                Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from sys_api_resource_point p join sys_api_resource r"
                + " on r.id = p.resource_id where r.end_code='biz'", Integer.class)).isPositive();
    }
}
