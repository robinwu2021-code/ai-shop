package ai.neargo.shop.food.api.stream;

import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.TableContracts.TableAccessVO;
import ai.neargo.shop.food.service.FoodTableViewService;
import ai.neargo.shop.food.spi.FoodDeviceRefresh;
import ai.neargo.shop.food.spi.FoodDeviceRefresh.Signal;

import jakarta.annotation.PreDestroy;

import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * 桌面的刷新通知流（TDD-餐饮点餐事件与旁路 P3），做法同厨显（{@link FoodKdsStreamTransportImpl}）：
 *
 * <ul>
 *   <li>连上先推一次全量刷新（断线重连就是一次补齐）；</li>
 *   <li>收到本店、涉及这条连接的桌面信号就推，带上信号里的预点单与桌；本店的菜单信号都推；</li>
 *   <li>每 {@value #FALLBACK_SECONDS} 秒兜底推一次全量刷新。顾客连接这时重新核验会话：撤了、过期了就断开；
 *       会话后来挂上了预点单，从这时起也收这张单的信号。</li>
 * </ul>
 */
public class FoodTableStreamTransportImpl implements FoodTableStreamTransport {
    static final long FALLBACK_SECONDS = 30;
    static final String ALL = "ALL";
    private final FoodTableViewService views;
    private final FoodDeviceRefresh refresh;
    private final long fallbackSeconds;
    private final ScheduledExecutorService ticker = Executors.newScheduledThreadPool(1, r -> {
        var t = new Thread(r, "food-table-stream");
        t.setDaemon(true);
        return t;
    });
    private final Set<SseEmitter> clients = ConcurrentHashMap.newKeySet();

    public FoodTableStreamTransportImpl(FoodTableViewService views, FoodDeviceRefresh refresh) {
        this(views, refresh, FALLBACK_SECONDS);
    }

    /** @param fallbackSeconds 兜底刷新与重新核验的间隔（测试用较短的值） */
    public FoodTableStreamTransportImpl(FoodTableViewService views, FoodDeviceRefresh refresh, long fallbackSeconds) {
        this.views = views;
        this.refresh = refresh;
        this.fallbackSeconds = fallbackSeconds;
    }

    @Override
    public SseEmitter customer(CartAccess access) {
        // 先核验一次：会话不对直接回错误，不建连接
        var table = views.customerAccess(access);
        return open(table.entityNo(), table.storeNo(), refs(table), () -> refs(views.customerAccess(access)));
    }

    @Override
    public SseEmitter store(String entity, String store) {
        return open(entity, store, null, null);
    }

    /**
     * @param watched 这条连接认领的预点单与桌；{@code null} 为整店
     * @param reauthorize 兜底时重新核验并给出新的认领范围；核验失败抛异常即断开。{@code null} 为不重新核验
     */
    private SseEmitter open(String entity, String store, Set<String> watched, Supplier<Set<String>> reauthorize) {
        var scope = new AtomicReference<>(watched);
        var emitter = new SseEmitter(1800000L);
        clients.add(emitter);
        var stopped = new AtomicBoolean();
        final AutoCloseable[] listening = {null};
        final ScheduledFuture<?>[] future = {null};
        Runnable close = () -> {
            if (!stopped.compareAndSet(false, true)) return;
            clients.remove(emitter);
            if (future[0] != null) future[0].cancel(false);
            try {
                if (listening[0] != null) listening[0].close();
            } catch (Exception ignored) {
                // 取消监听不会失败
            }
        };
        emitter.onCompletion(close);
        emitter.onError(e -> close.run());
        emitter.onTimeout(() -> {
            close.run();
            emitter.complete();
        });
        try {
            send(emitter, ALL, List.of());
        } catch (IOException failure) {
            close.run();
            emitter.completeWithError(failure);
            return emitter;
        }
        listening[0] = refresh.listen(signal -> {
            if (stopped.get() || !concerns(signal, entity, store, scope.get())) return;
            try {
                send(emitter, signal.kind(), signal.refs());
            } catch (IOException | RuntimeException failure) {
                close.run();
                emitter.completeWithError(failure);
            }
        });
        future[0] = ticker.scheduleWithFixedDelay(() -> {
            if (stopped.get()) return;
            try {
                if (reauthorize != null) scope.set(reauthorize.get());
                send(emitter, ALL, List.of());
            } catch (IOException | RuntimeException failure) {
                close.run();
                emitter.completeWithError(failure);
            }
        }, fallbackSeconds, fallbackSeconds, TimeUnit.SECONDS);
        if (stopped.get()) future[0].cancel(false);
        return emitter;
    }

    static boolean concerns(Signal signal, String entity, String store, Set<String> watched) {
        if (!entity.equals(signal.entityNo()) || !store.equals(signal.storeNo())) return false;
        // 菜单是整店的，顾客也要知道哪道菜刚沽清
        if (FoodDeviceRefresh.MENU.equals(signal.kind())) return true;
        return FoodDeviceRefresh.TABLE.equals(signal.kind())
                && (watched == null || signal.refs().stream().anyMatch(watched::contains));
    }

    /** 会话认领的范围：挂了预点单就是这张单，桌上的入桌、离桌变化按桌号也收。 */
    static Set<String> refs(TableAccessVO table) {
        var out = new HashSet<String>();
        if (table.checkNo() != null) out.add("CHECK:" + table.checkNo());
        if (table.tableNo() != null) out.add("TABLE:" + table.tableNo());
        return Set.copyOf(out);
    }

    private static void send(SseEmitter emitter, String kind, List<String> refs) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("kind", kind);
        body.put("refs", refs);
        synchronized (emitter) {
            emitter.send(SseEmitter.event().name("refresh").data(body, MediaType.APPLICATION_JSON));
        }
    }

    @PreDestroy
    public void shutdown() {
        ticker.shutdownNow();
        clients.forEach(SseEmitter::complete);
        clients.clear();
    }
}
