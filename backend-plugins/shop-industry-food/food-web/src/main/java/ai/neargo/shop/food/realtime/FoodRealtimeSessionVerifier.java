package ai.neargo.shop.food.realtime;

import ai.neargo.shop.food.dto.TableContracts.TableAccessVO;
import ai.neargo.shop.food.service.FoodTableViewService;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.realtime.RealtimeSessionVerifier;
import ai.neargo.shop.realtime.RealtimeSubscriber;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 顾客会话核对（TDD-实时通知模块SSE §2.9）：复用 P3 桌面流的 {@link FoodTableViewService#customerAccess}。
 * 认领范围同 P3：挂了预点单收这张单（{@code CHECK:}），在桌上收这张桌（{@code TABLE:}）。
 * 会话撤了、过期了 {@code customerAccess} 抛异常，这里给空，连接随之断开。
 */
public class FoodRealtimeSessionVerifier implements RealtimeSessionVerifier {

    private static final Logger log = LoggerFactory.getLogger(FoodRealtimeSessionVerifier.class);

    private final Supplier<FoodTableViewService> views;

    public FoodRealtimeSessionVerifier(Supplier<FoodTableViewService> views) {
        this.views = views;
    }

    @Override
    public Optional<RealtimeSubscriber> verify(String clientCode, String sessionNo, String token, String buyerUserNo) {
        FoodTableViewService service = views.get();
        if (service == null) return Optional.empty();
        TableAccessVO table;
        try {
            table = service.customerAccess(new CartAccess(sessionNo, token, buyerUserNo));
        } catch (RuntimeException rejected) {
            log.debug("[food] realtime customer session rejected: {}", rejected.getClass().getSimpleName());
            return Optional.empty();
        }
        if (table == null) return Optional.empty();
        Set<String> refs = refs(table);
        if (refs.isEmpty()) return Optional.empty();
        String who = buyerUserNo != null ? buyerUserNo : "S:" + table.sessionNo();
        return Optional.of(new RealtimeSubscriber(clientCode, table.entityNo(), table.storeNo(), who, null, Set.of(),
                refs));
    }

    static Set<String> refs(TableAccessVO table) {
        var out = new HashSet<String>();
        if (table.checkNo() != null) out.add("CHECK:" + table.checkNo());
        if (table.tableNo() != null) out.add("TABLE:" + table.tableNo());
        return Set.copyOf(out);
    }
}
