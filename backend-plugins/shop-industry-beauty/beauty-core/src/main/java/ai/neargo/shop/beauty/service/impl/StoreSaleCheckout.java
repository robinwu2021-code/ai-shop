package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.booking.BeautyBooking;
import ai.neargo.shop.beauty.dto.ServiceSubmissionVO;
import ai.neargo.shop.beauty.dto.StoreOrderVO;
import ai.neargo.shop.beauty.dto.SubmissionTaskVO;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.Action;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtySourceAllocationGuard;
import ai.neargo.shop.beauty.entity.BtyTradeBinding;
import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.service.impl.ServiceSubmissionServiceImpl.FrozenTask;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.product.ServiceProductFactsPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.CounterCustomerRef;
import ai.neargo.shop.spi.user.MerchantQueryPort;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 美业插件内：一次送审对应一张零售门店销售单（TDD-美业结账改走零售门店订单 规则 1–3、8，评审修订 R1、R6–R8）。
 *
 * <p>顺序固定：行业库事务 1 写送审行（{@link #accept}，在送审服务锁工单与任务的同一个事务里，交易进度 {@code PLACING}）
 * → <b>事务外</b>取门店价、调零售建单 → 行业库事务 2 建仲裁、插 {@code STORE_SALE} 绑定、把任务推到新绑定版本、交易进度前进。
 * 零售确定性拒绝记 {@code REJECTED}（任务保持未结）；超时、连接失败等结果不明记 {@code UNKNOWN}，由同键重送或恢复任务
 * 用同一 {@code clientOrderNo} 再调（零售送回原单）。调零售都在事务外。
 */
public final class StoreSaleCheckout {
    private static final Logger log = LoggerFactory.getLogger(StoreSaleCheckout.class);
    /** 送审行冻结命令的版本：零售门店订单送审。 */
    public static final int SCHEMA_VERSION = 4;
    /** 零售行业策略表里的行业；门店订单事件按它认领美业的单。 */
    public static final String CALLER = "BEAUTY";
    /** 美业到店服务的履约方式。 */
    static final String FULFILLMENT = "STORE_VERIFY";
    /** 没有店员的调用（恢复任务、按需刷新）记的操作人。 */
    static final String SYSTEM = "SYSTEM";
    private static final String UOM = "COUNT";
    private static final String RECOVERY_ACTION = "READ_ORIGINAL";
    /** 恢复任务：建单中、结果不明、取消中的送审行，观察后过这么久才再推（规则 8；给在途的那一次留时间）。 */
    static final Duration PLACING_GRACE = Duration.ofSeconds(30);
    /** 恢复任务：待付的送审行多久向零售查一次（规则 8；付款事件丢了的兜底）。 */
    static final Duration AWAITING_POLL = Duration.ofMinutes(5);
    /** 恢复任务一轮最多推几行。 */
    static final int RECOVERY_BATCH = 100;
    /** 全额退款释放资源占用时记的原因（{@code rsv_booking.termination_reason}）。 */
    static final String REFUND_RELEASE = "STORE_ORDER_REFUNDED";
    /** 恢复任务再取消一张「取消中」的单时给零售的原因。 */
    static final String CANCEL_RETRY = "BEAUTY_CANCEL_RETRY";
    /** 零售以业务码拒绝、但属于「稍后再试」的：仍记结果不明，不算确定性拒绝。 */
    private static final Set<ErrorCode> TRANSIENT = Set.of(ErrorCode.REQUEST_IN_PROGRESS,
            ErrorCode.TOO_MANY_REQUESTS, ErrorCode.CHECKOUT_DEPENDENCY_UNAVAILABLE,
            ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE);
    /** 零售门店订单对外状态 → 送审行交易进度。 */
    private static final Map<String, String> RETAIL_STATES = Map.of(
            IndustryStoreOrderPort.View.AWAITING_PAYMENT, TradeState.AWAITING_PAYMENT,
            IndustryStoreOrderPort.View.PAID, TradeState.PAID,
            IndustryStoreOrderPort.View.CANCELLED, TradeState.CANCELLED,
            IndustryStoreOrderPort.View.REFUNDED, TradeState.REFUNDED);

    private final AppointmentPersistence db;
    private final ServiceSubmissionQuery query;
    private final BeautyMappers.WorkOrderMapper orders;
    private final BeautyMappers.ServiceTaskMapper tasks;
    private final BeautyMappers.ServiceSubmissionMapper submissions;
    private final BeautyMappers.TradeBindingMapper bindings;
    private final BeautyMappers.SourceAllocationGuardMapper guards;
    private final ObjectProvider<IndustryStoreOrderPort> storeOrders;
    private final ObjectProvider<ServiceProductFactsPort> products;
    private final ObjectProvider<MerchantQueryPort> merchants;
    private final ObjectProvider<MarketPort> markets;
    private final Clock clock;

    public StoreSaleCheckout(
            AppointmentPersistence db,
            ServiceSubmissionQuery query,
            BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.ServiceSubmissionMapper submissions,
            BeautyMappers.TradeBindingMapper bindings,
            BeautyMappers.SourceAllocationGuardMapper guards,
            ObjectProvider<IndustryStoreOrderPort> storeOrders,
            ObjectProvider<ServiceProductFactsPort> products,
            ObjectProvider<MerchantQueryPort> merchants,
            ObjectProvider<MarketPort> markets,
            Clock clock) {
        this.db = db;
        this.query = query;
        this.orders = orders;
        this.tasks = tasks;
        this.submissions = submissions;
        this.bindings = bindings;
        this.guards = guards;
        this.storeOrders = storeOrders;
        this.products = products;
        this.merchants = merchants;
        this.markets = markets;
        this.clock = clock;
    }

    /**
     * 送审行的冻结命令（{@code frozen_command}，schemaVersion = 4）：送审时选定的任务与顾客；行与价不冻结（价格归零售，
     * 每次建单按门店现价，零售再比一次）。
     *
     * @param customerKind 柜台顾客：{@code USER} 会员（{@code memberNo} 记为订单买家）或临客（没有买家）
     */
    public record Frozen(
            int schemaVersion,
            String namespaceHash,
            String keyHash,
            String realm,
            String subjectKind,
            String actorNo,
            long originalScopeRevision,
            long targetScopeRevision,
            String customerKind,
            String memberNo,
            List<FrozenTask> tasks) {
        public Frozen {
            tasks = List.copyOf(tasks);
        }

        public List<String> taskNos() {
            return tasks.stream().map(FrozenTask::taskNo).toList();
        }
    }

    /** 写送审行所需的上下文：送审服务在事务 1 里已锁住工单与任务、核过版本。 */
    public record SubmissionContext(
            String entityNo,
            String storeNo,
            String workOrderNo,
            String submissionNo,
            String actorNo,
            String realm,
            String subjectKind,
            String namespaceHash,
            String keyHash,
            String payloadHash,
            long originalScopeRevision,
            long targetScopeRevision) {}

    /** H5 预约的应付与付款状态（S10 定形）。 */
    public record PaymentVO(String storeOrderNo, String tradeState, String currency, long dueMinor, long paidMinor) {}

    /** H5 预约的付款链接（S10 定形）。 */
    public record PaymentLinkVO(String storeOrderNo, String payUrl, java.time.OffsetDateTime expireAt) {}

    // ------------------------------------------------------------------ 柜台送审（S3）

    /**
     * 事务 1 的最后一步（调用者的行业库事务内）：写送审行，{@code status=BOUND}、交易进度 {@code PLACING}、不进旧恢复扫描。
     */
    public BtyServiceSubmission accept(SubmissionContext ctx, List<FrozenTask> selected, CounterCustomerRef customer) {
        var frozen = new Frozen(SCHEMA_VERSION, ctx.namespaceHash(), ctx.keyHash(), ctx.realm(), ctx.subjectKind(),
                ctx.actorNo(), ctx.originalScopeRevision(), ctx.targetScopeRevision(), customer.kind(),
                customer.memberNo(), selected);
        var row = new BtyServiceSubmission();
        row.setEntityNo(ctx.entityNo());
        row.setStoreNo(ctx.storeNo());
        row.setWorkOrderNo(ctx.workOrderNo());
        row.setSubmissionNo(ctx.submissionNo());
        row.setAction(Action.STORE_SALE);
        row.setRequestKeyHash(ctx.namespaceHash());
        row.setPayloadHash(ctx.payloadHash());
        row.setFrozenCommand(db.json.writeValueAsString(frozen));
        row.setStatus(BtyServiceSubmission.STATUS_BOUND);
        row.setTradeState(TradeState.PLACING);
        // 交易进度的时刻一律记 UTC（恢复任务按它挑到期的行；审计列的时区随进程，不能拿来比）
        row.setTradeObservedAt(now());
        submissions.insert(row);
        return row;
    }

    /**
     * 把已写下的送审行推到它的门店订单并返回投影：还在建单（{@code PLACING}/{@code UNKNOWN}）就用同一
     * {@code clientOrderNo} 调零售建单并绑定；已过建单的只读。首次送审、同键重送、手动恢复都走这里。必须在事务外调用。
     */
    public ServiceSubmissionVO place(BtyServiceSubmission accepted, String actorNo) {
        return view(drive(accepted.getEntityNo(), accepted.getStoreNo(), accepted.getSubmissionNo(), actorNo));
    }

    /**
     * 恢复任务用（规则 8）：{@code PLACING}/{@code UNKNOWN} 按规则 1 重调建单再绑定；{@code CANCELLING} 先再向零售取消一次
     * （R10，仍在收款就留着下一轮）；{@code AWAITING_PAYMENT}/{@code CANCELLING} 再向零售查一次刷新；其余进度不动。
     * 必须在事务外调用。
     *
     * @return 这一次交易进度有没有前进
     */
    public boolean recover(String entityNo, String submissionNo) {
        var row = db.read(() -> submissions.selectOne(Wrappers.<BtyServiceSubmission>lambdaQuery()
                .eq(BtyServiceSubmission::getTenantNo, BeautyTenant.NO)
                .eq(BtyServiceSubmission::getEntityNo, entityNo)
                .eq(BtyServiceSubmission::getSubmissionNo, submissionNo)
                .in(BtyServiceSubmission::getAction, Action.TRADE)));
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        String before = row.getTradeState();
        String after;
        if (placing(before)) {
            if (!Action.STORE_SALE.equals(row.getAction())) {
                // TODO S10：预约送审行按预约项出行（规则 9），建单恢复随 placeForAppointment 一起实现
                throw new UnsupportedOperationException("TODO S10: appointment prepay placement recovery");
            }
            after = drive(entityNo, row.getStoreNo(), submissionNo, SYSTEM).getTradeState();
        } else if (TradeState.AWAITING_PAYMENT.equals(before) || TradeState.CANCELLING.equals(before)) {
            if (TradeState.CANCELLING.equals(before)) retryCancel(row);
            after = refresh(entityNo, row.getStoreNo(), row.getStoreOrderNo());
        } else {
            return false;
        }
        return !before.equals(after);
    }

    /**
     * 向零售查一次这张门店订单，按它前进送审行的交易进度（开工闸门、恢复任务用；规则 4、5）：待付、已付只记进度与已收；
     * 已取消、已退款交给 {@link #onCancelled}、{@link #onRefunded}（它们还要放开或作废任务）。必须在任何行业库事务之外调用。
     *
     * @return 刷新后的交易进度
     */
    public String refresh(String entityNo, String storeNo, String storeOrderNo) {
        var order = storeOrders.getObject().get(entityNo, storeNo, storeOrderNo);
        String target = tradeState(order);
        if (TradeState.CANCELLED.equals(target) || TradeState.REFUNDED.equals(target)) {
            if (!target.equals(byStoreOrder(entityNo, storeNo, storeOrderNo).getTradeState())) {
                if (TradeState.CANCELLED.equals(target)) onCancelled(entityNo, storeOrderNo);
                else onRefunded(entityNo, storeOrderNo, true);
            }
            return byStoreOrder(entityNo, storeNo, storeOrderNo).getTradeState();
        }
        return db.industryTx(() -> {
            var row = submissions.selectByStoreOrderForUpdate(entityNo, storeOrderNo);
            AppointmentPersistence.require(row != null && storeNo.equals(row.getStoreNo()));
            if (target.equals(row.getTradeState())) {
                submissions.observeTrade(entityNo, row.getSubmissionNo(), target, order.paidMinor(), now(), SYSTEM);
            } else {
                submissions.advanceTrade(entityNo, row.getSubmissionNo(), row.getTradeState(), target, storeOrderNo,
                        order.paidMinor(), null, now(), SYSTEM);
            }
            return submissions.selectByStoreOrder(entityNo, storeOrderNo).getTradeState();
        });
    }

    // ------------------------------------------------------------------ 付款结果（S4）

    /**
     * 规则 4：{@code STORE_ORDER_PAID}。按门店订单号找送审行（找不到是旧单，忽略），前进到 {@code PAID} 并记已收
     * （载荷自带金额，不回查零售）。重复或过期的事件不前进，即幂等。必须在事务外调用。
     *
     * @param paidMinor 门店订单付清时的应付（{@code StoreOrderPaid.payAmount}）
     */
    public void onPaid(String entityNo, String storeOrderNo, long paidMinor) {
        if (find(entityNo, storeOrderNo) == null) return;
        db.industryTx(() -> {
            var row = submissions.selectByStoreOrderForUpdate(entityNo, storeOrderNo);
            submissions.advanceTrade(entityNo, row.getSubmissionNo(), row.getTradeState(), TradeState.PAID,
                    storeOrderNo, paidMinor, null, now(), SYSTEM);
            return null;
        });
    }

    /**
     * 规则 6：{@code STORE_ORDER_CANCELLED}。送审行前进到 {@code CANCELLED}；绑定这张单（任务当前绑定版本）且未开工的任务
     * 推到没有绑定行的新版本，回到未结、可再送审；已开工的不动。仲裁行的分配原样留作历史：它只属于这张单的这一行，
     * 单已取消，再送审建的是新单、新仲裁行，不会被它挡住。重复事件不前进，什么都不做。必须在事务外调用。
     */
    public void onCancelled(String entityNo, String storeOrderNo) {
        if (find(entityNo, storeOrderNo) == null) return;
        db.industryTx(() -> {
            var row = submissions.selectByStoreOrderForUpdate(entityNo, storeOrderNo);
            if (submissions.advanceTrade(entityNo, row.getSubmissionNo(), row.getTradeState(), TradeState.CANCELLED,
                    storeOrderNo, null, null, now(), SYSTEM) == 0) return null;
            if (row.getWorkOrderNo() == null) return null;
            var root = orders.selectScopedForUpdate(entityNo, row.getStoreNo(), row.getWorkOrderNo());
            if (root == null) return null;
            boolean released = false;
            for (var task : lockBoundTasks(row)) {
                if (!unstarted(task)) continue;
                if (tasks.advanceToEmptyBinding(entityNo, row.getStoreNo(), task.getTaskNo(), task.getVersion(),
                        task.getBindingRevision(), SYSTEM, now()) == 1) {
                    released = true;
                } else {
                    log.warn("[beauty-store-sale] 门店订单 {} 已取消，任务 {} 所在工单已冻结或已结束，保持原绑定",
                            storeOrderNo, task.getTaskNo());
                }
            }
            if (released) {
                AppointmentPersistence.require(orders.touchSourceBinding(entityNo, row.getStoreNo(),
                        root.getWorkOrderNo(), root.getVersion(), root.getScopeRevision(), SYSTEM, now()) == 1);
            }
            return null;
        });
    }

    /**
     * 规则 7：{@code STORE_ORDER_REFUNDED}。部分退款只记零售已收的观察值（向零售查一次）。全额退款：送审行前进到
     * {@code REFUNDED}（付款事件丢了的先补记 {@code PAID}）；绑定这张单、未开工的任务作废；工单因此没有剩余任务时取消
     * 预约、释放资源占用（BTY-N02）。预约线上付的送审行还没到店（没有工单）时直接取消预约、释放占用。已开工的任务不动
     * （部分退款与已做部分归售后，第二期）。仲裁行同 {@link #onCancelled} 留作历史。重复事件不前进，什么都不做。
     * 必须在事务外调用。
     */
    public void onRefunded(String entityNo, String storeOrderNo, boolean full) {
        var seen = find(entityNo, storeOrderNo);
        if (seen == null) return;
        if (!full) {
            if (!TradeState.terminal(seen.getTradeState())) refresh(entityNo, seen.getStoreNo(), storeOrderNo);
            return;
        }
        String store = seen.getStoreNo();
        // 锁序：送审行 → 预约 → 工单 → 任务（与绑定、开工的锁序一致）；预约号不变，事务外先读出来
        var workOrder = seen.getWorkOrderNo() == null ? null
                : db.read(() -> orders.selectScoped(entityNo, store, seen.getWorkOrderNo()));
        String appointmentNo = workOrder == null ? seen.getAppointmentNo() : workOrder.getAppointmentNo();
        db.industryTx(() -> {
            var row = submissions.selectByStoreOrderForUpdate(entityNo, storeOrderNo);
            String state = row.getTradeState();
            if (!placing(state) && TradeState.canAdvance(state, TradeState.PAID)
                    && submissions.advanceTrade(entityNo, row.getSubmissionNo(), state, TradeState.PAID,
                            storeOrderNo, null, null, now(), SYSTEM) == 1) {
                state = TradeState.PAID;
            }
            if (submissions.advanceTrade(entityNo, row.getSubmissionNo(), state, TradeState.REFUNDED, storeOrderNo,
                    null, null, now(), SYSTEM) == 0) return null;
            var appointment = appointmentNo == null ? null
                    : db.roots.selectScopedForUpdate(entityNo, store, appointmentNo);
            if (row.getWorkOrderNo() == null) {
                // 预约线上付、还没到店开单（规则 12）
                if (appointment != null && BtyAppointment.CONFIRMED.equals(appointment.getStatus())) {
                    cancelAppointment(appointment);
                }
                return null;
            }
            var root = orders.selectScopedForUpdate(entityNo, store, row.getWorkOrderNo());
            if (root == null) return null;
            boolean voided = false;
            for (var task : lockBoundTasks(row)) {
                if (!unstarted(task)) continue;
                if (tasks.voidUnstarted(entityNo, store, task.getTaskNo(), task.getVersion(),
                        task.getBindingRevision(), SYSTEM, now()) == 1) {
                    voided = true;
                } else {
                    log.warn("[beauty-store-sale] 门店订单 {} 已全额退款，任务 {} 所在工单已冻结或已结束，未作废",
                            storeOrderNo, task.getTaskNo());
                }
            }
            // 工单没有剩余任务（全部作废，从没开过工）：预约取消、占用释放。有已完工的由开工完工那条链收口
            if (voided && appointment != null && BtyAppointment.ARRIVED.equals(appointment.getStatus())
                    && tasks.selectForWorkOrder(entityNo, store, root.getWorkOrderNo()).stream()
                            .allMatch(task -> BtyServiceTask.VOIDED.equals(task.getStatus()))) {
                cancelAppointment(appointment);
            }
            return null;
        });
    }

    /**
     * 恢复任务一轮（规则 8）：挑出到期的送审行——建单中、结果不明、取消中的观察后超过 30 秒，待付的超过 5 分钟——逐行
     * {@link #recover}。一行失败不影响其余行。必须在事务外调用。
     */
    public RecoveryRound recoverDue() {
        var now = now();
        var due = db.read(() -> submissions.selectTradeDue(now.minus(PLACING_GRACE), now.minus(AWAITING_POLL),
                RECOVERY_BATCH));
        int advanced = 0, failed = 0;
        for (var row : due) {
            try {
                if (recover(row.getEntityNo(), row.getSubmissionNo())) advanced++;
            } catch (RuntimeException failure) {
                failed++;
                log.warn("[beauty-store-sale] 恢复送审 {}（{}）失败：{}", row.getSubmissionNo(), row.getTradeState(),
                        failure.toString());
            }
        }
        return new RecoveryRound(due.size(), advanced, failed);
    }

    /** 恢复任务一轮的结果：挑到几行、几行前进了、几行失败。 */
    public record RecoveryRound(int examined, int advanced, int failed) {}

    // ------------------------------------------------------------------ H5 预约（S10、S11）

    /** 规则 9，幂等。 */
    public PaymentVO placeForAppointment(String entityNo, String storeNo, String appointmentNo, String memberNo) {
        throw new UnsupportedOperationException("TODO S10: appointment prepay placement");
    }

    /** 规则 10。 */
    public PaymentLinkVO link(String entityNo, String storeNo, String appointmentNo, String memberNo, String key) {
        throw new UnsupportedOperationException("TODO S10: appointment payment link");
    }

    /** 规则 11。 */
    public void bindAppointmentOrder(String entityNo, String storeNo, String workOrderNo) {
        throw new UnsupportedOperationException("TODO S11: bind appointment store order at arrival");
    }

    /** 规则 12。 */
    public void reverseAppointment(String entityNo, String storeNo, String appointmentNo, String reason) {
        throw new UnsupportedOperationException("TODO S10: appointment reversal");
    }

    // ------------------------------------------------------------------ 查询

    /** 送审行的冻结命令（零售门店订单送审）。 */
    public Frozen frozen(BtyServiceSubmission row) {
        var frozen = db.json.readValue(row.getFrozenCommand(), Frozen.class);
        AppointmentPersistence.require(frozen != null && frozen.schemaVersion() == SCHEMA_VERSION
                && frozen.namespaceHash().equals(row.getRequestKeyHash()));
        return frozen;
    }

    /** 只读投影：本地送审行 + 零售那张单的现状（{@code GET} 不写库）。必须在事务外调用。 */
    public ServiceSubmissionVO view(BtyServiceSubmission row) {
        var frozen = frozen(row);
        var order = row.getStoreOrderNo() == null ? null
                : storeOrders.getObject().get(row.getEntityNo(), row.getStoreNo(), row.getStoreOrderNo());
        var currentTasks = query.root(row.getEntityNo(), row.getStoreNo(), row.getWorkOrderNo()).tasks();
        var currentBindings = db.read(() ->
                bindings.selectCurrentForWorkOrder(row.getEntityNo(), row.getStoreNo(), row.getWorkOrderNo()));
        var taskViews = frozen.tasks().stream().map(task -> {
            var current = currentTasks.stream().filter(t -> t.getTaskNo().equals(task.taskNo())).findFirst()
                    .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
            var binding = currentBindings.stream().filter(b -> b.getTaskNo().equals(task.taskNo())
                    && b.getSubmissionNo().equals(row.getSubmissionNo())).findFirst().orElse(null);
            return new SubmissionTaskVO(task.taskNo(), task.skuNo(), task.definitionVersionNo(), task.qty(),
                    task.uom(), current.getVersion(), current.getBindingRevision(),
                    binding == null ? task.clientLineRef() : binding.getSourceLineRef(),
                    binding == null ? "UNBOUND" : "BOUND_OBSERVED");
        }).toList();
        String state = row.getTradeState();
        String status = placing(state) ? BtyServiceTask.SOURCE_PENDING
                : TradeState.REJECTED.equals(state) ? BtyServiceSubmission.STATUS_REJECTED
                : BtyServiceSubmission.STATUS_BOUND;
        List<String> blocking = row.getFailureCode() != null ? List.of(row.getFailureCode())
                : TradeState.AWAITING_PAYMENT.equals(state) || TradeState.PAID.equals(state) ? List.of()
                : List.of(state);
        return new ServiceSubmissionVO(row.getSubmissionNo(), row.getWorkOrderNo(), row.getAction(),
                row.getVersion(), frozen.originalScopeRevision(), frozen.targetScopeRevision(), status, state,
                null, null, null, null, null, taskViews, RECOVERY_ACTION, blocking, null, state,
                order == null ? null : new StoreOrderVO(order.storeOrderNo(), order.status(), order.currency(),
                        order.totalMinor(), order.paidMinor()));
    }

    static boolean placing(String tradeState) {
        return TradeState.PLACING.equals(tradeState) || TradeState.UNKNOWN.equals(tradeState);
    }

    // ------------------------------------------------------------------ 建单与绑定

    /** 还在建单的就调零售建单（事务外）再绑定；其余原样返回。 */
    private BtyServiceSubmission drive(String entity, String store, String number, String actor) {
        var row = db.read(() -> submissions.selectScoped(entity, store, number));
        if (!placing(row.getTradeState())) return row;
        var frozen = frozen(row);
        IndustryStoreOrderPort.View order;
        try {
            order = storeOrders.getObject().create(createCommand(row, frozen, actor));
        } catch (BizException refused) {
            if (TRANSIENT.contains(refused.errorCode())) return unknown(row, refused, actor);
            // 确定性拒绝（价不符、货号没了、停业等）：终态，任务保持未结，可另起一次送审
            return advance(row, TradeState.REJECTED, null, null, refused.errorCode().name(), actor);
        } catch (RuntimeException unknown) {
            // 超时、连接失败、服务端异常：结果不明，同一 clientOrderNo 再调会拿回原单
            return unknown(row, unknown, actor);
        }
        return bind(row, frozen, order, actor);
    }

    /** 规则 1、2：一次送审一张单；按 SKU 合并的行，门店价 × 数量。 */
    private IndustryStoreOrderPort.CreateCommand createCommand(BtyServiceSubmission row, Frozen frozen, String actor) {
        String entity = row.getEntityNo(), store = row.getStoreNo();
        var lines = new ArrayList<IndustryStoreOrderPort.Line>();
        lines(frozen).forEach((ref, selected) -> {
            String sku = selected.getFirst().skuNo();
            int quantity = quantity(selected).intValueExact();
            long price = products.getObject().get(entity, store, sku).priceMinor();
            lines.add(new IndustryStoreOrderPort.Line(ref, sku, null, quantity,
                    Math.multiplyExact(price, (long) quantity)));
        });
        String currency = markets.getObject().find(merchants.getObject().marketOf(entity))
                .filter(MarketPort.MarketBrief::enabled)
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND)).currency();
        return new IndustryStoreOrderPort.CreateCommand(entity, store, actor, CALLER, FULFILLMENT,
                row.getSubmissionNo(), row.getSubmissionNo(), currency, lines, 0, frozen.memberNo(), null);
    }

    /** 规则 3 的事务 2；绑不上（任务已作废、工单已关）就取消这张单，不留没人认的门店订单。 */
    private BtyServiceSubmission bind(BtyServiceSubmission row, Frozen frozen, IndustryStoreOrderPort.View order,
            String actor) {
        String target = tradeState(order);
        if (!TradeState.AWAITING_PAYMENT.equals(target) && !TradeState.PAID.equals(target)) {
            return advance(row, target, order.storeOrderNo(), order.paidMinor(), null, actor);
        }
        try {
            return db.industryTx(() -> bindLocked(row, frozen, order, target, actor));
        } catch (Blocked blocked) {
            return abandon(row, order, blocked.reason, actor);
        }
    }

    /** 锁序：送审行（同一送审的并发绑定在这里排队）→ 仲裁 → 工单 → 任务。 */
    private BtyServiceSubmission bindLocked(BtyServiceSubmission intent, Frozen frozen,
            IndustryStoreOrderPort.View order, String target, String actor) {
        String entity = intent.getEntityNo(), store = intent.getStoreNo(), number = intent.getSubmissionNo();
        String storeOrderNo = order.storeOrderNo();
        var row = submissions.selectScopedForUpdate(entity, store, number);
        if (!placing(row.getTradeState())) return row;
        var lines = lines(frozen);
        var lockedGuards = new TreeMap<String, BtySourceAllocationGuard>();
        for (var line : lines.entrySet()) {
            var guard = guards.selectSourceForUpdate(entity, BtyTradeBinding.SOURCE_STORE_ORDER, storeOrderNo,
                    line.getKey());
            if (guard == null) {
                guards.insertStoreSale(entity, BizKey.next("BTSG"), storeOrderNo, line.getKey(),
                        quantity(line.getValue()), UOM);
                guard = guards.selectSourceForUpdate(entity, BtyTradeBinding.SOURCE_STORE_ORDER, storeOrderNo,
                        line.getKey());
            }
            lockedGuards.put(line.getKey(), guard);
        }
        var root = orders.selectScopedForUpdate(entity, store, row.getWorkOrderNo());
        require(root != null && !root.getScopeFrozen()
                && List.of(BtyWorkOrder.OPEN, BtyWorkOrder.IN_SERVICE).contains(root.getStatus()),
                "WORK_ORDER_CHANGED");
        var locked = new ArrayList<BtyServiceTask>();
        for (var task : frozen.tasks().stream().sorted(Comparator.comparing(FrozenTask::taskNo)).toList()) {
            var current = tasks.selectScopedForUpdate(entity, store, task.taskNo());
            // 只看会改变「卖的是什么」的事实；指派技师等改了任务版本不妨碍绑定
            require(current != null
                    && row.getWorkOrderNo().equals(current.getWorkOrderNo())
                    && BtyServiceTask.PENDING.equals(current.getStatus())
                    && current.getStartedAt() == null
                    && current.getDoneQty().signum() == 0
                    && current.getVoidedQty().signum() == 0
                    && task.qty().compareTo(current.getQty()) == 0
                    && task.skuNo().equals(current.getSkuNo())
                    && current.getBindingRevision() == task.bindingRevision()
                    && TaskBindingState.unbound(current, bindings), "TASK_CHANGED");
            locked.add(current);
        }
        for (var line : lines.entrySet()) {
            var guard = lockedGuards.get(line.getKey());
            require(guards.allocateStoreSaleQuantity(entity, guard.getGuardNo(), guard.getVersion(),
                    quantity(line.getValue()), actor, now()) == 1, "SOURCE_QUANTITY_EXCEEDED");
        }
        for (var task : locked) {
            var selected = frozen.tasks().stream().filter(t -> t.taskNo().equals(task.getTaskNo())).findFirst()
                    .orElseThrow();
            long next = task.getBindingRevision() + 1;
            bindings.insertStoreSale(entity, BizKey.next("BTTB"), number, task.getTaskNo(), next, storeOrderNo,
                    selected.clientLineRef(), task.getQty(), task.getUom(),
                    lockedGuards.get(selected.clientLineRef()).getGuardNo());
            require(tasks.switchBindingRevision(entity, store, task.getTaskNo(), task.getVersion(),
                    task.getBindingRevision(), next, actor, now()) == 1, "TASK_CHANGED");
        }
        require(orders.touchSourceBinding(entity, store, root.getWorkOrderNo(), root.getVersion(),
                root.getScopeRevision(), actor, now()) == 1, "WORK_ORDER_CHANGED");
        AppointmentPersistence.require(submissions.advanceTrade(entity, number, row.getTradeState(), target,
                storeOrderNo, order.paidMinor(), null, now(), actor) == 1);
        return submissions.selectScopedForUpdate(entity, store, number);
    }

    /**
     * 零售已建单、本地却绑不上：取消那张单并记 {@code CANCELLED}；取消被拒（已有人在付或已付）就照零售的进度记下、
     * 不绑任务，由门店退款；取消结果不明则记结果不明，下一轮恢复再来。
     */
    private BtyServiceSubmission abandon(BtyServiceSubmission row, IndustryStoreOrderPort.View order, String reason,
            String actor) {
        log.warn("[beauty-store-sale] 送审 {} 绑不上门店订单 {}：{}，取消该单", row.getSubmissionNo(),
                order.storeOrderNo(), reason);
        try {
            var cancelled = storeOrders.getObject().cancel(row.getEntityNo(), row.getStoreNo(), actor,
                    order.storeOrderNo(), "BEAUTY_" + reason);
            return advance(row, tradeState(cancelled), cancelled.storeOrderNo(), cancelled.paidMinor(), reason, actor);
        } catch (BizException refused) {
            return advance(row, tradeState(order), order.storeOrderNo(), order.paidMinor(), reason, actor);
        } catch (RuntimeException unknown) {
            return unknown(row, unknown, actor);
        }
    }

    private BtyServiceSubmission unknown(BtyServiceSubmission row, RuntimeException cause, String actor) {
        log.warn("[beauty-store-sale] 送审 {} 建单结果不明，等恢复：{}", row.getSubmissionNo(), cause.toString());
        return advance(row, TradeState.UNKNOWN, null, null, null, actor);
    }

    /** 交易进度只前进：不是允许的前进（并发已推进、重复）就原样返回当前行。 */
    private BtyServiceSubmission advance(BtyServiceSubmission row, String target, String storeOrderNo, Long paidMinor,
            String failureCode, String actor) {
        return db.industryTx(() -> {
            var locked = submissions.selectScopedForUpdate(row.getEntityNo(), row.getStoreNo(), row.getSubmissionNo());
            submissions.advanceTrade(row.getEntityNo(), row.getSubmissionNo(), locked.getTradeState(), target,
                    storeOrderNo, paidMinor, failureCode, now(), actor);
            return submissions.selectScopedForUpdate(row.getEntityNo(), row.getStoreNo(), row.getSubmissionNo());
        });
    }

    /** 事件与退款按门店订单号找送审行（只读）；找不到（旧单或别的业态）返回 null。 */
    private BtyServiceSubmission find(String entityNo, String storeOrderNo) {
        return db.read(() -> submissions.selectByStoreOrder(entityNo, storeOrderNo));
    }

    /**
     * 调用者已锁送审行与工单：按任务号顺序锁住当前绑定版本绑在这一送审上的任务（锁后再核一次绑定版本）。
     */
    private List<BtyServiceTask> lockBoundTasks(BtyServiceSubmission row) {
        String entity = row.getEntityNo(), store = row.getStoreNo();
        var bound = bindings.selectCurrentForWorkOrder(entity, store, row.getWorkOrderNo()).stream()
                .filter(binding -> row.getSubmissionNo().equals(binding.getSubmissionNo()))
                .sorted(Comparator.comparing(BtyTradeBinding::getTaskNo)).toList();
        var locked = new ArrayList<BtyServiceTask>();
        for (var binding : bound) {
            var task = tasks.selectScopedForUpdate(entity, store, binding.getTaskNo());
            if (task != null && task.getBindingRevision().equals(binding.getBindingRevision())) locked.add(task);
        }
        return locked;
    }

    /** 未开工：还在待开工、没有开始时刻、没有完成数量。 */
    private static boolean unstarted(BtyServiceTask task) {
        return BtyServiceTask.PENDING.equals(task.getStatus()) && task.getStartedAt() == null
                && task.getDoneQty().signum() == 0;
    }

    /**
     * 调用者已锁预约单：释放它当前的资源占用，取消预约项目与预约单（与取消预约落地同一组写法）。占用不是当前的、已开始
     * 使用（引擎不放）就只记日志、不取消预约，交给门店处理，退款照样记下。
     */
    private void cancelAppointment(BtyAppointment root) {
        var scope = AppointmentPersistence.scope(root);
        var hold = root.getHoldNo() == null ? null : db.booking.hold(scope, root.getHoldNo()).orElse(null);
        if (hold == null || !hold.current() || hold.startedAt() != null) {
            log.warn("[beauty-store-sale] 预约 {} 已全额退款，但占用 {} 不能释放，预约保持原状", root.getAppointmentNo(),
                    root.getHoldNo());
            return;
        }
        var released = db.booking.release(scope, AppointmentPersistence.source(root),
                new BeautyBooking.Target(hold.holdNo(), hold.version()), REFUND_RELEASE);
        if (!released.succeeded()) {
            log.warn("[beauty-store-sale] 预约 {} 退款后释放占用 {} 被拒：{}，预约保持原状", root.getAppointmentNo(),
                    hold.holdNo(), released.rejection());
            return;
        }
        db.items.cancelConfirmed(root.getEntityNo(), root.getAppointmentNo());
        root.setStatus(BtyAppointment.CANCELLED);
        AppointmentPersistence.require(db.roots.updateById(root) == 1);
    }

    /** 「取消中」的单再向零售取消一次；仍在收款或结果不明就留给刷新与下一轮。 */
    private void retryCancel(BtyServiceSubmission row) {
        try {
            storeOrders.getObject().cancel(row.getEntityNo(), row.getStoreNo(), SYSTEM, row.getStoreOrderNo(),
                    CANCEL_RETRY);
        } catch (RuntimeException refused) {
            log.info("[beauty-store-sale] 送审 {} 的门店订单 {} 暂不能取消：{}", row.getSubmissionNo(),
                    row.getStoreOrderNo(), refused.toString());
        }
    }

    private BtyServiceSubmission byStoreOrder(String entityNo, String storeNo, String storeOrderNo) {
        var row = db.read(() -> submissions.selectByStoreOrder(entityNo, storeOrderNo));
        AppointmentPersistence.require(row != null && storeNo.equals(row.getStoreNo()));
        return row;
    }

    /** 门店订单的行：每个 {@code clientLineRef}（送审时按 SKU 合并、「BTSL…」）一行。 */
    private static TreeMap<String, List<FrozenTask>> lines(Frozen frozen) {
        var lines = new TreeMap<String, List<FrozenTask>>();
        frozen.tasks().forEach(task -> lines.computeIfAbsent(task.clientLineRef(), ignored -> new ArrayList<>())
                .add(task));
        return lines;
    }

    private static BigDecimal quantity(List<FrozenTask> selected) {
        return selected.stream().map(FrozenTask::qty).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static String tradeState(IndustryStoreOrderPort.View order) {
        String state = RETAIL_STATES.get(order.status());
        AppointmentPersistence.require(state != null);
        return state;
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new Blocked(reason);
    }

    /** 本地绑不上：回滚事务 2，带原因交给 {@link #abandon}。 */
    private static final class Blocked extends RuntimeException {
        private final String reason;

        private Blocked(String reason) {
            super(reason, null, false, false);
            this.reason = reason;
        }
    }
}
