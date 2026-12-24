package ai.neargo.shop.gateway.biz;

import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.common.ErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ServletRequestPathUtils;
import org.springframework.web.util.UrlPathHelper;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 路径不放编号（09-API设计 §0.6、TDD-pocket接口路径对齐）：把新路径改写成现有端点，再交给后面的链。
 *
 * <p>排在安全链之前。认证、门店准入（路由登记、路径门店核对）、{@code @PreAuthorize} 与业务方法看到的都是现有端点，
 * 新旧两条路径行为逐字一致，不必在每个控制器和路由表里各写一遍。
 *
 * <p>编号从哪来，一个编号只认一处（TDD-网关改写取参顺序）：查询（GET）只认查询串；写操作的请求体是 JSON 对象时只认
 * 请求体顶层字段（取到后从 body 删掉，现有端点的 body 从来不含它）；请求体放不下编号的写操作（数组、原始字节、空）
 * 认查询串，表单再认表单栏位。放错位置回 400；同名参数在查询串和请求体顶层都有而值不同，也回 400。
 * B 端 {@code storeNo}、{@code entityNo} 两处都没传时取 {@code X-Store-No}、{@code X-Entity-No}。
 * 取不到或不是编号的样子回 400。编号只认 {@code [A-Za-z0-9_.:-]{1,64}}，拼进路径前就挡住 {@code ../}、{@code %}。
 *
 * <p>新路径只有两种写法（TDD-接口路径不带参数-全量）：查询用 GET + 查询串，写操作用 POST + JSON body。
 * 别名表第 4 列写现有端点的方法（{@code PUT}、{@code DELETE}…），与新路径不同时连方法一起改写；
 * 现有端点本来就没有路径参数、只是方法不合规的，模板不带 {@code {名}}，这一行只改方法，body 原样往下传；
 * 第 5 列写现有请求体自己也声明的编号字段（逗号隔开），这些字段取到后留在 body 里。
 * POST 改写到 GET 时，body 里剩下的顶层字段变成查询参数（如 {@code refresh}；普通值的列表用逗号拼成一个），body 丢弃；应答加
 * {@code Cache-Control: no-store}，查询类 POST 不被缓存。
 *
 * <p>改过名的地址另有一张表 {@code biz-legacy-paths.tsv}（旧地址 → 新地址，TDD-美业接口改名 §2.3），给还没升级的 App 用；
 * 只换路径，方法、请求体、查询串原样往下传。
 *
 * <p>读过的 body 顶层字段（删编号之前）放在请求属性 {@link #BODY_FIELDS}，网关范围判定从这里取，不再读一次 body。
 */
public final class NoIdPathAliasFilter extends OncePerRequestFilter {
    static final String ENTITY_HEADER = "X-Entity-No";
    /** 改写前的路径，留给访问日志。 */
    public static final String ORIGINAL_PATH = NoIdPathAliasFilter.class.getName() + ".originalPath";
    /** 新路径请求 body 的顶层标量字段（名 → 文本值），只读；网关范围判定用（22 号 D4 §3.4）。 */
    public static final String BODY_FIELDS = NoIdPathAliasFilter.class.getName() + ".bodyFields";
    private static final java.util.Set<String> METHODS = java.util.Set.of("GET", "POST", "PUT", "DELETE");

    private static final Pattern VAR = Pattern.compile("\\{([A-Za-z]+)}");
    private static final Pattern VALUE = Pattern.compile("[A-Za-z0-9_.:-]{1,64}");

    /** {@code targetMethod}：现有端点的方法，表里不写第 4 列时与 {@code method} 相同；{@code kept}：第 5 列。 */
    record Alias(String method, String path, String template, String targetMethod, java.util.Set<String> kept) {}

    private final Map<String, Alias> aliases;
    private final JsonMapper json;

    public NoIdPathAliasFilter(List<Alias> aliases, JsonMapper json) {
        var map = new LinkedHashMap<String, Alias>();
        for (var a : aliases) {
            if (map.put(a.method() + " " + a.path(), a) != null)
                throw new IllegalStateException("重复的别名：" + a.method() + " " + a.path());
        }
        this.aliases = Map.copyOf(map);
        // body 要重写回去：小数按原文保留，不过 double，也不去尾零
        this.json = json.rebuild()
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
                .build();
    }

    /** 读别名表：每行「方法 TAB 新路径 TAB 现有端点模板 [TAB 现有端点方法]」，{@code #} 开头是注释。第 5 列见类注释。 */
    static List<Alias> load(InputStream in) {
        var out = new ArrayList<Alias>();
        for (String line : rows(in)) {
            String[] c = line.split("\t");
            String target = c.length > 3 ? c[3] : c[0];
            // 模板不带参数的行只准用来改方法（TDD-零售接口方法合规 §1：POST …/update → 原来的 PUT）
            boolean plain = !VAR.matcher(c[2]).find();
            if (c.length < 3 || c.length > 5 || c[1].contains("{") || plain && (c[0].equals(target) || c.length == 5)
                    || !METHODS.contains(c[0]) || !METHODS.contains(target))
                throw new IllegalStateException("别名表格式不对：" + line);
            out.add(new Alias(c[0], c[1], c[2], target,
                    c.length == 5 ? java.util.Set.of(c[4].split(",")) : java.util.Set.of()));
        }
        return List.copyOf(out);
    }

    /** 读旧地址表：每行「方法 TAB 旧地址 TAB 新地址」，两边都不带参数。 */
    static List<Alias> loadLegacy(InputStream in) {
        var out = new ArrayList<Alias>();
        for (String line : rows(in)) {
            String[] c = line.split("\t");
            if (c.length != 3 || !METHODS.contains(c[0]) || c[1].equals(c[2]) || line.contains("{"))
                throw new IllegalStateException("旧地址表格式不对：" + line);
            out.add(new Alias(c[0], c[1], c[2], c[0], java.util.Set.of()));
        }
        return List.copyOf(out);
    }

    private static List<String> rows(InputStream in) {
        try (var reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            return reader.lines().filter(line -> !line.isBlank() && !line.startsWith("#")).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    List<Alias> aliases() {
        return List.copyOf(aliases.values());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse resp, FilterChain chain)
            throws ServletException, IOException {
        String path = req.getRequestURI().substring(req.getContextPath().length());
        Alias alias = aliases.get(req.getMethod() + " " + path);
        if (alias == null) {
            chain.doFilter(req, resp);
            return;
        }
        byte[] raw = null;
        ObjectNode body = null;
        if (isJson(req)) {
            raw = req.getInputStream().readAllBytes();
            if (raw.length > 0) {
                JsonNode node;
                try {
                    node = json.readTree(raw);
                } catch (RuntimeException e) {
                    badRequest(resp);
                    return;
                }
                if (node instanceof ObjectNode o) body = o;
            }
        }
        Map<String, String> fields = new LinkedHashMap<>();
        if (body != null) {
            for (var e : body.properties()) {
                if (e.getValue().isValueNode() && !e.getValue().isNull()) fields.put(e.getKey(), e.getValue().asString());
            }
        }
        req.setAttribute(BODY_FIELDS, Map.copyOf(fields));
        boolean form = isForm(req);
        // 同名参数两处都有而值不同：不挑一个用，直接拒绝（不限于路径里的编号）
        for (var e : fields.entrySet()) {
            for (String given : inQuery(req, e.getKey(), form)) {
                if (!given.equals(e.getValue())) {
                    badRequest(resp);
                    return;
                }
            }
        }
        var target = new StringBuilder();
        Matcher m = VAR.matcher(alias.template());
        boolean biz = path.startsWith("/biz/");
        boolean query = "GET".equals(req.getMethod());
        boolean bodyChanged = false;
        while (m.find()) {
            String name = m.group(1);
            List<String> given = inQuery(req, name, form);
            if (given.stream().distinct().count() > 1) {
                badRequest(resp);
                return;
            }
            String value;
            boolean misplaced;
            if (query || body == null) {
                // 查询、请求体放不下编号的写操作：认查询串。表单在查询串没有时才读栏位 ——
                // 上传类转发（/biz/pay/v2/…/files）要原样转字节流，读表单参数会把流消费掉
                value = !given.isEmpty() ? given.get(0) : form ? req.getParameter(name) : null;
                misplaced = fields.containsKey(name);
            } else {
                value = fields.get(name);
                misplaced = !given.isEmpty();
                if (value != null && !alias.kept().contains(name)) {
                    body.remove(name);
                    bodyChanged = true;
                }
            }
            // 放错位置不退到请求头：否则路径用请求头的值，另一处那个值还留在请求里
            if (value == null && !misplaced && biz) {
                if ("storeNo".equals(name)) value = req.getHeader(BizContextFilter.STORE_HEADER);
                if ("entityNo".equals(name)) value = req.getHeader(ENTITY_HEADER);
            }
            if (value == null || !VALUE.matcher(value).matches()) {
                badRequest(resp);
                return;
            }
            m.appendReplacement(target, Matcher.quoteReplacement(value));
        }
        m.appendTail(target);
        Map<String, String> params = Map.of();
        boolean toGet = "GET".equals(alias.targetMethod()) && !"GET".equals(alias.method());
        if (toGet) {
            // 查询类 POST：剩下的顶层标量字段与普通值列表当查询参数（查询串里已有同名的，值必然相同，不重复加），body 不往下传
            var extra = new LinkedHashMap<String, String>();
            if (body != null) {
                for (var e : body.properties()) {
                    boolean inQuery = !inQuery(req, e.getKey(), form).isEmpty();
                    if (e.getValue() instanceof ArrayNode list) {
                        String joined = inQuery ? null : joined(list);
                        if (joined == null) {
                            badRequest(resp);
                            return;
                        }
                        extra.put(e.getKey(), joined);
                    } else if (e.getValue().isValueNode() && !e.getValue().isNull() && !inQuery) {
                        extra.put(e.getKey(), e.getValue().asString());
                    }
                }
            }
            params = extra;
            raw = new byte[0];
            resp.setHeader("Cache-Control", "no-store");
        } else if (bodyChanged) {
            raw = json.writeValueAsBytes(body);
        }
        req.setAttribute(ORIGINAL_PATH, path);
        var rewritten = new Rewritten(req, req.getContextPath() + target, raw, alias.targetMethod(), params,
                queryWithout(req.getQueryString(), alias.template(), params), variables(alias.template()));
        // 前面的过滤器可能已按原路径解析并缓存在请求属性里；换成新路径，后面的匹配才看得到改写结果
        rewritten.removeAttribute(UrlPathHelper.PATH_ATTRIBUTE);
        ServletRequestPathUtils.parseAndCache(rewritten);
        chain.doFilter(rewritten, resp);
    }

    /** 列表拼成一个逗号隔开的查询参数；元素不是普通值、或自己带逗号（会变成两个）时拼不了，返回 null。 */
    private static String joined(ArrayNode list) {
        var out = new ArrayList<String>();
        for (JsonNode item : list) {
            if (!item.isValueNode() || item.isNull() || item.asString().contains(",")) return null;
            out.add(item.asString());
        }
        return String.join(",", out);
    }

    private static java.util.Set<String> variables(String template) {
        return VAR.matcher(template).results().map(found -> found.group(1))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    /**
     * 查询串里这个名字的全部取值。非表单请求的参数表只有查询串，查询串里没有时也看参数表（测试桩常常只设参数）；
     * 表单请求的参数表含表单栏位，读它会消费请求体，这里不读。
     */
    private static List<String> inQuery(HttpServletRequest req, String name, boolean form) {
        var out = new ArrayList<String>();
        String query = req.getQueryString();
        if (query != null) {
            for (String pair : query.split("&")) {
                if (pair.startsWith(name + "=")) out.add(URLDecoder.decode(pair.substring(name.length() + 1), StandardCharsets.UTF_8));
            }
        }
        if (out.isEmpty() && !form) {
            String[] values = req.getParameterValues(name);
            if (values != null) out.addAll(List.of(values));
        }
        return out;
    }

    /** 往下传的查询串：已拼进路径的编号去掉（转发类端点原样带给下游，多一个参数会被拒），body 变成的查询参数加上。 */
    private static String queryWithout(String query, String template, Map<String, String> extra) {
        var out = new ArrayList<String>();
        if (query != null) {
            for (String pair : query.split("&")) {
                int eq = pair.indexOf('=');
                if (!template.contains("{" + (eq < 0 ? pair : pair.substring(0, eq)) + "}")) out.add(pair);
            }
        }
        extra.forEach((k, v) -> out.add(URLEncoder.encode(k, StandardCharsets.UTF_8) + "="
                + URLEncoder.encode(v, StandardCharsets.UTF_8)));
        return out.isEmpty() ? null : String.join("&", out);
    }

    private static boolean isJson(HttpServletRequest req) {
        return isType(req, MediaType.APPLICATION_JSON);
    }

    private static boolean isForm(HttpServletRequest req) {
        return isType(req, MediaType.MULTIPART_FORM_DATA) || isType(req, MediaType.APPLICATION_FORM_URLENCODED);
    }

    private static boolean isType(HttpServletRequest req, MediaType expected) {
        String type = req.getContentType();
        if (type == null) return false;
        try {
            return expected.isCompatibleWith(MediaType.parseMediaType(type));
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static void badRequest(HttpServletResponse resp) throws IOException {
        resp.setStatus(HttpServletResponse.SC_BAD_REQUEST);
        resp.setContentType("application/json;charset=UTF-8");
        resp.getWriter().write("{\"code\":" + ErrorCode.BAD_REQUEST.code() + ",\"msg\":\"BAD_REQUEST\",\"data\":null}");
    }

    /** 改写后的请求：路径换成现有端点；body 读过的话换成（删掉编号字段后的）副本。 */
    private static final class Rewritten extends HttpServletRequestWrapper {
        private final String uri;
        private final byte[] body;
        private final String method;
        private final Map<String, String> params;
        private final String query;
        private final java.util.Set<String> inPath;

        Rewritten(HttpServletRequest req, String uri, byte[] body, String method, Map<String, String> params,
                String query, java.util.Set<String> inPath) {
            super(req);
            this.inPath = inPath;
            this.uri = uri;
            this.body = body;
            this.method = method;
            this.params = params;
            this.query = query;
        }

        @Override
        public String getQueryString() {
            return query;
        }

        @Override
        public String getMethod() {
            return method;
        }

        @Override
        public String getParameter(String name) {
            String v = params.get(name);
            return v != null ? v : super.getParameter(name);
        }

        /** 与查询串一致：已拼进路径的编号不再列出来（有的端点见到多余参数就拒绝）；按名字单取仍取得到，范围核对用。 */
        @Override
        public Map<String, String[]> getParameterMap() {
            var merged = new LinkedHashMap<>(super.getParameterMap());
            merged.keySet().removeAll(inPath);
            params.forEach((k, v) -> merged.putIfAbsent(k, new String[] {v}));
            return java.util.Collections.unmodifiableMap(merged);
        }

        @Override
        public java.util.Enumeration<String> getParameterNames() {
            return java.util.Collections.enumeration(getParameterMap().keySet());
        }

        @Override
        public String[] getParameterValues(String name) {
            String v = params.get(name);
            return v != null ? new String[] {v} : super.getParameterValues(name);
        }

        @Override
        public String getRequestURI() {
            return uri;
        }

        @Override
        public StringBuffer getRequestURL() {
            var url = new StringBuffer(getScheme()).append("://").append(getServerName());
            int port = getServerPort();
            if (port > 0 && !(port == 80 && "http".equals(getScheme())) && !(port == 443 && "https".equals(getScheme())))
                url.append(':').append(port);
            return url.append(uri);
        }

        @Override
        public String getServletPath() {
            return uri.substring(getContextPath().length());
        }

        @Override
        public String getPathInfo() {
            return null;
        }

        @Override
        public int getContentLength() {
            return body == null ? super.getContentLength() : body.length;
        }

        @Override
        public long getContentLengthLong() {
            return body == null ? super.getContentLengthLong() : body.length;
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            if (body == null) return super.getInputStream();
            var in = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public int read() {
                    return in.read();
                }

                @Override
                public int read(byte[] b, int off, int len) {
                    return in.read(b, off, len);
                }

                @Override
                public boolean isFinished() {
                    return in.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException();
                }
            };
        }

        @Override
        public BufferedReader getReader() throws IOException {
            if (body == null) return super.getReader();
            String enc = getCharacterEncoding();
            return new BufferedReader(new InputStreamReader(new ByteArrayInputStream(body),
                    enc == null ? StandardCharsets.UTF_8 : java.nio.charset.Charset.forName(enc)));
        }
    }
}
