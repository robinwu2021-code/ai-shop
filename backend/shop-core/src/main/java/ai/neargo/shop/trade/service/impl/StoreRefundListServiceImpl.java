package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageBounds;
import ai.neargo.shop.common.time.DayRange;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.trade.mapper.StoreRefundListMapper;
import ai.neargo.shop.trade.payment.OrderPaymentTimes;
import ai.neargo.shop.trade.payment.StoreRefundCodes.State;
import ai.neargo.shop.trade.service.StoreRefundListService;
import ai.neargo.shop.trade.support.StoreCalendars;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Base64;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

@Service
public class StoreRefundListServiceImpl implements StoreRefundListService {

    private static final int MAX_SIZE = 50;

    private final StoreRefundListMapper refunds;
    private final StoreCalendars calendars;
    private final MerchantQueryPort merchants;

    public StoreRefundListServiceImpl(StoreRefundListMapper refunds, StoreCalendars calendars, MerchantQueryPort merchants) {
        this.refunds = refunds;
        this.calendars = calendars;
        this.merchants = merchants;
    }

    @Override
    public Page page(String entityNo, String storeNo, Query q) {
        var states = q.states() == null || q.states().isEmpty() ? null : q.states();
        if (states != null && !State.URGENT_FIRST.containsAll(states)) throw BizException.of(ErrorCode.BAD_REQUEST);
        DayRange days = calendars.of(entityNo).range(q.from(), q.to());
        if (days.last().isBefore(days.first())
                || days.first().plusDays(OfflineRecordServiceImpl.MAX_RANGE_DAYS).isBefore(days.last())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        var after = q.cursor() == null || q.cursor().isBlank() ? null : decode(q.cursor());
        int size = PageBounds.size(q.size(), MAX_SIZE);
        var takenOver = takenOver(entityNo, storeNo, days);
        // 主体与门店已写在条件里
        var heads = unscoped(() -> refunds.page(entityNo, storeNo, days, null, takenOver, states,
                after == null ? null : after.at(), after == null ? null : after.refundNo(), size + 1));
        boolean more = heads.size() > size;
        if (more) heads = heads.subList(0, size);
        if (heads.isEmpty()) return new Page(List.of(), null);
        var nos = heads.stream().map(StoreRefundListMapper.Head::refundNo).toList();
        var legs = unscoped(() -> refunds.legs(entityNo, storeNo, null, nos, takenOver)).stream()
                .collect(Collectors.groupingBy(StoreRefundListMapper.Leg::refundNo));
        var operators = legs.values().stream().map(l -> l.getFirst().operatorNo()).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        var names = operators.isEmpty() ? Map.<String, String>of() : merchants.staffDisplayNames(entityNo, operators);
        var rows = heads.stream().map(h -> row(h, legs.get(h.refundNo()), names)).toList();
        return new Page(rows, more ? encode(heads.getLast()) : null);
    }

    /**
     * 失败、但已由后一次退款接手的那些笔，列表不再列。只在读的时候认，记录与失败原因都还在库里
     * （TDD-售后退款走统一退款单 §2.11、§2.15）。
     */
    private Set<Long> takenOver(String entityNo, String storeNo, DayRange days) {
        return unscoped(() -> refunds.retried(entityNo, storeNo, days)).stream()
                .filter(r -> r.afterSaleNo() != null
                        || !ServiceLineRefunds.differentLines(r.refundLines(), r.laterLines()))
                .map(StoreRefundListMapper.Retried::id).collect(Collectors.toSet());
    }

    @Override
    public Map<String, PaySource> paySources(String entityNo, Collection<String> refundNos) {
        if (refundNos.isEmpty()) return Map.of();
        return unscoped(() -> refunds.payRefunds(entityNo, refundNos)).stream().collect(Collectors.toMap(
                StoreRefundListMapper.PayRefund::refundNo, r -> new PaySource(r.storeOrderNo(), r.payOrderNo()),
                (first, same) -> first));
    }

    private static Row row(StoreRefundListMapper.Head head, List<StoreRefundListMapper.Leg> legs, Map<String, String> names) {
        var first = legs.getFirst();
        var done = legs.stream().map(StoreRefundListServiceImpl::finishedAt).toList();
        return new Row(head.refundNo(), first.origin(), first.storeOrderNo(), first.afterSaleNo(),
                legs.stream().mapToLong(StoreRefundListMapper.Leg::amountMinor).sum(), first.currency(), head.state(),
                first.operatorNo(), first.operatorNo() == null ? null : names.get(first.operatorNo()),
                millis(head.requestedAt()),
                done.contains(null) ? null : done.stream().max(Long::compare).orElseThrow(),
                legs.stream().map(StoreRefundListServiceImpl::leg).toList());
    }

    private static Leg leg(StoreRefundListMapper.Leg l) {
        return new Leg(l.kind(), StoreOrderRefundServiceImpl.methodOf(l.kind(), l.method(), l.payChannel()), l.payOrderNo(),
                l.amountMinor(), l.state(), l.failCode(),
                State.FAILED.equals(l.state()) ? RefundFailMessages.of(l.failCode()) : null);
    }

    /** 三处记法不同：退款单是毫秒，终端退款与建行时间同一时区，流水是 UTC */
    private static Long finishedAt(StoreRefundListMapper.Leg l) {
        if (l.finishedMillis() != null) return l.finishedMillis();
        if (l.settledAt() != null) return millis(l.settledAt());
        return l.receivedAt() == null ? null : Long.valueOf(OrderPaymentTimes.instant(l.receivedAt()).toEpochMilli());
    }

    private static long millis(LocalDateTime stored) {
        return stored.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    private static <T> T unscoped(Supplier<T> query) {
        return DataScopeContext.executeWithoutScope(query::get);
    }

    private record After(LocalDateTime at, String refundNo) { }

    private static String encode(StoreRefundListMapper.Head last) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString((millis(last.requestedAt()) + ":" + last.refundNo()).getBytes(StandardCharsets.UTF_8));
    }

    private static After decode(String cursor) {
        try {
            String[] p = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split(":", 2);
            return new After(LocalDateTime.ofInstant(Instant.ofEpochMilli(Long.parseLong(p[0])), ZoneId.systemDefault()), p[1]);
        } catch (RuntimeException bad) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }
}
