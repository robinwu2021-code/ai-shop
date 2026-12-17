package ai.neargo.shop.gateway.biz;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** TDD-pocket接口路径对齐 AC1–AC4：新路径改写成现有端点，编号从查询串 / body / 作用域头取。 */
class NoIdPathAliasFilterTest {
    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final NoIdPathAliasFilter FILTER = new NoIdPathAliasFilter(NoIdPathAliasFilter.load(
            new ByteArrayInputStream(("# 注释\n"
                    + "GET\t/biz/member\t/biz/members/{memberNo}\n"
                    + "POST\t/biz/member-tag/merge\t/biz/member-tags/{tagNo}/merge\n"
                    + "GET\t/biz/store/context\t/biz/stores/{storeNo}/context\n"
                    + "POST\t/biz/entity/profile-draft\t/biz/entities/{entityNo}/profile-draft\n"
                    + "POST\t/biz/store-order/terminal-payment/get\t/biz/store-orders/{storeOrderNo}/terminal-payments/{attemptNo}\tGET\n"
                    + "POST\t/biz/store-order/invoice-data/update\t/biz/store-orders/{storeOrderNo}/invoice-data\tPUT\n")
                    .getBytes(StandardCharsets.UTF_8))), JSON);

    private record Passed(HttpServletRequest request, String body, int status) {}

    private static Passed run(MockHttpServletRequest req) throws Exception {
        var resp = new MockHttpServletResponse();
        var chain = new MockFilterChain();
        FILTER.doFilter(req, resp, chain);
        var next = (HttpServletRequest) chain.getRequest();
        String body = next == null ? null : new String(next.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return new Passed(next, body, resp.getStatus());
    }

    private static MockHttpServletRequest json(String method, String uri, String body) {
        var req = new MockHttpServletRequest(method, uri);
        req.setContentType("application/json");
        req.setContent(body.getBytes(StandardCharsets.UTF_8));
        return req;
    }

    @Test
    void get_takes_number_from_query() throws Exception {
        var req = new MockHttpServletRequest("GET", "/biz/member");
        req.setParameter("memberNo", "M001");
        var out = run(req);
        assertEquals("/biz/members/M001", out.request().getRequestURI());
        assertEquals("/biz/members/M001", out.request().getServletPath());
        assertEquals("/biz/member", out.request().getAttribute(NoIdPathAliasFilter.ORIGINAL_PATH));
    }

    @Test
    void write_takes_number_from_body_and_removes_it() throws Exception {
        var out = run(json("POST", "/biz/member-tag/merge", "{\"tagNo\":\"T9\",\"targetTagNo\":\"T1\"}"));
        assertEquals("/biz/member-tags/T9/merge", out.request().getRequestURI());
        assertEquals("{\"targetTagNo\":\"T1\"}", out.body());
        assertEquals(out.body().length(), out.request().getContentLength());
    }

    @Test
    void scope_numbers_fall_back_to_headers() throws Exception {
        var get = new MockHttpServletRequest("GET", "/biz/store/context");
        get.addHeader("X-Store-No", "S1");
        assertEquals("/biz/stores/S1/context", run(get).request().getRequestURI());

        var post = json("POST", "/biz/entity/profile-draft", "{\"name\":\"n\"}");
        post.addHeader("X-Entity-No", "E1");
        var out = run(post);
        assertEquals("/biz/entities/E1/profile-draft", out.request().getRequestURI());
        assertEquals("{\"name\":\"n\"}", out.body(), "body 没动就原样往下传");
    }

    @Test
    void passed_number_wins_over_header() throws Exception {
        var get = new MockHttpServletRequest("GET", "/biz/store/context");
        get.addHeader("X-Store-No", "S1");
        get.setParameter("storeNo", "S2");
        assertEquals("/biz/stores/S2/context", run(get).request().getRequestURI());
    }

    @Test
    void missing_or_malformed_number_is_400() throws Exception {
        assertEquals(400, run(new MockHttpServletRequest("GET", "/biz/member")).status());
        var traversal = new MockHttpServletRequest("GET", "/biz/member");
        traversal.setParameter("memberNo", "../orders");
        var out = run(traversal);
        assertEquals(400, out.status());
        assertNull(out.request(), "不往下传");
        assertEquals(400, run(json("POST", "/biz/member-tag/merge", "{\"tagNo\":{\"x\":1}}")).status());
        assertEquals(400, run(json("POST", "/biz/member-tag/merge", "{bad")).status());
    }

    /** 22 号 D4「一律 POST」：查询类 POST 改写成 GET，剩下的 body 字段变查询参数，不缓存；写操作连方法一起改 */
    @Test
    void post_query_is_rewritten_to_get_with_leftover_fields_as_parameters() throws Exception {
        var req = json("POST", "/biz/store-order/terminal-payment/get",
                "{\"storeOrderNo\":\"OS261214000001\",\"attemptNo\":\"TPA261214000001\",\"refresh\":true}");
        var resp = new MockHttpServletResponse();
        var chain = new MockFilterChain();
        FILTER.doFilter(req, resp, chain);
        var next = (HttpServletRequest) chain.getRequest();
        assertEquals("GET", next.getMethod());
        assertEquals("/biz/store-orders/OS261214000001/terminal-payments/TPA261214000001", next.getRequestURI());
        assertEquals("true", next.getParameter("refresh"));
        assertEquals(0, next.getInputStream().readAllBytes().length);
        assertEquals("no-store", resp.getHeader("Cache-Control"));
        // 网关范围判定从请求属性取 body 顶层字段（删编号之前），不再读 body
        assertEquals("OS261214000001", ((java.util.Map<?, ?>) next.getAttribute(NoIdPathAliasFilter.BODY_FIELDS)).get("storeOrderNo"));

        var put = run(json("POST", "/biz/store-order/invoice-data/update", "{\"storeOrderNo\":\"OS1\",\"buyerTaxId\":\"12345678\"}"));
        assertEquals("PUT", put.request().getMethod());
        assertEquals("/biz/store-orders/OS1/invoice-data", put.request().getRequestURI());
        assertEquals("{\"buyerTaxId\":\"12345678\"}", put.body());
        assertEquals(400, run(json("POST", "/biz/store-order/terminal-payment/get", "{\"storeOrderNo\":\"OS1\"}")).status());
    }

    @Test
    void other_paths_and_methods_pass_through() throws Exception {
        var req = new MockHttpServletRequest("POST", "/biz/member");
        assertEquals("/biz/member", run(req).request().getRequestURI());
        assertEquals("/biz/members/M1",
                run(new MockHttpServletRequest("GET", "/biz/members/M1")).request().getRequestURI());
    }

    @Test
    void shipped_table_loads_and_rejects_duplicates() throws Exception {
        List<NoIdPathAliasFilter.Alias> rows;
        try (var in = new ClassPathResource(NoIdPathAliasConfiguration.TABLE).getInputStream()) {
            rows = NoIdPathAliasFilter.load(in);
        }
        // 下限只防表被截断：已有真处理器的行会陆续删掉（n_base 路径清扫，TDD-n_base四域落地 §6；
        // 美业 11 行，TDD-美业接口路径不放编号），见下一个测试
        assertTrue(rows.size() >= 70, "pocket 要换路径的接口都在表里：" + rows.size());
        assertEquals(rows.size(), new NoIdPathAliasFilter(rows, JSON).aliases().size());
        assertThrows(IllegalStateException.class, () -> new NoIdPathAliasFilter(List.of(rows.get(0), rows.get(0)), JSON));
    }

    /**
     * 每条模板都落在真实端点上。对照全量端点清单（由代码扫描生成，含行业插件与发票、商城），
     * 不用本进程的 HandlerMapping：插件和独立部署的控制器不在这个测试容器里。
     */
    @Test
    void every_alias_lands_on_a_real_endpoint() throws Exception {
        var catalog = java.nio.file.Path.of("../../docs/technical/交易开发清单/60-API到数据库/endpoints.tsv");
        java.util.Set<String> endpoints = new java.util.HashSet<>();
        for (String line : java.nio.file.Files.readAllLines(catalog)) {
            String[] c = line.split("\t");
            if (c.length > 2) endpoints.add(c[1] + " " + c[2].replaceAll("\\{[^}]+}", "{}"));
        }
        List<String> missing = new java.util.ArrayList<>();
        // 新路径本身已有真处理器的行不准留：过滤器排在前面，会把请求改写到（可能已删的）旧路径上
        List<String> shadowing = new java.util.ArrayList<>();
        try (var in = new ClassPathResource(NoIdPathAliasConfiguration.TABLE).getInputStream()) {
            for (var a : NoIdPathAliasFilter.load(in)) {
                String key = a.targetMethod() + " " + a.template().replaceAll("\\{[^}]+}", "{}");
                if (!endpoints.contains(key)) missing.add(key);
                if (endpoints.contains(a.method() + " " + a.path())) shadowing.add(a.method() + " " + a.path());
            }
        }
        assertEquals(List.of(), missing);
        assertEquals(List.of(), shadowing);
    }
}
