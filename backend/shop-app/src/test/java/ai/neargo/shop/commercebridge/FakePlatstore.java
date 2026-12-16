package ai.neargo.shop.commercebridge;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

import ai.neargo.commerce.api.mall.MallException;
import ai.neargo.shop.spi.pay.MarketPort;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import javax.sql.DataSource;

/** The mall service as seen over HTTP: real request and response JSON, no network. */
final class FakePlatstore {
    static final String ROOT = "/internal/platform-mall/v1/";

    record Call(PlatstoreMallClient.Caller caller, String path, JsonNode body) {}

    /** A refusal with the mall's own reason. */
    static final class Refusal extends RuntimeException {
        final int status;

        Refusal(int status, String reason) {
            super(reason);
            this.status = status;
        }
    }

    private final JsonMapper json = JsonMapper.builder().build();
    private final Map<String, Function<Call, Object>> answers = new ConcurrentHashMap<>();
    final List<Call> calls = new CopyOnWriteArrayList<>();
    volatile boolean down;

    private final PlatstoreMallClient client = mock(PlatstoreMallClient.class, withSettings().defaultAnswer(call -> {
        if (!"send".equals(call.getMethod().getName())) return null;
        if (down) throw new MallException("CHECK_UNAVAILABLE");
        var sent = new Call(call.getArgument(0), ((String) call.getArgument(2)).substring(ROOT.length()),
                json.readTree((byte[]) call.getArgument(4)));
        calls.add(sent);
        var answer = answers.get(sent.path());
        if (answer == null) return reply(404, Map.of("code", 10404, "msg", "NOT_FOUND"));
        try {
            return reply(200, Collections.singletonMap("result", answer.apply(sent)));
        } catch (Refusal refused) {
            return reply(refused.status, Map.of("code", 10409, "msg", refused.getMessage()));
        }
    }));

    FakePlatstore() {
        on("queries/store-setup-types", call -> List.of("RETAIL"));
    }

    private PlatstoreMallClient.Reply reply(int status, Object body) {
        return new PlatstoreMallClient.Reply(status, json.valueToTree(body));
    }

    FakePlatstore on(String path, Function<Call, Object> answer) {
        answers.put(path, answer);
        return this;
    }

    PlatstoreCalls calls() {
        return new PlatstoreCalls(client);
    }

    PlatstoreStores stores(DataSource platform) {
        return new PlatstoreStores(calls(), platform, new MarketPort() {
            private final List<MarketBrief> all = List.of(new MarketBrief("CN", "CN", "CNY", 2, "Asia/Shanghai", 1, true),
                    new MarketBrief("TW", "TW", "TWD", 2, "Asia/Taipei", 1, true));

            @Override public List<MarketBrief> all() { return all; }

            @Override public Optional<MarketBrief> find(String code) {
                return all.stream().filter(m -> m.market().equals(code)).findFirst();
            }

            @Override public void saveRate(String market, double rate, boolean enabled, String operatorNo) {
                throw new UnsupportedOperationException();
            }
        });
    }

    long count(String path) {
        return calls.stream().filter(c -> c.path().equals(path)).count();
    }
}
