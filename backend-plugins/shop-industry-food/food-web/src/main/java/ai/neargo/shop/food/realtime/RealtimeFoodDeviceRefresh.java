package ai.neargo.shop.food.realtime;

import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.food.spi.FoodDeviceRefresh;
import ai.neargo.shop.realtime.RealtimeBiz;
import ai.neargo.shop.realtime.RealtimeClients;
import ai.neargo.shop.realtime.RealtimeNotice;
import ai.neargo.shop.realtime.RealtimeNotifier;
import ai.neargo.shop.realtime.RealtimeTarget;

import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 设备刷新信号经实时通知模块发送（TDD-实时通知模块SSE §9 第二步）。包在原刷新器外面：
 *
 * <ul>
 *   <li>原刷新器照旧发、照旧收 —— 厨显旧流与 P3 两条桌面流不变；</li>
 *   <li>另把同一信号转成实时通知交给 {@link RealtimeNotifier}：{@code KITCHEN/STATION/QUEUE/TABLE/MENU} →
 *       {@code FOOD_KITCHEN/FOOD_STATION/FOOD_QUEUE/FOOD_TABLE/FOOD_MENU}，有工位按工位、有 refs 按 refs，否则整店；
 *       桌面信号没有 refs 是外带的变化，只发给店员端（{@link #STAFF}）。</li>
 * </ul>
 *
 * <p>模块没开时发送工具什么也不做，行为与原来完全一样。发送工具自己在事务提交后发、从不抛。
 */
public class RealtimeFoodDeviceRefresh implements FoodDeviceRefresh {

    private static final Logger log = LoggerFactory.getLogger(RealtimeFoodDeviceRefresh.class);
    static final String SOURCE = "FOOD";
    /** 登记表的目标上限；超了按整店发（信号多推无害） */
    private static final int LIMIT = 50;

    /** 收桌面信号的店员端；顾客的连接只收自己认领的单与桌，不跟着整店的外带刷新 */
    private static final String[] STAFF = {RealtimeClients.CASHIER_POS, RealtimeClients.WAITER_POS,
            RealtimeClients.MERCHANT_APP};

    private final FoodDeviceRefresh delegate;
    private final RealtimeNotifier notifier;

    public RealtimeFoodDeviceRefresh(FoodDeviceRefresh delegate, RealtimeNotifier notifier) {
        this.delegate = delegate;
        this.notifier = notifier;
    }

    public FoodDeviceRefresh delegate() {
        return delegate;
    }

    @Override
    public void signal(Signal signal) {
        delegate.signal(signal);
        if (signal == null) return;
        try {
            var notice = notice(signal);
            if (notice != null) notifier.send(notice);
        } catch (RuntimeException e) {
            log.warn("[food] realtime refresh not sent kind={} cause={}", signal.kind(), e.getClass().getSimpleName());
        }
    }

    @Override
    public AutoCloseable listen(Consumer<Signal> listener) {
        return delegate.listen(listener);
    }

    static RealtimeNotice notice(Signal s) {
        String biz = switch (s.kind()) {
            case KITCHEN -> RealtimeBiz.FOOD_KITCHEN;
            case STATION -> RealtimeBiz.FOOD_STATION;
            case QUEUE -> RealtimeBiz.FOOD_QUEUE;
            case TABLE -> RealtimeBiz.FOOD_TABLE;
            case MENU -> RealtimeBiz.FOOD_MENU;
            default -> null;
        };
        if (biz == null) return null;
        RealtimeTarget target = RealtimeTarget.store();
        if (TABLE.equals(s.kind()) && s.refs().isEmpty())
            target = RealtimeTarget.store(STAFF);
        else if (TABLE.equals(s.kind()) && s.refs().size() <= LIMIT)
            target = RealtimeTarget.refs(s.refs());
        else if ((KITCHEN.equals(s.kind()) || STATION.equals(s.kind())) && !s.stationNos().isEmpty()
                && s.stationNos().size() <= LIMIT)
            target = RealtimeTarget.stations(s.stationNos());
        return RealtimeNotice.signal(BizKey.next(BizKey.EVENT), biz, SOURCE, s.entityNo(), s.storeNo(), target);
    }
}
