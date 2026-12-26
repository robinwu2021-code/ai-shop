package ai.neargo.shop.common.wx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 公共令牌的缓存、换新与强刷规则。对面是本机假微信。 */
@DisplayName("微信公共令牌")
class WxAccessTokenTest {

    private final AtomicLong now = new AtomicLong(1_800_000_000_000L);
    private final WxAccessTokens tokens = new WxAccessTokens(now::get);
    /** 每次取令牌的请求体 */
    private final List<String> fetches = new CopyOnWriteArrayList<>();
    /** 每次业务请求带的令牌 */
    private final List<String> used = new CopyOnWriteArrayList<>();
    /** 业务接口不认的令牌 */
    private final Set<String> rejected = ConcurrentHashMap.newKeySet();
    private volatile String issued = "T1";
    private volatile int expiresIn = 7200;
    private volatile String tokenReply;
    private volatile boolean refuseForce;
    private volatile Runnable beforeTokenReply = () -> { };

    private HttpServer server;
    private String host;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/cgi-bin/stable_token", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            fetches.add(body);
            beforeTokenReply.run();
            String reply = tokenReply;
            if (reply == null && isForce(body)) {
                if (refuseForce) {
                    reply = "{\"errcode\":45009,\"errmsg\":\"reach max api daily quota limit\"}";
                } else {
                    issued = issued + "F";
                }
            }
            if (reply == null) {
                reply = "{\"access_token\":\"" + issued + "\",\"expires_in\":" + expiresIn + "}";
            }
            answer(exchange, reply);
        });
        server.createContext("/api", exchange -> {
            String token = exchange.getRequestURI().getQuery().substring("access_token=".length());
            used.add(token);
            answer(exchange, rejected.contains(token) ? "{\"errcode\":40001}" : "{\"errcode\":0}");
        });
        server.start();
        host = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static void answer(com.sun.net.httpserver.HttpExchange exchange, String reply) throws IOException {
        byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, bytes.length);
        try (var out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static boolean isForce(String body) {
        return body.contains("force_refresh");
    }

    private long forces() {
        return fetches.stream().filter(WxAccessTokenTest::isForce).count();
    }

    private final HttpClient http = HttpClient.newHttpClient();

    private String use(WxAccessToken token) throws IOException, InterruptedException {
        return token.call(t -> http.send(HttpRequest.newBuilder(URI.create(host + "/api?access_token=" + t)).build(),
                HttpResponse.BodyHandlers.ofString())).body();
    }

    private WxAccessToken app() {
        return tokens.of(host, "app", "S3CR3T");
    }

    @Test
    @DisplayName("★★★ 地址、appid、密钥都相同才共用；任何一项不同就各取各的")
    void onlyIdenticalAccountsShare() {
        assertThat(app()).isSameAs(tokens.of(host + "/", " app ", "S3CR3T"));
        assertThat(app()).isNotSameAs(tokens.of(host, "other", "S3CR3T"))
                .isNotSameAs(tokens.of(host, "app", "rotated"))
                .isNotSameAs(tokens.of("http://other", "app", "S3CR3T"));
    }

    @Test
    @DisplayName("到期前 5 分钟换新，不强刷")
    void refetchesShortlyBeforeExpiry() throws Exception {
        use(app());
        now.addAndGet(Duration.ofMinutes(114).toMillis());
        use(app());
        assertThat(fetches).hasSize(1);

        now.addAndGet(Duration.ofMinutes(2).toMillis());
        issued = "T2";
        use(app());
        assertThat(used).containsExactly("T1", "T1", "T2");
        assertThat(forces()).isZero();
    }

    @Test
    @DisplayName("微信只剩几分钟有效期时也缓存一会儿，不会每次请求都去取")
    void shortRemainingLifetimeIsStillCached() throws Exception {
        expiresIn = 200;
        use(app());
        use(app());
        assertThat(fetches).hasSize(1);
    }

    @Test
    @DisplayName("★★★ 普通重取拿回的还是被拒的那个，才强刷")
    void forcesOnlyWhenWechatStillHandsOutTheRejectedToken() throws Exception {
        rejected.add("T1");

        assertThat(use(app())).contains("\"errcode\":0");

        assertThat(used).containsExactly("T1", "T1F");
        assertThat(fetches).extracting(WxAccessTokenTest::isForce).containsExactly(false, false, true);
    }

    @Test
    @DisplayName("★★★ 强刷后仍被拒：每个请求至多重发一次，一小时内不再强刷")
    void repeatedRejectionDoesNotBurnTheForceQuota() throws Exception {
        rejected.addAll(Set.of("T1", "T1F", "T1FF"));

        assertThat(use(app())).contains("40001");
        assertThat(used).hasSize(2);
        for (int i = 0; i < 5; i++) {
            assertThat(use(app())).contains("40001");
        }
        assertThat(forces()).isEqualTo(1);

        now.addAndGet(Duration.ofMinutes(61).toMillis());
        use(app());
        assertThat(forces()).isEqualTo(2);
    }

    @Test
    @DisplayName("★★ 强刷被微信拒绝：再普通取一次，用上别的实例刚换好的")
    void picksUpAnotherInstancesRefreshWhenForceIsRefused() throws Exception {
        rejected.add("T1");
        refuseForce = true;
        beforeTokenReply = () -> {
            if (forces() == 1 && isForce(fetches.getLast())) {
                issued = "T2";
            }
        };

        assertThat(use(app())).contains("\"errcode\":0");
        assertThat(used).containsExactly("T1", "T2");
    }

    @Test
    @DisplayName("★★★ 二十个请求同时遇到失效，只换新一次、只强刷一次")
    void concurrentRejectionsRefreshOnce() throws Exception {
        use(app());
        rejected.add("T1");
        fetches.clear();
        CyclicBarrier together = new CyclicBarrier(20);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<String>> all = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                all.add(pool.submit(() -> app().call(t -> {
                    HttpResponse<String> r = http.send(
                            HttpRequest.newBuilder(URI.create(host + "/api?access_token=" + t)).build(),
                            HttpResponse.BodyHandlers.ofString());
                    if (t.equals("T1")) {
                        await(together);
                    }
                    return r;
                }).body()));
            }
            for (Future<String> f : all) {
                assertThat(f.get()).contains("\"errcode\":0");
            }
        }
        assertThat(fetches).extracting(WxAccessTokenTest::isForce).containsExactly(false, true);
    }

    @Test
    @DisplayName("★★ 取令牌失败时，一起等着的请求共用这次结果，不排队各等一遍")
    void waitersShareOneFailure() throws Exception {
        tokenReply = "{\"errcode\":-1,\"errmsg\":\"system error\"}";
        WxAccessToken token = app();
        Thread[] waiters = new Thread[5];
        beforeTokenReply = () -> {
            // 第一个请求卡在取令牌时，等另外五个都排到锁上再放行
            while (List.of(waiters).stream().anyMatch(t -> t.getState() != Thread.State.WAITING)) {
                Thread.onSpinWait();
            }
        };
        List<Throwable> failures = new CopyOnWriteArrayList<>();
        Runnable attempt = () -> {
            try {
                use(token);
            } catch (Exception e) {
                failures.add(e);
            }
        };
        Thread first = Thread.ofPlatform().start(() -> {
            for (int i = 0; i < waiters.length; i++) {
                waiters[i] = Thread.ofPlatform().unstarted(() -> {
                    while (fetches.isEmpty()) {
                        Thread.onSpinWait();
                    }
                    attempt.run();
                });
            }
            for (Thread w : waiters) {
                w.start();
            }
            attempt.run();
        });
        first.join(Duration.ofSeconds(20));
        for (Thread w : waiters) {
            w.join(Duration.ofSeconds(20));
        }

        assertThat(failures).hasSize(6).allMatch(e -> e instanceof WxTokenException);
        assertThat(fetches).hasSize(1);
        assertThat(used).isEmpty();
    }

    @Test
    @DisplayName("★★★ 失败文字不带密钥、令牌和响应原文")
    void failuresNeverCarrySecretsOrRawResponses() {
        tokenReply = "{\"errcode\":40125,\"errmsg\":\"invalid appsecret S3CR3T\",\"echo\":\"RAW\"}";
        assertThatThrownBy(() -> use(app())).isInstanceOfSatisfying(WxTokenException.class, e -> {
            assertThat(e.refused()).isTrue();
            assertThat(e).hasMessageContaining("40125").hasMessageContaining("invalid appsecret ***");
            assertThat(e.getMessage()).doesNotContain("RAW").doesNotContain("S3CR3T");
        });

        tokenReply = "<html>SENSITIVE</html>";
        assertThatThrownBy(() -> use(app())).isInstanceOfSatisfying(WxTokenException.class, e -> {
            assertThat(e.refused()).isFalse();
            assertThat(e).hasNoCause();
            assertThat(e.getMessage()).doesNotContain("SENSITIVE");
        });
        assertThat(used).isEmpty();
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
