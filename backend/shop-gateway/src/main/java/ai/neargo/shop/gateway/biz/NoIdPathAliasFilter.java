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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 路径不放编号（09-API设计 §0.6、TDD-pocket接口路径对齐）：把新路径改写成现有端点，再交给后面的链。
 *
 * <p>排在安全链之前。认证、门店准入（路由登记、路径门店核对）、{@code @PreAuthorize} 与业务方法看到的都是现有端点，
 * 新旧两条路径行为逐字一致，不必在每个控制器和路由表里各写一遍。
 *
 * <p>编号从哪来：查询串；写操作的 JSON body 顶层字段（取到后从 body 删掉，现有端点的 body 从来不含它）；
 * {@code storeNo}、{@code entityNo} 都没传时取 {@code X-Store-No}、{@code X-Entity-No}。
 * 取不到或不是编号的样子回 400。编号只认 {@code [A-Za-z0-9_.:-]{1,64}}，拼进路径前就挡住 {@code ../}、{@code %}。
 */
public final class NoIdPathAliasFilter extends OncePerRequestFilter {
    static final String ENTITY_HEADER = "X-Entity-No";
    /** 改写前的路径，留给访问日志。 */
    public static final String ORIGINAL_PATH = NoIdPathAliasFilter.class.getName() + ".originalPath";

    private static final Pattern VAR = Pattern.compile("\\{([A-Za-z]+)}");
    private static final Pattern VALUE = Pattern.compile("[A-Za-z0-9_.:-]{1,64}");

    record Alias(String method, String path, String template, List<String> vars) {}

    private final Map<String, Alias> aliases;
    private final ObjectMapper json;

    public NoIdPathAliasFilter(List<Alias> aliases, ObjectMapper json) {
        var map = new LinkedHashMap<String, Alias>();
        for (var a : aliases) {
            if (map.put(a.method() + " " + a.path(), a) != null)
                throw new IllegalStateException("重复的别名：" + a.method() + " " + a.path());
        }
        this.aliases = Map.copyOf(map);
        this.json = json;
    }

    /** 读别名表：每行「方法 TAB 新路径 TAB 现有端点模板」，{@code #} 开头是注释。 */
    static List<Alias> load(InputStream in) {
        var out = new ArrayList<Alias>();
        try (var reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] c = line.split("\t");
                if (c.length != 3 || c[1].contains("{") || !c[2].contains("{"))
                    throw new IllegalStateException("别名表格式不对：" + line);
                var vars = new ArrayList<String>();
                Matcher m = VAR.matcher(c[2]);
                while (m.find()) vars.add(m.group(1));
                out.add(new Alias(c[0], c[1], c[2], List.copyOf(vars)));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return List.copyOf(out);
    }

    List<Alias> aliases() {
        return List.copyOf(aliases.values());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse resp, FilterChain chain)
            throws ServletException, IOException {
        String path = req.getRequestURI().substring(req.getContextPath().length());
        Alias alias = path.startsWith("/biz/") ? aliases.get(req.getMethod() + " " + path) : null;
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
        var target = new StringBuilder();
        Matcher m = VAR.matcher(alias.template());
        boolean bodyChanged = false;
        while (m.find()) {
            String name = m.group(1);
            String value = req.getParameter(name);
            if (value == null && body != null) {
                JsonNode field = body.get(name);
                if (field != null && field.isValueNode() && !field.isNull()) {
                    value = field.asString();
                    body.remove(name);
                    bodyChanged = true;
                }
            }
            if (value == null && "storeNo".equals(name)) value = req.getHeader(BizContextFilter.STORE_HEADER);
            if (value == null && "entityNo".equals(name)) value = req.getHeader(ENTITY_HEADER);
            if (value == null || !VALUE.matcher(value).matches()) {
                badRequest(resp);
                return;
            }
            m.appendReplacement(target, Matcher.quoteReplacement(value));
        }
        m.appendTail(target);
        if (bodyChanged) raw = json.writeValueAsBytes(body);
        req.setAttribute(ORIGINAL_PATH, path);
        var rewritten = new Rewritten(req, req.getContextPath() + target, raw);
        // 前面的过滤器可能已按原路径解析并缓存在请求属性里；换成新路径，后面的匹配才看得到改写结果
        rewritten.removeAttribute(UrlPathHelper.PATH_ATTRIBUTE);
        ServletRequestPathUtils.parseAndCache(rewritten);
        chain.doFilter(rewritten, resp);
    }

    private static boolean isJson(HttpServletRequest req) {
        String type = req.getContentType();
        if (type == null) return false;
        try {
            return MediaType.APPLICATION_JSON.isCompatibleWith(MediaType.parseMediaType(type));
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

        Rewritten(HttpServletRequest req, String uri, byte[] body) {
            super(req);
            this.uri = uri;
            this.body = body;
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
