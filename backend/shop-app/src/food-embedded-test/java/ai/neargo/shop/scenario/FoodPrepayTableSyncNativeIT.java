package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.food.spi.DiningOrderPlaced;
import ai.neargo.shop.food.spi.FoodCartChanged;
import ai.neargo.shop.spi.food.FoodOutboxRouting;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/** 先付桌两台手机同桌：一台改车、下单、付款，另一台收到刷新，重拉桌面看到同一辆车与同一张单。 */
class FoodPrepayTableSyncNativeIT extends FoodPayFlowNativeSupport {
    @Override String payPolicy() { return "PREPAY"; }

    @Test
    void theOtherPhoneIsToldAndSeesTheSameCartAndOrder() throws Exception {
        String tableNo = host.table(staff).path("tableNo").asString();
        String token = host.post("/biz/x/food/table-token/rotate", Map.of("tableNo", tableNo,
                "expiresAt", Instant.now().plus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MILLIS).toString(),
                "version", sql.queryForObject("SELECT version FROM " + ind("fnb_table") + " WHERE table_no=?",
                        Long.class, tableNo)), staff, host.key()).path("token").asString();
        var first = new Phone(buyer(), token);
        var second = new Phone(buyer(), token);
        try (var screen = second.stream()) {
            assertThat(screen.next()).as("连上先整个刷一次").contains("\"kind\":\"ALL\"");

            var cart = first.cart();
            String cartNo = cart.path("cartNo").asString();
            mp("/mp/x/food/cart/replace-line", Map.of("cartNo", cartNo, "sessionNo", first.sessionNo(),
                    "sourceLineRef", "C", "version", cart.path("version").asLong(), "line", line("C")),
                    first.buyer, first.access());
            deliver(cartNo, FoodCartChanged.TYPE);
            assertThat(screen.next()).contains("TABLE:" + tableNo);
            var seen = second.view();
            assertThat(seen.path("sessionCount").asInt()).isEqualTo(2);
            assertThat(seen.path("carts").valueStream().map(c -> c.path("cartNo").asString()).toList())
                    .containsExactly(cartNo);
            assertThat(second.cart().path("lines")).as("看得到对方点的那道").hasSize(1);

            mp("/mp/x/food/cart/archive-line", Map.of("cartNo", cartNo, "sessionNo", first.sessionNo(),
                    "sourceLineRef", "C", "version", second.cart().path("version").asLong()), first.buyer,
                    first.access());
            var placed = customerPlace(first.session, first.buyer).placed();
            String batch = placed.path("batchNo").asString();
            deliver(batch, DiningOrderPlaced.TYPE);
            assertThat(screen.next()).contains("TABLE:" + tableNo);
            assertThat(order(second.view(), batch)).as("已下单、待付").isEqualTo("BOUND");

            collect(placed.path("subOrderNo").asString(), placed.path("amountMinor").asLong());
            acceptPaid(batch, placed.path("subOrderNo").asString());
            assertThat(order(second.view(), batch)).isEqualTo("ACCEPTED");
        }
    }

    private static String order(JsonNode view, String batch) {
        return view.path("batches").valueStream().filter(b -> batch.equals(b.path("batchNo").asString()))
                .map(b -> b.path("status").asString()).findFirst().orElse(null);
    }

    private void deliver(String aggregate, String type) throws Exception {
        host.deliver(sql.queryForObject("SELECT event_no FROM sys_outbox WHERE payload LIKE ? AND event_type=?"
                + " ORDER BY id DESC LIMIT 1", String.class, "%" + aggregate + "%", type),
                FoodOutboxRouting.TABLE_SYNC_HANDLER);
    }

    private final class Phone {
        final Buyer buyer;
        final JsonNode session;

        Phone(Buyer buyer, String tableToken) throws Exception {
            this.buyer = buyer;
            this.session = mp("/mp/x/food/session/start", Map.of("tableToken", tableToken), buyer, null);
        }

        String sessionNo() { return session.path("sessionNo").asString(); }

        String access() { return session.path("accessToken").asString(); }

        JsonNode cart() throws Exception {
            return mp("/mp/x/food/cart/create", Map.of("storeNo", STORE, "sessionNo", sessionNo(), "fulfillment",
                    "DINE_IN"), buyer, access()).path("cart");
        }

        JsonNode view() throws Exception {
            return mp("/mp/x/food/table/view", Map.of("sessionNo", sessionNo()), buyer, access());
        }

        Screen stream() throws Exception {
            var response = HTTP.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
                            + "/mp/x/food/table/stream")).header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + buyer.token()).header("X-Food-Session", access())
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("sessionNo", sessionNo()))))
                    .build(), HttpResponse.BodyHandlers.ofLines());
            assertThat(response.statusCode()).isEqualTo(200);
            return new Screen(response.body());
        }
    }

    /** 一条推送连接：后台读，逐条取刷新内容 */
    private static final class Screen implements AutoCloseable {
        private final Stream<String> lines;
        private final LinkedBlockingQueue<String> refreshes = new LinkedBlockingQueue<>();

        Screen(Stream<String> lines) {
            this.lines = lines;
            Thread.ofVirtual().start(() -> {
                try {
                    lines.filter(line -> line.startsWith("data:")).forEach(refreshes::add);
                } catch (RuntimeException closed) {
                    // 用例结束时关连接，读线程随之停下
                }
            });
        }

        String next() throws InterruptedException {
            String refresh = refreshes.poll(Duration.ofSeconds(2).toMillis(), TimeUnit.MILLISECONDS);
            assertThat(refresh).as("2 秒内收到刷新").isNotNull();
            return refresh;
        }

        @Override
        public void close() { lines.close(); }
    }
}
