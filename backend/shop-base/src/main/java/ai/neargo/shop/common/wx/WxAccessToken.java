package ai.neargo.shop.common.wx;

import ai.neargo.shop.common.codec.JsonText;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 一个小程序的 access_token：缓存、到期换新、被判失效后换新重试。经 {@link WxAccessTokens#of} 取得。
 *
 * <p>用 {@code stable_token}。官方文档（2026-12-22 版）：普通模式在有效期内重复调用返回同一个令牌，多个实例各取各的
 * 也不会互相挤掉；强刷（{@code force_refresh}）会让上一个令牌<b>立即失效</b>，每天限 25 次、间隔至少 30 秒。
 *
 * <p>所以令牌失效时先普通重取：拿到不同的令牌，说明别的实例已经换过，直接用；拿回的还是刚被拒的那个，才强刷。
 * 代价是多一次请求，换来多实例之间不互相踢。
 */
public final class WxAccessToken {

    private static final Logger log = LoggerFactory.getLogger(WxAccessToken.class);
    private static final JsonMapper JSON = JsonMapper.shared();

    /** 官方通用错误码：40001 令牌无效或不是最新、40014 不合法的令牌、42001 令牌超时。其余都与令牌无关 */
    private static final Set<Integer> INVALID = Set.of(40001, 40014, 42001);
    private static final Pattern ERRCODE = Pattern.compile("\"errcode\"\\s*:\\s*(-?\\d{1,9})(?!\\d)");

    /** 到期前这么久就不再用，免得拿着刚过期的令牌去请求 */
    private static final long EARLY_MS = Duration.ofMinutes(5).toMillis();
    /** 强刷成功后隔这么久才许再强刷：一天至多 24 次，不超官方的 25 次；刚强刷过又被拒，多半不是令牌的问题 */
    private static final long FORCE_GAP_MS = Duration.ofHours(1).toMillis();
    /** 强刷没成功时的间隔，即官方要求的最短间隔 */
    private static final long FORCE_RETRY_GAP_MS = Duration.ofSeconds(30).toMillis();

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ReentrantLock lock = new ReentrantLock();
    private final String host;
    private final String appid;
    private final String secret;
    private final LongSupplier clock;

    private volatile Cached cached;
    private volatile int failures;
    /** 以下只在持锁时读写 */
    private WxTokenException lastFailure;
    private long nextForceAt;

    private record Cached(String token, long until) {
    }

    WxAccessToken(String host, String appid, String secret, LongSupplier clock) {
        this.host = host;
        this.appid = appid;
        this.secret = secret;
        this.clock = clock;
    }

    /** 发一次业务请求。参数是可以直接拼进 {@code access_token=} 的令牌 */
    @FunctionalInterface
    public interface Call<T> {
        HttpResponse<T> send(String token) throws IOException, InterruptedException;
    }

    /**
     * 带令牌发请求；只有微信明确答复「令牌无效」（HTTP 200 加上面三个错误码）时，换新后重发一次。
     *
     * <p>这种答复说明请求没有被处理，重发是安全的。网络异常、非 200、业务错误码都原样交还调用方，不重发。
     * 换不到新令牌时返回原来那次答复。
     *
     * @throws WxTokenException 一开始就取不到令牌，请求没有发出
     */
    public <T> HttpResponse<T> call(Call<T> call) throws IOException, InterruptedException {
        String used = current();
        HttpResponse<T> answer = call.send(encode(used));
        if (!tokenInvalid(answer)) {
            return answer;
        }
        String renewed;
        try {
            renewed = renew(used);
        } catch (WxTokenException e) {
            log.warn("[wx-token] appid={} 令牌失效，换新没成功：{}", appid, e.getMessage());
            return answer;
        }
        if (renewed.equals(used)) {
            log.warn("[wx-token] appid={} 令牌被拒，但微信仍发回同一个，且刚强刷过，这次不再重试", appid);
            return answer;
        }
        return call.send(encode(renewed));
    }

    private String current() {
        String token = usable();
        if (token != null) {
            return token;
        }
        int seen = failures;
        lock.lock();
        try {
            token = usable();
            if (token != null) {
                return token;
            }
            shareFailureSince(seen);
            return fetch(false);
        } finally {
            lock.unlock();
        }
    }

    /** @return 换新后的令牌；与 rejected 相同表示这次换不了 */
    private String renew(String rejected) {
        int seen = failures;
        lock.lock();
        try {
            String token = usable();
            if (token != null && !token.equals(rejected)) {
                return token;   // 别的线程已经换过
            }
            shareFailureSince(seen);
            token = fetch(false);
            if (!token.equals(rejected) || clock.getAsLong() < nextForceAt) {
                return token;
            }
            return force();
        } finally {
            lock.unlock();
        }
    }

    private String force() {
        try {
            String token = fetch(true);
            nextForceAt = clock.getAsLong() + FORCE_GAP_MS;
            log.warn("[wx-token] appid={} 令牌失效且微信仍发回同一个，已强制刷新", appid);
            return token;
        } catch (WxTokenException e) {
            nextForceAt = clock.getAsLong() + FORCE_RETRY_GAP_MS;
            // 多半是别的实例抢先强刷了（官方要求间隔 30 秒），再普通取一次就是新的
            return fetch(false);
        }
    }

    private String usable() {
        Cached c = cached;
        return c != null && clock.getAsLong() < c.until ? c.token : null;
    }

    /** 等锁期间别人刚失败过：直接用那个结果，不排着队各等一次超时 */
    private void shareFailureSince(int seen) {
        if (failures != seen) {
            throw new WxTokenException(lastFailure);
        }
    }

    private String fetch(boolean force) {
        try {
            HttpResponse<String> answer = http.send(HttpRequest.newBuilder(URI.create(host + "/cgi-bin/stable_token"))
                            .timeout(Duration.ofSeconds(10))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"grant_type\":\"client_credential\",\"appid\":\""
                                    + JsonText.escape(appid) + "\",\"secret\":\"" + JsonText.escape(secret) + "\""
                                    + (force ? ",\"force_refresh\":true" : "") + "}", StandardCharsets.UTF_8))
                            .build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return accept(answer);
        } catch (IOException e) {
            throw failed("网络故障 " + e.getClass().getSimpleName(), false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw failed("调用被中断", false);
        }
    }

    private String accept(HttpResponse<String> answer) {
        if (answer.statusCode() != 200) {
            throw failed("HTTP " + answer.statusCode(), false);
        }
        JsonNode body;
        try {
            body = JSON.readTree(answer.body());
        } catch (JacksonException e) {
            throw failed("响应不是 JSON，长度 " + answer.body().length(), false);
        }
        String token = body.path("access_token").asString("");
        if (token.isBlank()) {
            String message = body.path("errmsg").asString("");
            throw failed(body.path("errcode").asInt(0) + " "
                    + (secret.isEmpty() ? message : message.replace(secret, "***")), true);
        }
        long ttl = body.path("expires_in").asLong(7200) * 1000L;
        cached = new Cached(token, clock.getAsLong() + Math.max(ttl - EARLY_MS, Math.min(ttl, 60_000L)));
        return token;
    }

    private WxTokenException failed(String detail, boolean refused) {
        lastFailure = new WxTokenException(detail, refused);
        failures++;
        return lastFailure;
    }

    private static boolean tokenInvalid(HttpResponse<?> answer) {
        if (answer.statusCode() != 200) {
            return false;
        }
        String text = switch (answer.body()) {
            case String s -> s;
            // 小程序码成功时是图片字节，失败才是 JSON
            case byte[] b when b.length > 0 && b[0] == '{' -> new String(b, StandardCharsets.UTF_8);
            case null, default -> "";
        };
        Matcher m = ERRCODE.matcher(text);
        return m.find() && INVALID.contains(Integer.parseInt(m.group(1)));
    }

    /** 微信的令牌只有字母数字和 -_，编码后不变；万一有别的字符，也不会让拼地址的报错把令牌带出来 */
    private static String encode(String token) {
        return URLEncoder.encode(token, StandardCharsets.UTF_8);
    }
}
