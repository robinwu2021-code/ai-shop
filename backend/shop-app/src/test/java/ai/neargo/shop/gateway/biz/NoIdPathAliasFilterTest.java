package ai.neargo.shop.gateway.biz;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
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
import tools.jackson.databind.json.JsonMapper;

/**
 * TDD-pocket接口路径对齐 AC1–AC4：新路径改写成现有端点，编号从查询串 / body / 作用域头取。
 * 一个编号只认一处、两处不一致就拒绝：TDD-网关改写取参顺序。
 */
class NoIdPathAliasFilterTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final NoIdPathAliasFilter FILTER = new NoIdPathAliasFilter(NoIdPathAliasFilter.load(
            new ByteArrayInputStream(("# 注释\n"
                    + "GET\t/biz/member\t/biz/members/{memberNo}\n"
                    + "POST\t/biz/member-tag/merge\t/biz/member-tags/{tagNo}/merge\n"
                    + "GET\t/biz/store/context\t/biz/stores/{storeNo}/context\n"
                    + "POST\t/biz/entity/profile-draft\t/biz/entities/{entityNo}/profile-draft\n"
                    + "POST\t/biz/store-order/terminal-payment/get\t/biz/store-orders/{storeOrderNo}/terminal-payments/{attemptNo}\tGET\n"
                    + "POST\t/biz/store-order/invoice-data/update\t/biz/store-orders/{storeOrderNo}/invoice-data\tPUT\n"
                    + "POST\t/ops/merchant/plan/confirm\t/ops/merchants/{entityNo}/plans/{orderNo}/confirm\tPOST\tentityNo\n"
                    + "POST\t/biz/device/delete\t/biz/devices/{deviceNo}\tDELETE\n"
                    + "GET\t/mp/store\t/mp/store/{storeNo}\n"
                    + "POST\t/biz/auth/pos-pin/update\t/biz/auth/pos-pin\tPUT\n"
                    + "PUT\t/biz/inventory/count/lines\t/biz/inventory/counts/{countNo}/lines\n"
                    + "POST\t/biz/x/food/batch/cancel\t/biz/x/food/batches/{batchNo}:cancel\n"
                    + "POST\t/biz/x/food/report/get\t/biz/x/food/reports/{view}\tGET\n")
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

    /** 有的端点见到多余参数就拒绝：拼进路径的编号不再列在参数表里；按名字单取仍取得到，范围核对靠它 */
    @Test
    void number_in_path_is_not_listed_as_a_parameter_any_more() throws Exception {
        var req = new MockHttpServletRequest("GET", "/biz/store/context");
        req.setQueryString("storeNo=S2&page=1");
        req.setParameter("storeNo", "S2");
        req.setParameter("page", "1");
        var next = run(req).request();
        assertEquals("/biz/stores/S2/context", next.getRequestURI());
        assertEquals(java.util.Set.of("page"), next.getParameterMap().keySet());
        assertEquals(List.of("page"), java.util.Collections.list(next.getParameterNames()));
        assertEquals("page=1", next.getQueryString());
        assertEquals("S2", next.getParameterValues("storeNo")[0]);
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

    /** TDD-接口路径不带参数-全量 AC2：运营端、C 端同一套规则；作用域头只对 B 端有效 */
    /** 查询类 POST 的 body 里可以放列表（报表选多家店）：以前整个被丢掉，查出来的是没筛过的结果。 */
    @Test
    void post_query_passes_lists_of_plain_values_on() throws Exception {
        var out = run(json("POST", "/biz/x/food/report/get",
                "{\"view\":\"daily\",\"storeNos\":[\"S1\",\"S2\"],\"limit\":10}")).request();
        assertEquals("/biz/x/food/reports/daily", out.getRequestURI());
        assertEquals("S1,S2", out.getParameter("storeNos"));
        assertEquals(java.util.Set.of("storeNos", "limit"), out.getParameterMap().keySet());
        assertEquals("", run(json("POST", "/biz/x/food/report/get", "{\"view\":\"daily\",\"storeNos\":[]}"))
                .request().getParameter("storeNos"), "空列表也要传下去，由现有端点拒绝");
        // 逗号会让一个值变成两个；查询串里再给一份时不挑，都拒绝
        assertEquals(400, run(json("POST", "/biz/x/food/report/get",
                "{\"view\":\"daily\",\"storeNos\":[\"S1,S2\"]}")).status());
        var both = json("POST", "/biz/x/food/report/get", "{\"view\":\"daily\",\"storeNos\":[\"S1\"]}");
        both.setQueryString("storeNos=S2");
        assertEquals(400, run(both).status());
    }

    @Test
    void ops_and_mp_paths_are_rewritten_too_but_scope_headers_are_biz_only() throws Exception {
        var mp = new MockHttpServletRequest("GET", "/mp/store");
        mp.setParameter("storeNo", "S1");
        assertEquals("/mp/store/S1", run(mp).request().getRequestURI());
        var header = new MockHttpServletRequest("GET", "/mp/store");
        header.addHeader("X-Store-No", "S1");
        assertEquals(400, run(header).status());
        var ops = json("POST", "/ops/merchant/plan/confirm", "{\"entityNo\":\"E1\",\"orderNo\":\"P1\",\"note\":\"n\"}");
        assertEquals("/ops/merchants/E1/plans/P1/confirm", run(ops).request().getRequestURI());
    }

    /** AC4：现有请求体自己就有这个字段的（第 5 列），取到编号后不从 body 删 */
    @Test
    void fields_the_existing_body_declares_are_kept() throws Exception {
        var out = run(json("POST", "/ops/merchant/plan/confirm", "{\"entityNo\":\"E1\",\"orderNo\":\"P1\",\"note\":\"n\"}"));
        assertEquals("{\"entityNo\":\"E1\",\"note\":\"n\"}", out.body());
    }

    /** AC4：删编号要重写 body，其余字段逐字不变：小数不丢尾零、大数不变科学计数 */
    @Test
    void numbers_survive_the_body_rewrite() throws Exception {
        var out = run(json("POST", "/biz/member-tag/merge",
                "{\"tagNo\":\"T9\",\"price\":1.10,\"rate\":0.12345678901234567890,\"big\":12345678901234567890}"));
        assertEquals("{\"price\":1.10,\"rate\":0.12345678901234567890,\"big\":12345678901234567890}", out.body());
    }

    @Test
    void delete_becomes_post_and_verb_suffix_is_supported() throws Exception {
        var del = run(json("POST", "/biz/device/delete", "{\"deviceNo\":\"D1\"}"));
        assertEquals("DELETE", del.request().getMethod());
        assertEquals("/biz/devices/D1", del.request().getRequestURI());
        assertEquals("/biz/x/food/batches/B1:cancel",
                run(json("POST", "/biz/x/food/batch/cancel", "{\"batchNo\":\"B1\"}")).request().getRequestURI());
    }

    /** TDD-零售接口方法合规 AC1：现有端点没有路径参数、只是方法不合规的，一行只改方法，body 与查询串原样往下传 */
    @Test
    void a_row_without_parameters_only_changes_the_method() throws Exception {
        var req = json("POST", "/biz/auth/pos-pin/update", "{\"newPin\":\"1234\",\"price\":1.10}");
        req.setQueryString("trace=1");
        var out = run(req);
        assertEquals("PUT", out.request().getMethod());
        assertEquals("/biz/auth/pos-pin", out.request().getRequestURI());
        assertEquals("{\"newPin\":\"1234\",\"price\":1.10}", out.body());
        assertEquals("trace=1", out.request().getQueryString());
        assertEquals("POST", run(json("POST", "/biz/auth/pos-pin", "{}")).request().getMethod(), "原来的地址不受影响");
        // 不带参数又不改方法的行什么也没做，是写错了；不带参数的行也没有「保留字段」可言
        for (String row : new String[] {"POST\t/biz/a/update\t/biz/a\n", "POST\t/biz/a/update\t/biz/a\tPOST\n",
                "POST\t/biz/a/update\t/biz/a\tPUT\tx\n"}) {
            assertThrows(IllegalStateException.class, () -> NoIdPathAliasFilter.load(
                    new ByteArrayInputStream(row.getBytes(StandardCharsets.UTF_8))), row);
        }
    }

    /** 转发类端点把查询串与字节流原样带给下游：编号不残留，上传的流不被表单解析消费 */
    @Test
    void forwarded_query_drops_the_number_and_uploads_are_not_consumed() throws Exception {
        var get = new MockHttpServletRequest("GET", "/biz/member");
        get.setQueryString("memberNo=M1&page=2");
        get.setParameter("memberNo", "M1");
        assertEquals("page=2", run(get).request().getQueryString());

        var upload = new MockHttpServletRequest("POST", "/biz/device/delete") {
            @Override
            public String getParameter(String name) {
                throw new AssertionError("读表单参数会消费上传流");
            }
        };
        upload.setQueryString("deviceNo=D1");
        upload.setContentType("multipart/form-data; boundary=x");
        upload.setContent("raw".getBytes(StandardCharsets.UTF_8));
        var out = run(upload);
        assertEquals("/biz/devices/D1", out.request().getRequestURI());
        assertNull(out.request().getQueryString());
        assertEquals("raw", out.body());

        var query = run(json("POST", "/biz/store-order/terminal-payment/get",
                "{\"storeOrderNo\":\"OS1\",\"attemptNo\":\"T1\",\"note\":\"a b\"}"));
        assertEquals("note=a+b", query.request().getQueryString());
    }

    @Test
    void other_paths_and_methods_pass_through() throws Exception {
        var req = new MockHttpServletRequest("POST", "/biz/member");
        assertEquals("/biz/member", run(req).request().getRequestURI());
        assertEquals("/biz/members/M1",
                run(new MockHttpServletRequest("GET", "/biz/members/M1")).request().getRequestURI());
        // 不在表里的路径不经过改写：两处同名不一致也原样放行，取参规则管不到它
        var untouched = json("POST", "/biz/member", "{\"memberNo\":\"M2\"}");
        untouched.setQueryString("memberNo=M1");
        var out = run(untouched);
        assertEquals("/biz/member", out.request().getRequestURI());
        assertEquals("memberNo=M1", out.request().getQueryString());
        assertEquals("{\"memberNo\":\"M2\"}", out.body());
        assertNull(out.request().getAttribute(NoIdPathAliasFilter.BODY_FIELDS));
    }

    /** TDD-网关改写取参顺序 AC1、AC3：查询的编号只认查询串，放在请求体里的不认，也不退到请求头 */
    @Test
    void query_takes_the_number_only_from_the_query_string() throws Exception {
        var get = new MockHttpServletRequest("GET", "/biz/member");
        get.setQueryString("memberNo=M1");
        assertEquals("/biz/members/M1", run(get).request().getRequestURI());

        var inBody = run(json("GET", "/biz/member", "{\"memberNo\":\"M1\"}"));
        assertEquals(400, inBody.status());
        assertNull(inBody.request(), "不往下传");

        var misplaced = json("GET", "/biz/store/context", "{\"storeNo\":\"S2\"}");
        misplaced.addHeader("X-Store-No", "S1");
        assertEquals(400, run(misplaced).status(), "放错位置不退到请求头：否则路径是 S1、请求体里还留着 S2");

        var both = json("GET", "/biz/member", "{\"memberNo\":\"M1\"}");
        both.setQueryString("memberNo=M1");
        assertEquals("/biz/members/M1", run(both).request().getRequestURI());
    }

    /** AC2、AC3：请求体是 JSON 对象的写操作，编号只认请求体；只放在查询串的不认 */
    @Test
    void write_with_a_json_object_body_takes_the_number_only_from_the_body() throws Exception {
        var inQuery = json("POST", "/biz/member-tag/merge", "{\"targetTagNo\":\"T1\"}");
        inQuery.setQueryString("tagNo=T9");
        var rejected = run(inQuery);
        assertEquals(400, rejected.status());
        assertNull(rejected.request(), "不往下传");

        var misplaced = json("POST", "/biz/entity/profile-draft", "{\"name\":\"n\"}");
        misplaced.setQueryString("entityNo=E2");
        misplaced.addHeader("X-Entity-No", "E1");
        assertEquals(400, run(misplaced).status(), "放错位置不退到请求头");

        // 两处都带、值相同：认请求体的，照规矩从请求体删掉，查询串里那份也不往下传
        var both = json("POST", "/biz/member-tag/merge", "{\"tagNo\":\"T9\",\"targetTagNo\":\"T1\"}");
        both.setQueryString("tagNo=T9&trace=1");
        var out = run(both);
        assertEquals("/biz/member-tags/T9/merge", out.request().getRequestURI());
        assertEquals("{\"targetTagNo\":\"T1\"}", out.body());
        assertEquals("trace=1", out.request().getQueryString());
    }

    /** AC4：同名参数两处都有、值不同，直接拒绝 —— 编号、请求体保留的编号、普通参数都一样 */
    @Test
    void same_name_with_different_values_in_two_places_is_rejected() throws Exception {
        // 评审 A9 的原样：改前路径用 OS1，请求体带着 OS2 往下传
        var write = json("POST", "/biz/store-order/invoice-data/update", "{\"storeOrderNo\":\"OS2\",\"buyerTaxId\":\"12345678\"}");
        write.setQueryString("storeOrderNo=OS1");
        var rejected = run(write);
        assertEquals(400, rejected.status());
        assertNull(rejected.request(), "不往下传");

        var get = json("GET", "/biz/member", "{\"memberNo\":\"M2\"}");
        get.setQueryString("memberNo=M1");
        assertEquals(400, run(get).status());

        var kept = json("POST", "/ops/merchant/plan/confirm", "{\"entityNo\":\"E1\",\"orderNo\":\"P1\"}");
        kept.setQueryString("entityNo=E2");
        assertEquals(400, run(kept).status());

        // 不是编号的参数也一样：改前查询类 POST 用查询串的 false，请求体的 true 丢掉
        String body = "{\"storeOrderNo\":\"OS1\",\"attemptNo\":\"T1\",\"refresh\":true}";
        var plain = json("POST", "/biz/store-order/terminal-payment/get", body);
        plain.setQueryString("refresh=false");
        assertEquals(400, run(plain).status());
        var same = json("POST", "/biz/store-order/terminal-payment/get", body);
        same.setQueryString("refresh=true");
        var out = run(same);
        assertEquals("/biz/store-orders/OS1/terminal-payments/T1", out.request().getRequestURI());
        assertEquals("refresh=true", out.request().getQueryString(), "值相同只留一份");

        // 查询串里同一个编号给了两个不同的值
        var twice = new MockHttpServletRequest("GET", "/biz/member");
        twice.setQueryString("memberNo=M1&memberNo=M2");
        assertEquals(400, run(twice).status());
        var repeated = new MockHttpServletRequest("GET", "/biz/member");
        repeated.setQueryString("memberNo=M1&memberNo=M1");
        assertEquals("/biz/members/M1", run(repeated).request().getRequestURI());
    }

    /** AC5：请求体放不下编号的写操作（数组、原始字节、空、表单）照旧认查询串，表单再认表单栏位 —— 三端有 5 处在用 */
    @Test
    void write_whose_body_cannot_hold_the_number_still_takes_it_from_the_query_string() throws Exception {
        var array = json("PUT", "/biz/inventory/count/lines", "[{\"itemId\":\"A\",\"countedQty\":1}]");
        array.setQueryString("countNo=C1");
        var lines = run(array);
        assertEquals("/biz/inventory/counts/C1/lines", lines.request().getRequestURI());
        assertEquals("[{\"itemId\":\"A\",\"countedQty\":1}]", lines.body());
        assertNull(lines.request().getQueryString());

        var bytes = new MockHttpServletRequest("POST", "/biz/device/delete");
        bytes.setQueryString("deviceNo=D1&assetKey=K1");
        bytes.setContentType("image/jpeg");
        bytes.setContent(new byte[] {(byte) 0xff, (byte) 0xd8, (byte) 0xff});
        var image = run(bytes);
        assertEquals("/biz/devices/D1", image.request().getRequestURI());
        assertEquals("assetKey=K1", image.request().getQueryString());
        assertEquals(3, image.request().getContentLength());

        var empty = json("POST", "/biz/device/delete", "");
        empty.setQueryString("deviceNo=D1");
        assertEquals("/biz/devices/D1", run(empty).request().getRequestURI());

        var form = new MockHttpServletRequest("POST", "/biz/device/delete");
        form.setContentType("multipart/form-data; boundary=x");
        form.setParameter("deviceNo", "D1");
        assertEquals("/biz/devices/D1", run(form).request().getRequestURI());
    }

    /**
     * 餐饮有两种顾客退菜单：扫码退菜（MpBusinessReturnController）与会员售后（MpDiningReturnController）。
     * 扫码退菜的查看、撤销原样放行；会员售后的撤销走 after-sale，改写后不带请求体也不带参数（旧接口带了就拒绝）。
     */
    @Test
    void the_two_dining_return_cancels_do_not_share_an_address() throws Exception {
        var shipped = new NoIdPathAliasConfiguration().noIdPathAliasFilter(JSON);
        for (String action : List.of("get", "cancel")) {
            var scan = json("POST", "/mp/x/food/return/" + action, "{\"sessionNo\":\"SES1\",\"returnNo\":\"R1\"}");
            var chain = new MockFilterChain();
            shipped.doFilter(scan, new MockHttpServletResponse(), chain);
            assertSame(scan, chain.getRequest());
        }

        var cancel = new MockHttpServletRequest("POST", "/mp/x/food/after-sale/cancel");
        cancel.setQueryString("returnNo=R1");
        cancel.setParameter("returnNo", "R1");
        var chain = new MockFilterChain();
        shipped.doFilter(cancel, new MockHttpServletResponse(), chain);
        var out = (HttpServletRequest) chain.getRequest();
        assertEquals("/mp/x/food/returns/R1:cancel", out.getRequestURI());
        assertTrue(out.getParameterMap().isEmpty());
        assertEquals(0, out.getInputStream().readAllBytes().length);

        // 原来的地址不在表里，照旧直达
        var direct = new MockHttpServletRequest("POST", "/mp/x/food/returns/R1:cancel");
        var straight = new MockFilterChain();
        shipped.doFilter(direct, new MockHttpServletResponse(), straight);
        assertSame(direct, straight.getRequest());
    }

    @Test
    void shipped_table_loads_and_rejects_duplicates() throws Exception {
        List<NoIdPathAliasFilter.Alias> rows;
        try (var in = new ClassPathResource(NoIdPathAliasConfiguration.TABLE).getInputStream()) {
            rows = NoIdPathAliasFilter.load(in);
        }
        // 下限只防表被截断；控制器改成正式新路径的模块会删掉自己的行，删时一并调低
        assertTrue(rows.size() >= 800, "pocket 要换路径的接口都在表里：" + rows.size());
        assertEquals(rows.size(), new NoIdPathAliasFilter(rows, JSON).aliases().size());
        assertThrows(IllegalStateException.class, () -> new NoIdPathAliasFilter(List.of(rows.get(0), rows.get(0)), JSON));
    }

    /**
     * 每条模板都落在真实端点上。对照全量端点清单（由代码扫描生成，含行业插件与发票、商城），
     * 不用本进程的 HandlerMapping：插件和独立部署的控制器不在这个测试容器里。
     */
    @Test
    void every_alias_lands_on_a_real_endpoint() throws Exception {
        java.util.Set<String> endpoints = endpoints();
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

    /**
     * 餐饮的接口一律 POST 加固定地址（TDD-餐饮接口网址收口 AC1、AC2）：商家端每个带编号的、或不是 POST 的旧地址，
     * 对照表里都要有一行；写了新地址的，新地址要么在别名表里指回这个旧地址，要么控制器自己就有。
     */
    @Test
    void every_dining_path_has_a_fixed_post_address() throws Exception {
        java.util.Set<String> endpoints = endpoints();
        java.util.Map<String, String> aliases = new java.util.HashMap<>();
        try (var in = new ClassPathResource(NoIdPathAliasConfiguration.TABLE).getInputStream()) {
            for (var a : NoIdPathAliasFilter.load(in))
                aliases.put(a.method() + " " + a.path(),
                        a.targetMethod() + " " + a.template().replaceAll("\\{[^}]+}", "{}"));
        }
        java.util.Map<String, String> table = new java.util.LinkedHashMap<>();
        for (String line : java.nio.file.Files.readAllLines(
                java.nio.file.Path.of("../../docs/technical/餐饮-接口网址对照.md"))) {
            var row = java.util.regex.Pattern.compile("^\\| `(\\w+) (/biz/x/food/[^`]+)` \\| "
                            + "(?:`(/biz/x/food/[^`]+)`|([^|]+)) \\|")
                    .matcher(line);
            if (row.find()) table.put(row.group(1) + " " + row.group(2).replaceAll("\\{[^}]+}", "{}"),
                    row.group(3) == null ? "" : row.group(3));
        }
        var old = endpoints.stream()
                .filter(e -> e.contains(" /biz/x/food/") && (e.contains("{") || !e.startsWith("POST ")))
                .collect(java.util.stream.Collectors.toCollection(java.util.TreeSet::new));
        assertEquals(old, new java.util.TreeSet<>(table.keySet()));
        var wrong = new java.util.ArrayList<String>();
        table.forEach((from, to) -> {
            if (to.isEmpty()) return;
            String key = "POST " + to;
            if (!from.equals(aliases.get(key)) && !endpoints.contains(key)) wrong.add(from + " → " + to);
        });
        assertEquals(List.of(), wrong);
        // 语音与提醒的 4 个归另一个任务，这里只列不改
        assertEquals(4, table.values().stream().filter(String::isEmpty).count());
    }

    private static java.util.Set<String> endpoints() throws Exception {
        var catalog = java.nio.file.Path.of("../../docs/technical/交易开发清单/60-API到数据库/endpoints.tsv");
        java.util.Set<String> endpoints = new java.util.HashSet<>();
        for (String line : java.nio.file.Files.readAllLines(catalog)) {
            String[] c = line.split("\t");
            if (c.length > 2) endpoints.add(c[1] + " " + c[2].replaceAll("\\{[^}]+}", "{}"));
        }
        return endpoints;
    }

    private static List<NoIdPathAliasFilter.Alias> legacyRows() throws Exception {
        try (var in = new ClassPathResource(NoIdPathAliasConfiguration.LEGACY_TABLE).getInputStream()) {
            return NoIdPathAliasFilter.loadLegacy(in);
        }
    }

    /** TDD-美业接口改名 AC4：旧地址只换路径，方法、请求体、查询串原样往下传。 */
    @Test
    void a_renamed_path_only_changes_the_path() throws Exception {
        var filter = new NoIdPathAliasFilter(legacyRows(), JSON);
        var chain = new MockFilterChain();
        String body = "{\"appointmentNo\":\"A1\", \"expectedRevision\":3,\"price\":1.10}";
        filter.doFilter(json("POST", "/biz/x/beauty/appointment/cancellations", body), new MockHttpServletResponse(), chain);
        var out = (HttpServletRequest) chain.getRequest();
        assertEquals("POST", out.getMethod());
        assertEquals("/biz/x/beauty/appointment/cancel", out.getRequestURI());
        assertEquals("/biz/x/beauty/appointment/cancel", out.getServletPath());
        assertEquals(body, new String(out.getInputStream().readAllBytes(), StandardCharsets.UTF_8));

        // 同一个旧地址按方法分到两个新地址；查询串留着
        var read = new MockHttpServletRequest("GET", "/biz/x/beauty/appointments");
        read.setQueryString("storeNo=S1&page=1");
        var next = new MockFilterChain();
        filter.doFilter(read, new MockHttpServletResponse(), next);
        assertEquals("/biz/x/beauty/appointment/list", ((HttpServletRequest) next.getRequest()).getRequestURI());
        assertEquals("storeNo=S1&page=1", ((HttpServletRequest) next.getRequest()).getQueryString());

        for (String row : new String[] {"POST\t/biz/a\n", "POST\t/biz/a\t/biz/a\n", "GET\t/biz/a/{no}\t/biz/a/get\n"}) {
            assertThrows(IllegalStateException.class, () -> NoIdPathAliasFilter.loadLegacy(
                    new ByteArrayInputStream(row.getBytes(StandardCharsets.UTF_8))), row);
        }
    }

    /** TDD-餐饮退菜补全 AC7：Pocket 换成新地址后，旧地址不再转过去。 */
    @Test
    void retired_dining_return_paths_are_not_rewritten() throws Exception {
        var shipped = new NoIdPathAliasConfiguration().noIdPathAliasFilter(JSON);
        String body = "{\"returnNo\":\"R1\",\"version\":3,\"reason\":\"mistake\"}";
        for (String action : List.of("approve", "cancel")) {
            var chain = new MockFilterChain();
            shipped.doFilter(json("POST", "/biz/x/food/business-return/" + action, body), new MockHttpServletResponse(), chain);
            var out = (HttpServletRequest) chain.getRequest();
            assertEquals("/biz/x/food/business-return/" + action, out.getRequestURI());
        }
    }

    /** 每个旧地址改写到真实存在的接口，并且旧地址自己已经没有接口；两张表合起来不重复。 */
    @Test
    void every_renamed_path_lands_on_a_real_endpoint() throws Exception {
        var endpoints = endpoints();
        var rows = legacyRows();
        assertEquals(List.of(), rows.stream().map(a -> a.method() + " " + a.template())
                .filter(key -> !endpoints.contains(key)).toList());
        assertEquals(List.of(), rows.stream().map(a -> a.method() + " " + a.path()).filter(endpoints::contains).toList());
        // 美业的门店准入拦的是 /biz/x/beauty/**：旧地址改写后仍在这一族里，照常经过它
        assertTrue(rows.stream().filter(a -> a.path().startsWith("/biz/x/beauty/"))
                .allMatch(a -> a.template().startsWith("/biz/x/beauty/")));
        assertEquals(rows.size() + tableSize(), new NoIdPathAliasConfiguration().noIdPathAliasFilter(JSON).aliases().size());
    }

    private static int tableSize() throws Exception {
        try (var in = new ClassPathResource(NoIdPathAliasConfiguration.TABLE).getInputStream()) {
            return NoIdPathAliasFilter.load(in).size();
        }
    }
}
