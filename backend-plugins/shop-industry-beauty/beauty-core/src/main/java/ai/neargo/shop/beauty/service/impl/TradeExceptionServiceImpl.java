package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.dto.TradeExceptionVO;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.ServiceSubmissionAccess;
import ai.neargo.shop.beauty.service.TradeExceptionService;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** 待办由现有状态查出来，不另存；只读，不刷新送审行。「退了款没收尾」与恢复任务重试用同一个查询。 */
public final class TradeExceptionServiceImpl implements TradeExceptionService {
    private static final Logger log = LoggerFactory.getLogger(TradeExceptionServiceImpl.class);
    private static final int LIMIT = 100;

    private final AppointmentPersistence db;
    private final ServiceSubmissionAccess access;
    private final BeautyMappers.ServiceSubmissionMapper submissions;
    private final ObjectProvider<IndustryStoreOrderPort> storeOrders;
    private final Clock clock;

    public TradeExceptionServiceImpl(AppointmentPersistence db, ServiceSubmissionAccess access,
            BeautyMappers.ServiceSubmissionMapper submissions, ObjectProvider<IndustryStoreOrderPort> storeOrders,
            Clock clock) {
        this.db = db;
        this.access = access;
        this.submissions = submissions;
        this.storeOrders = storeOrders;
        this.clock = clock;
    }

    @Override
    public List<TradeExceptionVO> list(String entity, String store, String actor) {
        access.authorize(entity, store, actor, false, false);
        var now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        var unused = db.read(() -> submissions.selectPaidUnused(entity, store, null, LIMIT));
        var unsettled = db.read(() -> submissions.selectRefundUnsettled(entity, store, null, now, LIMIT));
        var unusedNos = unused.stream().map(BtyServiceSubmission::getSubmissionNo).collect(Collectors.toSet());
        return Stream.concat(unused.stream(), unsettled.stream())
                .sorted(Comparator.comparing(BtyServiceSubmission::getId).reversed()).limit(LIMIT)
                .map(row -> unusedNos.contains(row.getSubmissionNo()) ? unused(row) : unsettled(row, now))
                .filter(Objects::nonNull).toList();
    }

    /** 一条要通知店长的异常。 */
    record Unhandled(BtyServiceSubmission row, boolean unused) { }

    /** 各店现在还没处理的，与 {@link #list} 同一口径；{@code observedBefore}（UTC）之后才核对过的先不算，可能正在收尾。 */
    List<Unhandled> unhandled(LocalDateTime observedBefore) {
        var now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        var unused = db.read(() -> submissions.selectPaidUnused(null, null, observedBefore, LIMIT));
        var unsettled = db.read(() -> submissions.selectRefundUnsettled(null, null, observedBefore, now, LIMIT));
        return Stream.concat(unused.stream().filter(row -> !handled(order(row))).map(row -> new Unhandled(row, true)),
                unsettled.stream().map(row -> new Unhandled(row, false))).toList();
    }

    /** 零售那边已不是已付、或已退过一部分的不列：门店处理过了。 */
    private static boolean handled(IndustryStoreOrderPort.View order) {
        return order != null
                && (!IndustryStoreOrderPort.View.PAID.equals(order.status()) || order.refundedMinor() > 0);
    }

    private TradeExceptionVO unused(BtyServiceSubmission row) {
        var order = order(row);
        return handled(order) ? null : view(TradeExceptionVO.PAID_UNUSED, row, order, null);
    }

    private TradeExceptionVO unsettled(BtyServiceSubmission row, LocalDateTime now) {
        return view(TradeExceptionVO.REFUND_UNSETTLED, row, order(row),
                db.read(() -> submissions.selectHeldSlot(row.getEntityNo(), row.getSubmissionNo(), now)));
    }

    /** 零售暂时查不到时照样列出，只是没有金额。 */
    private IndustryStoreOrderPort.View order(BtyServiceSubmission row) {
        try {
            return storeOrders.getObject().get(row.getEntityNo(), row.getStoreNo(), row.getStoreOrderNo());
        } catch (RuntimeException unavailable) {
            log.warn("[beauty-trade-exception] 门店订单 {} 的金额暂时查不到：{}", row.getStoreOrderNo(),
                    unavailable.toString());
            return null;
        }
    }

    private static TradeExceptionVO view(String kind, BtyServiceSubmission row, IndustryStoreOrderPort.View order,
            BeautyMappers.ServiceSubmissionMapper.HeldSlot slot) {
        return new TradeExceptionVO(kind, row.getStoreOrderNo(),
                slot != null && slot.appointmentNo() != null ? slot.appointmentNo() : row.getAppointmentNo(),
                row.getWorkOrderNo(), order == null ? null : order.currency(),
                order == null ? null : order.paidMinor(), order == null ? null : order.refundedMinor(),
                slot == null ? null : instant(slot.startAt()), slot == null ? null : instant(slot.endAt()),
                instant(row.getTradeObservedAt()));
    }

    private static Instant instant(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC);
    }
}
