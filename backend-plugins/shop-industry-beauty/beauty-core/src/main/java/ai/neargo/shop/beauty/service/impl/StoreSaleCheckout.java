package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.booking.BeautyBooking;
import ai.neargo.shop.beauty.dto.AppointmentPaymentLinkVO;
import ai.neargo.shop.beauty.dto.AppointmentPaymentVO;
import ai.neargo.shop.beauty.dto.CheckoutQuoteVO;
import ai.neargo.shop.beauty.dto.CounterCustomerRef;
import ai.neargo.shop.beauty.dto.ServiceSubmissionVO;
import ai.neargo.shop.beauty.dto.StoreOrderVO;
import ai.neargo.shop.beauty.dto.SubmissionTaskVO;
import ai.neargo.shop.beauty.dto.SubmitServicesReq;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.entity.BtyAppointmentItem;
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
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.PricingCheckoutPort;
import ai.neargo.shop.spi.trade.StoreOrderCollectionPort;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.annotation.JsonInclude;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 美业插件内：一次送审对应一张零售门店销售单（TDD-美业结账改走零售门店订单 规则 1–3、8，评审修订 R1、R6–R8）。
 *
 * <p>顺序固定：行业库事务 1 写送审行（{@link #accept}，在送审服务锁工单与任务的同一个事务里，交易进度 {@code PLACING}）
 * → <b>事务外</b>取门店价、调零售建单 → 行业库事务 2 建仲裁、插 {@code STORE_SALE} 绑定、把任务推到新绑定版本、交易进度前进。
 * 零售确定性拒绝记 {@code REJECTED}（任务保持未结）；超时、连接失败等结果不明记 {@code UNKNOWN}，由同键重送或恢复任务
 * 用同一 {@code clientOrderNo} 再调（零售送回原单）。调零售都在事务外。
 *
 * <p>一直建不成的不会永远留着：连着 {@link #PLACE_ATTEMPTS} 次没有结果，或店员要取消时还建不成，就收场
 * （{@link #giveUp}，TDD-美业卡住的结账收场）；走试算的不在内，它随试算单过期了结。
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
    /** 记过履约、零售订单还没完成的，隔这么久看一次子单有没有变。 */
    static final Duration FULFILLMENT_RECHECK = Duration.ofMinutes(30);
    /** 已付、还有没开工的项目的工单，开单后这么久之内复查有没有退掉的；再久的等开工、完工时查。 */
    static final Duration REFUND_WATCH = Duration.ofDays(3);
    /** 线上付、还没到店的预约，隔这么久查一次有没有退掉；远期预约可能很多，不查太勤。 */
    static final Duration UPCOMING_RECHECK = Duration.ofMinutes(30);
    /** 恢复任务一轮最多推几行。 */
    static final int RECOVERY_BATCH = 100;
    /** 全额退款释放资源占用时记的原因（{@code rsv_booking.termination_reason}）。 */
    static final String REFUND_RELEASE = "STORE_ORDER_REFUNDED";
    /** 恢复任务再取消一张「取消中」的单时给零售的原因。 */
    static final String CANCEL_RETRY = "BEAUTY_CANCEL_RETRY";
    /** 预约线上付的订单行号前缀：「BTAP」+ 预约项号摘要（规则 9），到店按 {@code appointment_item_no} 对行。 */
    static final String PREPAY_LINE = "BTAP";
    /** 预约付款链接有效期（规则 10）。 */
    static final int LINK_EXPIRE_MINUTES = 30;
    /** 预约线上付送审行冻结命令里的发起人域：顾客本人（买家 userNo 记在 {@code actorNo}）。 */
    private static final String CONSUMER = "CONSUMER";
    private static final String CONSUMER_KIND = "USR";
    /** 冻结命令的顾客种类：会员（柜台）/ 顾客本人（H5）。 */
    private static final String CUSTOMER_USER = "USER";
    /** 预约逆向时给零售的原因。 */
    public static final String APPOINTMENT_CHANGED = "BEAUTY_APPOINTMENT_CHANGED";
    public static final String APPOINTMENT_CANCELLED = "BEAUTY_APPOINTMENT_CANCELLED";
    public static final String APPOINTMENT_NO_SHOW = "BEAUTY_APPOINTMENT_NO_SHOW";
    /** 已经收尾的工单：占用随收尾一起收掉了，任务再作废也没有要处理的。 */
    private static final Set<String> SETTLED = Set.of(BtyWorkOrder.SERVICE_FINISHED, BtyWorkOrder.CLOSED);
    /** 零售正有一笔收款尝试、暂不能取消（R10）。 */
    private static final Set<ErrorCode> COLLECTING = Set.of(ErrorCode.STORE_ORDER_COLLECTION_PENDING,
            ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS);
    /** 10409 明细：预约单已付（H5 去付款）。 */
    public static final String ALREADY_PAID = BeautyReasons.ALREADY_PAID;
    /** 10409 明细：预约单已线上付，H5 不能取消或改项目，请联系门店（门店退款）。 */
    public static final String APPOINTMENT_PAID_CONTACT_STORE = BeautyReasons.APPOINTMENT_PAID_CONTACT_STORE;
    /** 10409 明细：零售正在收这张单（或单还没建好），稍后再试（R10）。 */
    public static final String PAYMENT_IN_PROGRESS = BeautyReasons.PAYMENT_IN_PROGRESS;
    /** 送审失败码：这次结账建不成单，已收场或正在收场。 */
    public static final String CHECKOUT_FAILED = BeautyReasons.CHECKOUT_FAILED;
    /** 同一次结账连续这么多次都没有结果，就认定按它的内容建不成单。 */
    static final int PLACE_ATTEMPTS = 5;
    /** 取消晚到的、没人认的单时给零售的原因。 */
    static final String CHECKOUT_ENDED = "BEAUTY_CHECKOUT_ENDED";
    /** 零售以业务码拒绝、但属于「稍后再试」的：仍记结果不明，不算确定性拒绝。 */
    private static final Set<ErrorCode> TRANSIENT = Set.of(ErrorCode.REQUEST_IN_PROGRESS,
            ErrorCode.TOO_MANY_REQUESTS, ErrorCode.CHECKOUT_DEPENDENCY_UNAVAILABLE,
            ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE);
    /** 失败码：零售算不出价（配置、商品、税或来源不满足）。 */
    public static final String PRICING_QUOTE_FAILED = BeautyReasons.PRICING_QUOTE_FAILED;
    /** 失败码：零售暂时没有应答，没算出价。 */
    public static final String PRICING_QUOTE_UNAVAILABLE = BeautyReasons.PRICING_QUOTE_UNAVAILABLE;
    /** 试算单过期了才送到零售建单；重新送审（改过价的要重新试算）。 */
    public static final String PRICING_QUOTE_EXPIRED = BeautyReasons.PRICING_QUOTE_EXPIRED;
    /** 试算单过期后再等这么久，才认定在途的那次建单不会再成功。 */
    static final Duration QUOTE_SLACK = Duration.ofMinutes(1);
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
    private final StorePrices prices;
    private final PricedCheckout priced;
    private final ObjectProvider<StoreOrderCollectionPort> collections;
    private final ObjectProvider<IndustryOrderRefundPort> refunds;
    private final Clock clock;
    private final ServiceCompletion completion;

    /** 预约取消、任务作废后告诉顾客与技师。 */
    private BeautyNotices notices;

    @Autowired
    public void setNotices(BeautyNotices notices) { this.notices = notices; }

    public StoreSaleCheckout(
            AppointmentPersistence db,
            ServiceSubmissionQuery query,
            BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.ServiceSubmissionMapper submissions,
            BeautyMappers.TradeBindingMapper bindings,
            BeautyMappers.SourceAllocationGuardMapper guards,
            ObjectProvider<IndustryStoreOrderPort> storeOrders,
            StorePrices prices,
            PricedCheckout priced,
            ObjectProvider<StoreOrderCollectionPort> collections,
            ObjectProvider<IndustryOrderRefundPort> refunds,
            Clock clock) {
        this.db = db;
        this.query = query;
        this.orders = orders;
        this.tasks = tasks;
        this.submissions = submissions;
        this.bindings = bindings;
        this.guards = guards;
        this.storeOrders = storeOrders;
        this.prices = prices;
        this.priced = priced;
        this.collections = collections;
        this.refunds = refunds;
        this.clock = clock;
        this.completion = new ServiceCompletion(db, orders, tasks);
    }

    /**
     * 送审行的冻结命令（{@code frozen_command}，schemaVersion = 4）：送审时选定的任务与顾客；按门店现价建单的不冻结行与价
     * （价格归零售，每次建单按门店现价，零售再比一次），走试算的冻结在 {@code pricing}。
     *
     * @param customerKind 柜台顾客：{@code USER} 会员（{@code memberNo} 记为订单买家）或临客（没有买家）
     * @param buyerUserNo 请求没带顾客、由服务单认出来的买家账号；与 {@code memberNo} 至多一个
     * @param pricing 有值 = 这次送审走试算（TDD-美业接零售试算与记履约）；之后的重放、恢复都只看它
     * @param benefit 送审时选的活动与券（TDD-行业结账用活动和券 §2.4）；没选为空。金额不冻结，零售按单号只算一次
     * @param goods 这次一起出账的商品（TDD-美业随单买商品）：不绑任务，也不建仲裁行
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
            List<FrozenTask> tasks,
            @JsonInclude(JsonInclude.Include.NON_NULL) PricedCheckout.Pricing pricing,
            @JsonInclude(JsonInclude.Include.NON_NULL) SubmitServicesReq.BenefitChoice benefit,
            @JsonInclude(JsonInclude.Include.NON_EMPTY) List<WorkOrderGoods.Line> goods,
            @JsonInclude(JsonInclude.Include.NON_NULL) SubmitServicesReq.Reprice manual,
            @JsonInclude(JsonInclude.Include.NON_NULL) Long expectedTotalMinor,
            @JsonInclude(JsonInclude.Include.NON_NULL) String buyerUserNo) {
        public Frozen {
            tasks = List.copyOf(tasks);
            goods = goods == null ? List.of() : List.copyOf(goods);
        }

        /** 不改价、不核对应收 */
        public Frozen(int schemaVersion, String namespaceHash, String keyHash, String realm, String subjectKind,
                String actorNo, long originalScopeRevision, long targetScopeRevision, String customerKind,
                String memberNo, List<FrozenTask> tasks, PricedCheckout.Pricing pricing,
                SubmitServicesReq.BenefitChoice benefit, List<WorkOrderGoods.Line> goods) {
            this(schemaVersion, namespaceHash, keyHash, realm, subjectKind, actorNo, originalScopeRevision,
                    targetScopeRevision, customerKind, memberNo, tasks, pricing, benefit, goods, null, null, null);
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

    // ------------------------------------------------------------------ 柜台送审（S3）

    /**
     * 事务 1 的最后一步（调用者的行业库事务内）：写送审行，{@code status=BOUND}、交易进度 {@code PLACING}。
     *
     * @param goods 一起出账的商品；没有为空表
     * @param source 顾客、选的活动与券、改价和顾客看过的应收
     * @param buyerUserNo 请求没带顾客时，服务单上的顾客账号；没有账号或带了顾客为空
     * @param pricing 走试算的来源；按门店现价建单的为 null
     * @param quote 改价后带来的试算单；没带为 null，建单前自己试算
     */
    BtyServiceSubmission accept(SubmissionContext ctx, List<FrozenTask> selected, List<WorkOrderGoods.Line> goods,
            SubmitServicesReq.SourceSelection source, String buyerUserNo, PricedCheckout.Pricing pricing,
            PricingCheckoutPort.QuoteVO quote) {
        var customer = source.counterCustomer();
        var frozen = new Frozen(SCHEMA_VERSION, ctx.namespaceHash(), ctx.keyHash(), ctx.realm(), ctx.subjectKind(),
                ctx.actorNo(), ctx.originalScopeRevision(), ctx.targetScopeRevision(),
                customer != null ? customer.kind() : buyerUserNo == null ? CounterCustomerRef.GUEST : CUSTOMER_USER,
                customer == null ? null : customer.memberNo(), selected, pricing, source.benefit(), goods, source.manual(),
                source.expectedTotalMinor(), buyerUserNo);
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
        row.setTradeObservedAt(UtcTime.now(clock));
        if (quote != null) {
            row.setQuoteNo(quote.quoteNo());
            row.setQuoteDigest(quote.confirmationDigest());
            row.setQuoteExpiresAt(expiry(quote));
        }
        submissions.insert(row);
        return row;
    }

    /**
     * 把已写下的送审行推到它的门店订单并返回投影：还在建单（{@code PLACING}/{@code UNKNOWN}）就用同一
     * {@code clientOrderNo} 调零售建单并绑定；已过建单的只读。首次送审、同键重送、手动恢复都走这里。必须在事务外调用。
     */
    public ServiceSubmissionVO place(BtyServiceSubmission accepted, String actorNo) {
        return view(drive(accepted, actorNo));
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
            after = settlePlacedPrepay(drive(row, SYSTEM)).getTradeState();
        } else if (TradeState.AWAITING_PAYMENT.equals(before) || TradeState.CANCELLING.equals(before)) {
            if (TradeState.CANCELLING.equals(before)) retryCancel(row);
            after = refresh(entityNo, row.getStoreNo(), row.getStoreOrderNo());
            // 预约线上付：到店开单时没绑上的补绑；预约已取消、爽约的取消这张单
            if (Action.APPOINTMENT_PREPAY.equals(row.getAction()) && bindable(after)) {
                after = settlePlacedPrepay(byStoreOrder(entityNo, row.getStoreNo(), row.getStoreOrderNo()))
                        .getTradeState();
            }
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
                submissions.observeTrade(entityNo, row.getSubmissionNo(), target, order.paidMinor(), UtcTime.now(clock),
                        SYSTEM);
            } else {
                submissions.advanceTrade(entityNo, row.getSubmissionNo(), row.getTradeState(), target, storeOrderNo,
                        order.paidMinor(), null, UtcTime.now(clock), SYSTEM);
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
                    storeOrderNo, paidMinor, null, UtcTime.now(clock), SYSTEM);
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
                    storeOrderNo, null, null, UtcTime.now(clock), SYSTEM) == 0) return null;
            if (row.getWorkOrderNo() == null) return null;
            var root = orders.selectScopedForUpdate(entityNo, row.getStoreNo(), row.getWorkOrderNo());
            if (root == null) return null;
            boolean released = false;
            for (var task : lockBoundTasks(row)) {
                if (!unstarted(task)) continue;
                if (tasks.advanceToEmptyBinding(entityNo, row.getStoreNo(), task.getTaskNo(), task.getVersion(),
                        task.getBindingRevision(), SYSTEM, UtcTime.now(clock)) == 1) {
                    released = true;
                } else {
                    log.warn("[beauty-store-sale] 门店订单 {} 已取消，任务 {} 所在工单已冻结或已结束，保持原绑定",
                            storeOrderNo, task.getTaskNo());
                }
            }
            // 试算单从没绑上的也要让出工单版本（同 advanceLocked），之后才能再试算；工单已关就不用了
            if (released || frozen(row).pricing() != null) {
                boolean yielded = orders.touchSourceBinding(entityNo, row.getStoreNo(), root.getWorkOrderNo(),
                        root.getVersion(), root.getScopeRevision(), SYSTEM, UtcTime.now(clock)) == 1;
                AppointmentPersistence.require(yielded || !released);
            }
            return null;
        });
    }

    /**
     * 规则 7：{@code STORE_ORDER_REFUNDED}。部分退款向零售查一次，按项退掉的作废对应任务（{@link #voidRefundedLines}），
     * 按试算建的单再报一次履约。全额退款：送审行前进到 {@code REFUNDED}（付款事件丢了的先补记 {@code PAID}），绑定这张单、
     * 未开工的任务作废；提交之后再收尾（{@link #settleRefund}），时段放不掉也不影响退款记下。已开工的任务不动（已做部分归售后，
     * 第二期）。仲裁行同 {@link #onCancelled} 留作历史。重复事件不前进，什么都不做。必须在事务外调用。
     */
    public void onRefunded(String entityNo, String storeOrderNo, boolean full) {
        var seen = find(entityNo, storeOrderNo);
        if (seen == null) return;
        if (!full) {
            try {
                boolean verified = !TradeState.PAID.equals(seen.getTradeState())
                        && !TradeState.terminal(seen.getTradeState());
                if (verified) refresh(entityNo, seen.getStoreNo(), storeOrderNo);
                voidRefundedLines(entityNo, storeOrderNo, verified);
            } finally {
                // 退掉的不用再做了，剩下的可能早就做完：子单版本变了会重报一次，让零售重新判断能不能完成
                fulfillQuietly(find(entityNo, storeOrderNo));
            }
            return;
        }
        boolean recorded = db.industryTx(() -> {
            var row = submissions.selectByStoreOrderForUpdate(entityNo, storeOrderNo);
            String state = row.getTradeState();
            if (!placing(state) && TradeState.canAdvance(state, TradeState.PAID)
                    && submissions.advanceTrade(entityNo, row.getSubmissionNo(), state, TradeState.PAID,
                            storeOrderNo, null, null, UtcTime.now(clock), SYSTEM) == 1) {
                state = TradeState.PAID;
            }
            if (submissions.advanceTrade(entityNo, row.getSubmissionNo(), state, TradeState.REFUNDED, storeOrderNo,
                    null, null, UtcTime.now(clock), SYSTEM) == 0) return false;
            // 预约线上付、还没到店开单（规则 12）：没有任务，直接去收尾
            if (row.getWorkOrderNo() == null) return true;
            var root = orders.selectScopedForUpdate(entityNo, row.getStoreNo(), row.getWorkOrderNo());
            return root != null && voidTasks(root, storeOrderNo,
                    lockBoundTasks(row).stream().filter(StoreSaleCheckout::unstarted).toList());
        });
        if (recorded) settleRefundQuietly(find(entityNo, storeOrderNo));
    }

    /**
     * 退款记下、任务作废之后的收尾（TDD-美业收退款异常待办 规则 4）：还没到店的取消预约；到店的见 {@link #settleVoided}。
     * 按锁住时的状态做，可以重复调用；{@link BeautyMappers.ServiceSubmissionMapper#selectRefundUnsettled} 查得出没做成的，
     * 恢复任务据此重试。必须在事务外调用。
     */
    private boolean settleRefund(BtyServiceSubmission row) {
        String entity = row.getEntityNo(), store = row.getStoreNo();
        String appointmentNo = appointmentOf(row);
        // 锁序：送审行 → 预约 → 工单 → 任务（与绑定、开工的锁序一致）；预约号不变，事务外先读出来
        return db.industryTx(() -> {
            var locked = submissions.selectByStoreOrderForUpdate(entity, row.getStoreOrderNo());
            var appointment = appointmentNo == null ? null
                    : db.roots.selectScopedForUpdate(entity, store, appointmentNo);
            if (locked.getWorkOrderNo() == null) {
                return appointment == null || !BtyAppointment.CONFIRMED.equals(appointment.getStatus())
                        || cancelAppointment(appointment, REFUND_RELEASE);
            }
            var root = orders.selectScopedForUpdate(entity, store, locked.getWorkOrderNo());
            return root == null || settleVoided(root, appointment, lockBoundTasks(locked).stream()
                    .filter(task -> BtyServiceTask.VOIDED.equals(task.getStatus())).toList(), REFUND_RELEASE, SYSTEM);
        });
    }

    /** 同 {@link #settleRefund}，做不成只记日志：钱已经退了，退款与作废照样算数，由恢复任务再来。 */
    private boolean settleRefundQuietly(BtyServiceSubmission row) {
        try {
            return settleRefund(row);
        } catch (RuntimeException failure) {
            log.warn("[beauty-store-sale] 门店订单 {} 已退款，时段或工单没收尾，等恢复：{}", row.getStoreOrderNo(),
                    failure.toString());
            return false;
        }
    }

    /**
     * 任务作废之后的了结，全额退款、按项退与到店撤单共用（调用者已锁预约、工单与任务，任务已作废）：从没开过工的工单没有剩余
     * 任务时取消预约、释放占用、作废工单；开过工的（有一项开了工但一点没做，提前结束记了作废）不能作废，与还有别的任务时一样，
     * 作废的项目立即放掉自己的时段，任务都已了结的工单随即收尾。已经收尾的工单没有要做的。
     *
     * @param reason 整单释放占用时记的原因
     * @return 有没有全部做成；占用不是当前的或引擎拒绝时为 false，那一部分保持原状
     */
    boolean settleVoided(BtyWorkOrder root, BtyAppointment appointment, List<BtyServiceTask> voided, String reason,
            String actor) {
        if (SETTLED.contains(root.getStatus())) return true;
        if (notices != null) notices.tasksVoided(root, voided);
        if (!BtyWorkOrder.IN_SERVICE.equals(root.getStatus()) && tasks.selectForWorkOrder(root.getEntityNo(),
                root.getStoreNo(), root.getWorkOrderNo()).stream()
                .allMatch(task -> BtyServiceTask.VOIDED.equals(task.getStatus()))) {
            return voidWorkOrder(root, appointment, reason, actor);
        }
        boolean settled = appointment == null || releaseItems(appointment, voided);
        // 任务都已了结：作废的是最后一个，工单在这里收尾（还有在做的由它完工时收尾）
        if (completion.finishIfSettled(root, actor, UtcTime.now(clock)) && appointment != null) {
            settled &= finishHold(appointment);
        }
        return settled;
    }

    /**
     * 已付的单查有没有退掉的项目。先查整单状态：整单退掉的通知可能丢了，按金额退的又不记份数，只看份数查不出来；整单已退就走
     * {@link #onRefunded}。否则按项退（TDD-美业只退一项作废对应任务）：向零售查各行已退几份，减去这一行已作废的份数，剩下的
     * 从排在最后的未开工任务开始作废，收尾同全额退款；送审行仍是已付。只按金额退一部分的没有退掉份数，已开工的归售后，都不动。
     * 还没到店开单的不处理，到店绑定后再来。重复调用不多作废。必须在事务外调用。
     *
     * @param verified 调用者刚向零售 {@link #refresh} 过这张单：整单状态不再查第二次
     */
    private void voidRefundedLines(String entityNo, String storeOrderNo, boolean verified) {
        var seen = find(entityNo, storeOrderNo);
        if (seen == null || seen.getWorkOrderNo() == null || !TradeState.PAID.equals(seen.getTradeState())
                || db.read(() -> boundTasks(seen)).stream().noneMatch(StoreSaleCheckout::unstarted)) return;
        String store = seen.getStoreNo();
        if (!verified && !TradeState.PAID.equals(refresh(entityNo, store, storeOrderNo))) return;
        boolean quoted = frozen(seen).pricing() != null;
        var refunded = new HashMap<String, BigDecimal>();
        for (var item : refunds.getObject().items(entityNo, store, storeOrderNo)) {
            if (item.refundedQuantity() > 0) {
                refunded.put(quoted ? item.sourceComponentRef() : item.sourceBatchNo(),
                        BigDecimal.valueOf(item.refundedQuantity()));
            }
        }
        if (refunded.isEmpty()) return;
        boolean voided = db.industryTx(() -> {
            var row = submissions.selectByStoreOrderForUpdate(entityNo, storeOrderNo);
            if (!TradeState.PAID.equals(row.getTradeState())) return false;
            var root = orders.selectScopedForUpdate(entityNo, store, row.getWorkOrderNo());
            if (root == null) return false;
            var lines = new HashMap<String, String>();
            bindings.selectCurrentForWorkOrder(entityNo, store, row.getWorkOrderNo()).forEach(binding -> lines.put(
                    binding.getTaskNo(), quoted ? PricedCheckout.componentRef(binding.getTaskNo())
                            : binding.getSourceLineRef()));
            var bound = lockBoundTasks(row);
            for (var task : bound) {
                if (BtyServiceTask.VOIDED.equals(task.getStatus())) {
                    refunded.computeIfPresent(lines.get(task.getTaskNo()), (line, left) -> left.subtract(task.getQty()));
                }
            }
            var gone = new ArrayList<BtyServiceTask>();
            for (var task : bound.stream().filter(StoreSaleCheckout::unstarted)
                    .sorted(Comparator.comparing(BtyServiceTask::getId).reversed()).toList()) {
                String line = lines.get(task.getTaskNo());
                var left = refunded.getOrDefault(line, BigDecimal.ZERO);
                if (left.compareTo(task.getQty()) < 0) continue;
                refunded.put(line, left.subtract(task.getQty()));
                gone.add(task);
            }
            return voidTasks(root, storeOrderNo, gone);
        });
        if (voided) settleRefundQuietly(seen);
    }

    /** 同 {@link #voidRefundedLines}，零售暂时查不到只记日志：已付的照常开工、完工、到店。必须在事务外调用。 */
    void voidRefundedQuietly(String entityNo, String storeOrderNo) {
        voidRefundedQuietly(entityNo, storeOrderNo, false);
    }

    /** @param verified 见 {@link #voidRefundedLines} */
    void voidRefundedQuietly(String entityNo, String storeOrderNo, boolean verified) {
        try {
            voidRefundedLines(entityNo, storeOrderNo, verified);
        } catch (RuntimeException failure) {
            log.warn("[beauty-store-sale] 门店订单 {} 退掉的项目没处理成，下次再查：{}", storeOrderNo, failure.toString());
        }
    }

    /** 调用者已按锁序锁住工单与任务：作废退掉的任务。返回有没有作废到。 */
    private boolean voidTasks(BtyWorkOrder root, String storeOrderNo, List<BtyServiceTask> gone) {
        boolean voided = false;
        for (var task : gone) {
            if (tasks.voidUnstarted(root.getEntityNo(), root.getStoreNo(), task.getTaskNo(), task.getVersion(),
                    task.getBindingRevision(), SYSTEM, UtcTime.now(clock)) == 1) {
                voided = true;
            } else {
                log.warn("[beauty-store-sale] 门店订单 {} 已退款，任务 {} 所在工单已冻结或已结束，未作废", storeOrderNo,
                        task.getTaskNo());
            }
        }
        return voided;
    }

    /** 送审行所属的预约号；没有预约的为 null。事务外调用。 */
    private String appointmentOf(BtyServiceSubmission row) {
        var workOrder = row.getWorkOrderNo() == null ? null
                : db.read(() -> orders.selectScoped(row.getEntityNo(), row.getStoreNo(), row.getWorkOrderNo()));
        return workOrder == null ? row.getAppointmentNo() : workOrder.getAppointmentNo();
    }

    /**
     * 恢复任务一轮（规则 8）：挑出到期的送审行——建单中、结果不明、取消中的观察后超过 30 秒，待付的超过 5 分钟——逐行
     * {@link #recover}；再补记没记完的履约（失败的隔 5 分钟再试；记过、订单还没完成的隔 30 分钟看一次，防部分退款的通知
     * 丢了）；再把已付、工单还在做的隔 5 分钟、还没到店的隔 30 分钟复查一次（{@link #recheckPaid}）；最后重试退了款没收尾的
     * （隔 5 分钟，{@link #settleRefund}）。一行失败不影响其余行。必须在事务外调用。
     */
    public RecoveryRound recoverDue() {
        var now = UtcTime.now(clock);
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
        var unrecorded = db.read(() -> submissions.selectFulfillmentDue(now.minus(AWAITING_POLL),
                now.minus(FULFILLMENT_RECHECK), RECOVERY_BATCH));
        var recording = unrecorded.stream().map(BtyServiceSubmission::getSubmissionNo).collect(Collectors.toSet());
        // 三份名单按同一个观察时刻挑，先一起查出来：先处理的会刷新观察时刻；要补记履约的那一步自己会查退掉的项目
        var watched = db.read(() -> submissions.selectPaidRecheckDue(now.minus(AWAITING_POLL),
                now.minus(REFUND_WATCH), now.minus(UPCOMING_RECHECK), RECOVERY_BATCH)).stream()
                .filter(row -> !recording.contains(row.getSubmissionNo())).toList();
        var unsettled = db.read(() -> submissions.selectRefundUnsettled(null, null, now.minus(AWAITING_POLL), now,
                RECOVERY_BATCH));
        for (var row : unrecorded) {
            try {
                voidRefundedQuietly(row.getEntityNo(), row.getStoreOrderNo());
                // 上一步会刷新送审行，按最新的版本记
                if (fulfillQuietly(find(row.getEntityNo(), row.getStoreOrderNo()))) advanced++;
                else failed++;
            } catch (RuntimeException failure) {
                failed++;
                log.warn("[beauty-fulfillment] 恢复送审 {} 的履约失败：{}", row.getSubmissionNo(), failure.toString());
            }
        }
        for (var row : watched) {
            try {
                if (recheckPaid(row)) advanced++;
            } catch (RuntimeException failure) {
                failed++;
                log.warn("[beauty-store-sale] 复查已付送审 {} 失败：{}", row.getSubmissionNo(), failure.toString());
            }
        }
        for (var row : unsettled) {
            // 先记下这次观察，做不成也隔 5 分钟再来
            if (observed(row) && settleRefundQuietly(row)) advanced++;
            else failed++;
        }
        return new RecoveryRound(due.size() + unrecorded.size() + watched.size() + unsettled.size(), advanced, failed);
    }

    /**
     * 已付的送审行：预约线上付的到店时没绑上，再绑一次；绑着的、还没到店的查有没有退掉、还没处理的（退款通知丢了，或比零售记
     * 份数早到）。先记下这次观察，做不成也隔一段时间再来。
     *
     * @return 这次有没有前进（绑上了，或补记了整单退款）
     */
    private boolean recheckPaid(BtyServiceSubmission row) {
        String entity = row.getEntityNo();
        if (!observed(row)) return false;
        if (row.getWorkOrderNo() != null) {
            voidRefundedLines(entity, row.getStoreOrderNo(), false);
        } else if (!TradeState.PAID.equals(refresh(entity, row.getStoreNo(), row.getStoreOrderNo()))) {
            return true;
        } else if (workOrderOf(row) == null) {
            return false;
        } else {
            AppointmentPersistence.require(settlePlacedPrepay(row).getWorkOrderNo() != null);
            return true;
        }
        return !TradeState.PAID.equals(find(entity, row.getStoreOrderNo()).getTradeState());
    }

    /** 记下恢复任务这次看过这一行；期间进度变了返回 false。 */
    private boolean observed(BtyServiceSubmission row) {
        return db.industryTx(() -> submissions.observeTrade(row.getEntityNo(), row.getSubmissionNo(),
                row.getTradeState(), null, UtcTime.now(clock), SYSTEM)) == 1;
    }

    /** 恢复任务一轮的结果：挑到几行、几行前进了、几行失败。 */
    public record RecoveryRound(int examined, int advanced, int failed) {
        /** 挑到了、这一轮没有前进的。 */
        public int remaining() {
            return examined - advanced;
        }
    }

    // ------------------------------------------------------------------ 记履约（TDD-美业接零售试算与记履约 §4.3）

    /**
     * 一项任务完工提交之后，把它所在订单的完成进度报给零售，并作废同一张单里退掉了、通知没到的项目。只有按试算建的单要报；
     * 失败只记日志，由恢复任务补，不影响完工。
     * 必须在事务外调用。
     */
    public void recordCompletion(String entityNo, String storeNo, String workOrderNo, String taskNo) {
        try {
            var binding = db.read(() -> bindings.selectCurrentForWorkOrder(entityNo, storeNo, workOrderNo)).stream()
                    .filter(bound -> taskNo.equals(bound.getTaskNo())).findFirst().orElse(null);
            if (binding == null) return;
            var row = db.read(() -> submissions.selectScoped(entityNo, storeNo, binding.getSubmissionNo()));
            fulfillQuietly(row);
            voidRefundedQuietly(entityNo, row.getStoreOrderNo());
        } catch (RuntimeException failure) {
            log.warn("[beauty-fulfillment] 任务 {} 已完工，记履约失败，等恢复：{}", taskNo, failure.toString());
        }
    }

    /** @return 有没有把结果记下来；零售调不通时只推后下一次 */
    private boolean fulfillQuietly(BtyServiceSubmission row) {
        if (row.getPayGroupNo() == null || row.getFulfilledAt() != null || !TradeState.PAID.equals(row.getTradeState())) {
            return true;
        }
        String entity = row.getEntityNo(), number = row.getSubmissionNo();
        try {
            var done = db.read(() -> boundTasks(row)).stream().filter(task -> task.getDoneQty().signum() > 0).toList();
            if (done.isEmpty()) return true;
            var progress = priced.fulfill(row, done);
            return db.industryTx(() -> submissions.recordFulfillment(entity, number, row.getVersion(),
                    progress.recorded(), progress.version(), progress.closed() ? UtcTime.now(clock) : null,
                    UtcTime.now(clock), SYSTEM)) == 1;
        } catch (RuntimeException failure) {
            log.warn("[beauty-fulfillment] 送审 {} 记履约失败，等恢复：{}", number, failure.toString());
            db.industryTx(() -> submissions.recordFulfillment(entity, number, row.getVersion(), null, null, null,
                    UtcTime.now(clock), SYSTEM));
            return false;
        }
    }

    /** 当前绑在这一送审上的任务（只读、不加锁），按任务号排。 */
    private List<BtyServiceTask> boundTasks(BtyServiceSubmission row) {
        var bound = bindings.selectCurrentForWorkOrder(row.getEntityNo(), row.getStoreNo(), row.getWorkOrderNo())
                .stream().filter(binding -> row.getSubmissionNo().equals(binding.getSubmissionNo()))
                .map(BtyTradeBinding::getTaskNo).toList();
        return tasks.selectForWorkOrder(row.getEntityNo(), row.getStoreNo(), row.getWorkOrderNo()).stream()
                .filter(task -> bound.contains(task.getTaskNo()))
                .sorted(Comparator.comparing(BtyServiceTask::getTaskNo)).toList();
    }

    // ------------------------------------------------------------------ H5 预约（S10、S11）

    /** 预约当前有效的线上付送审行（交易进度仍占着，{@code TradeState.ACTIVE}）的摘要；没有为 null。只读。 */
    public record Prepay(String submissionNo, String tradeState, String storeOrderNo, String buyerUserNo) {
        public boolean paid() {
            return TradeState.PAID.equals(tradeState);
        }
    }

    /** 只读：预约当前有效的线上付送审行；没有为 null。 */
    public Prepay activePrepay(String entityNo, String storeNo, String appointmentNo) {
        var rows = db.read(() -> submissions.selectActivePrepay(entityNo, storeNo, appointmentNo));
        if (rows.isEmpty()) return null;
        var row = rows.getFirst();
        return new Prepay(row.getSubmissionNo(), row.getTradeState(), row.getStoreOrderNo(), frozen(row).actorNo());
    }

    /**
     * 规则 9，幂等：预约已有有效的线上付送审行就推它（还在建单的再调一次零售），否则锁住预约、按当前已确认的预约项写一行新
     * 代次的送审行（{@code action=APPOINTMENT_PREPAY}、{@code work_order_no} 为空），事务外按预约项出行建门店订单
     * （买家 = 顾客本人 {@code buyerUserNo}，门店价）。建单失败不影响预约：送审行留 {@code UNKNOWN} 等恢复，确定性拒绝记
     * {@code REJECTED}。必须在事务外调用。
     *
     * @param buyerUserNo 顾客本人的 userNo（R2：直接记为订单买家，不经会员换号）
     */
    public AppointmentPaymentVO placeForAppointment(String entityNo, String storeNo, String appointmentNo,
            String buyerUserNo) {
        return payment(ensurePrepay(entityNo, storeNo, appointmentNo, buyerUserNo));
    }

    /**
     * 规则 10：先确保有单（同 {@link #placeForAppointment}），再向零售要 near-pay 付款链接（{@code requestKey} = 顾客 +
     * 预约 + 请求键的摘要，有效期 30 分钟；同键回同一条）。已付回 10409 {@code ALREADY_PAID}；零售正在收、或单还没建好回
     * 10409 {@code PAYMENT_IN_PROGRESS}；建单被拒回 10409 + 拒绝码。必须在事务外调用。
     */
    public AppointmentPaymentLinkVO link(String entityNo, String storeNo, String appointmentNo, String buyerUserNo,
            String key) {
        String requestKey = IdempotencyScope.requestHash("BEAUTY_APPOINTMENT_PAYMENT", buyerUserNo, appointmentNo,
                IdempotencyScope.requireKey(key));
        var row = ensurePrepay(entityNo, storeNo, appointmentNo, buyerUserNo);
        String state = row.getTradeState();
        if (TradeState.AWAITING_PAYMENT.equals(state)) state = refresh(entityNo, storeNo, row.getStoreOrderNo());
        if (TradeState.PAID.equals(state)) throw BeautyReasons.conflict(ALREADY_PAID);
        if (TradeState.terminal(state) && row.getFailureCode() != null)
            throw BeautyReasons.conflict(row.getFailureCode());
        if (!TradeState.AWAITING_PAYMENT.equals(state)) throw BeautyReasons.conflict(PAYMENT_IN_PROGRESS);
        return link(row, requestKey);
    }

    /** 给一张待付的门店订单要付款链接；零售正在用别的方式收它时回 {@code PAYMENT_IN_PROGRESS}。必须在事务外调用。 */
    AppointmentPaymentLinkVO link(BtyServiceSubmission row, String requestKey) {
        try {
            var link = collections.getObject().link(new StoreOrderCollectionPort.LinkCommand(row.getEntityNo(),
                    row.getStoreNo(), row.getStoreOrderNo(), requestKey, LINK_EXPIRE_MINUTES));
            return new AppointmentPaymentLinkVO(link.storeOrderNo(), link.payUrl(), link.expireAt());
        } catch (BizException refused) {
            if (COLLECTING.contains(refused.errorCode())
                    || refused.errorCode() == ErrorCode.STORE_ORDER_COLLECTION_IN_PROGRESS) {
                throw BeautyReasons.conflict(PAYMENT_IN_PROGRESS);
            }
            throw refused;
        }
    }

    /**
     * 规则 11（到店绑定，R12）：开单提交后调用，必须在事务外。预约有有效的线上付送审行（还在建单的先推一次）且已建单
     * （待付或已付）时，把送审行挂到工单上，给订单的每一行建仲裁行（账单的「已付未用」按它算），再把对得上的新任务绑到它：
     * 先按 {@code appointment_item_no} 对行，对不上的再按同一 SKU 对剩下的行（改约只改时间、技师时预约项号会换）。
     * 任务须未开工、未作废、数量与该行一致；对不上的任务保持未结，走柜台送审。重调只补还没绑的（已绑的跳过、仲裁行不重复分配）。
     */
    public void bindAppointmentOrder(String entityNo, String storeNo, String workOrderNo) {
        var workOrder = db.read(() -> orders.selectScoped(entityNo, storeNo, workOrderNo));
        if (workOrder == null || workOrder.getAppointmentNo() == null) return;
        var active = db.read(() -> submissions.selectActivePrepay(entityNo, storeNo, workOrder.getAppointmentNo()));
        if (active.isEmpty()) return;
        var row = active.getFirst();
        if (placing(row.getTradeState())) row = drive(row, SYSTEM);
        if (!bindable(row.getTradeState())) return;
        var frozen = frozen(row);
        String number = row.getSubmissionNo();
        db.industryTx(() -> bindArrivalLocked(entityNo, storeNo, workOrderNo, number, frozen));
        // 到店前就退掉的那一项，绑上之后才对得到任务
        voidRefundedQuietly(entityNo, row.getStoreOrderNo());
    }

    /**
     * 规则 12 与 R10：预约改项目、取消、爽约时取消它还没付的门店订单（送审行前进到 {@code CANCELLED}；已挂工单的任务回到未结）。
     * 还在建单的先推一次再取消。已付（或部分付款）的不动、返回 false——由门店退款。零售正在收这张单时：
     * {@code deferWhileCollecting}（爽约、恢复）记 {@code CANCELLING} 交给恢复任务下一轮再取消；否则（H5 改项目、取消）回
     * 10409 {@code PAYMENT_IN_PROGRESS}，什么都不改。没收过钱、因别的原因取消不了时同样处理，只是原因为
     * {@code DEPENDENCY_UNAVAILABLE}。必须在事务外调用。
     *
     * @return 有没有一张未付的单被取消（或记为取消中）
     */
    public boolean reverseAppointment(String entityNo, String storeNo, String appointmentNo, String reason,
            boolean deferWhileCollecting) {
        var active = db.read(() -> submissions.selectActivePrepay(entityNo, storeNo, appointmentNo));
        return !active.isEmpty() && reverse(active.getFirst(), reason, deferWhileCollecting,
                APPOINTMENT_PAID_CONTACT_STORE);
    }

    /**
     * 到店后加项、撤项之前：取消工单上还没付的门店订单，绑着的未开工任务回到未结（TDD-美业加项撤单与排班维护 AC3、AC5）。
     * 盖着 {@code taskNos} 的单已付时冲突 {@link #ALREADY_PAID}；零售正在收款时冲突 {@link #PAYMENT_IN_PROGRESS}；
     * 都在取消任何一张之前先查完已付的。必须在事务外调用。
     *
     * @param taskNos 只看盖着这些任务的单；null = 工单上所有未付的单，已付的不动
     */
    public void reverseWorkOrder(String entityNo, String storeNo, String workOrderNo, Set<String> taskNos,
            String reason) {
        var active = db.read(() -> submissions.selectActiveForWorkOrder(entityNo, storeNo, workOrderNo).stream()
                .filter(row -> taskNos == null || covers(row, taskNos)).toList());
        var unpaid = active.stream().filter(row -> !TradeState.PAID.equals(row.getTradeState())).toList();
        if (taskNos != null && unpaid.size() < active.size()) throw BeautyReasons.conflict(ALREADY_PAID);
        for (var row : unpaid) reverse(row, reason, false, ALREADY_PAID);
    }

    /** 这次送审是不是盖着其中的任务：建单中的看冻结的选择，绑好的看当前绑定（到店绑上的预约单冻结时还没有任务号，只有绑定）。 */
    boolean covers(BtyServiceSubmission row, Set<String> taskNos) {
        return frozen(row).taskNos().stream().filter(Objects::nonNull).anyMatch(taskNos::contains)
                || boundTasks(row).stream().map(BtyServiceTask::getTaskNo).anyMatch(taskNos::contains);
    }

    /** 取消一张还没付的门店订单，规则见 {@link #reverseAppointment}；{@code paidDetail} 是发现已付时的冲突明细。 */
    private boolean reverse(BtyServiceSubmission observed, String reason, boolean deferWhileCollecting,
            String paidDetail) {
        String entityNo = observed.getEntityNo(), storeNo = observed.getStoreNo();
        boolean placing = placing(observed.getTradeState());
        var row = placing ? drive(entityNo, storeNo, observed.getSubmissionNo(), SYSTEM, true) : observed;
        String state = row.getTradeState();
        if (placing(state)) {
            // 请求还在路上，或零售答不上来：没法取消。爽约留给恢复任务（建好后见预约已不在就取消）；其余稍后再试
            if (deferWhileCollecting) return false;
            throw BeautyReasons.conflict(Action.APPOINTMENT_PREPAY.equals(row.getAction()) ? PAYMENT_IN_PROGRESS
                    : BeautyReasons.CHECKOUT_UNCONFIRMED);
        }
        // 认回来才知道已经付了
        if (placing && TradeState.PAID.equals(state) && !deferWhileCollecting) throw BeautyReasons.conflict(paidDetail);
        if (TradeState.terminal(state) && CHECKOUT_FAILED.equals(row.getFailureCode())) return true;
        if (!TradeState.AWAITING_PAYMENT.equals(state) && !TradeState.CANCELLING.equals(state)) return false;
        try {
            var cancelled = storeOrders.getObject().cancel(entityNo, storeNo, SYSTEM, row.getStoreOrderNo(), reason);
            if (cancelled(cancelled)) onCancelled(entityNo, row.getStoreOrderNo());
            return true;
        } catch (BizException refused) {
            log.warn("[beauty-store-sale] 送审 {} 的门店订单 {} 取消被拒：{}", row.getSubmissionNo(),
                    row.getStoreOrderNo(), refused.errorCode());
            if (COLLECTING.contains(refused.errorCode())) {
                if (!deferWhileCollecting) throw BeautyReasons.conflict(PAYMENT_IN_PROGRESS);
                advance(row, TradeState.CANCELLING, null, null, null, SYSTEM);
                return true;
            }
            state = refresh(entityNo, storeNo, row.getStoreOrderNo());
            if (TradeState.CANCELLED.equals(state)) return true;
            if (received(byStoreOrder(entityNo, storeNo, row.getStoreOrderNo()))) {
                // 已付或部分付款：照零售的进度记下，由门店退款
                if (deferWhileCollecting) return false;
                throw BeautyReasons.conflict(paidDetail);
            }
            // 没收过钱，是别的原因（如支付服务答不清还有没有开着的收款单）：同结果不明，稍后再取消
            if (!deferWhileCollecting) throw BeautyReasons.of(ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE);
            advance(row, TradeState.CANCELLING, null, null, null, SYSTEM);
            return true;
        } catch (RuntimeException unknown) {
            if (!deferWhileCollecting) throw BeautyReasons.of(ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE);
            log.warn("[beauty-store-sale] 送审 {} 的门店订单 {} 取消结果不明，记取消中等恢复：{}", row.getSubmissionNo(),
                    row.getStoreOrderNo(), unknown.toString());
            advance(row, TradeState.CANCELLING, null, null, null, SYSTEM);
            return true;
        }
    }

    /** 收过钱：付清、付了一部分，或付了又退的。 */
    private static boolean received(BtyServiceSubmission row) {
        return TradeState.PAID.equals(row.getTradeState()) || TradeState.REFUNDED.equals(row.getTradeState())
                || row.getTradePaidAmount() != null && row.getTradePaidAmount() > 0;
    }

    /**
     * 只读：一批预约各自的付款状态（取最近一代线上付送审行；金额取自零售那张单，零售暂时查不到时只给本地观察值），按预约号给；
     * 没有线上付的不在里面。查询次数与预约数无关。必须在事务外调用。
     */
    public Map<String, AppointmentPaymentVO> payments(Collection<BtyAppointment> appointments) {
        if (appointments.isEmpty()) return Map.of();
        var latest = new LinkedHashMap<String, BtyServiceSubmission>();
        db.read(() -> submissions.selectList(Wrappers.<BtyServiceSubmission>lambdaQuery()
                .eq(BtyServiceSubmission::getTenantNo, BeautyTenant.NO)
                .in(BtyServiceSubmission::getEntityNo, appointments.stream().map(BtyAppointment::getEntityNo).distinct()
                        .toList())
                .in(BtyServiceSubmission::getAppointmentNo, appointments.stream()
                        .map(BtyAppointment::getAppointmentNo).toList())
                .eq(BtyServiceSubmission::getAction, Action.APPOINTMENT_PREPAY)
                .orderByAsc(BtyServiceSubmission::getId))).forEach(row -> latest.put(row.getAppointmentNo(), row));
        var retail = retailOrders(latest.values());
        return latest.values().stream().collect(Collectors.toMap(BtyServiceSubmission::getAppointmentNo,
                row -> payment(row, retail)));
    }

    /** 送审行挂着的零售门店订单，按单号给；还没建单、零售暂时查不到的不在里面。必须在事务外调用。 */
    Map<String, IndustryStoreOrderPort.View> retailOrders(Collection<BtyServiceSubmission> rows) {
        var refs = rows.stream().filter(row -> row.getStoreOrderNo() != null).map(row -> new IndustryStoreOrderPort.Ref(
                row.getEntityNo(), row.getStoreNo(), row.getStoreOrderNo())).toList();
        if (refs.isEmpty()) return Map.of();
        try {
            return storeOrders.getObject().list(refs).stream()
                    .collect(Collectors.toMap(IndustryStoreOrderPort.View::storeOrderNo, Function.identity()));
        } catch (RuntimeException unavailable) {
            log.info("[beauty-store-sale] {} 张门店订单暂时查不到：{}", refs.size(), unavailable.toString());
            return Map.of();
        }
    }

    private AppointmentPaymentVO payment(BtyServiceSubmission row) {
        return payment(row, retailOrders(List.of(row)));
    }

    private static AppointmentPaymentVO payment(BtyServiceSubmission row,
            Map<String, IndustryStoreOrderPort.View> retail) {
        var order = row.getStoreOrderNo() == null ? null : retail.get(row.getStoreOrderNo());
        return new AppointmentPaymentVO(row.getStoreOrderNo(), row.getTradeState(),
                order == null ? null : order.currency(), order == null ? null : order.totalMinor(),
                order == null ? row.getTradePaidAmount() : Long.valueOf(order.paidMinor()));
    }

    private static boolean cancelled(IndustryStoreOrderPort.View view) {
        return IndustryStoreOrderPort.View.CANCELLED.equals(view.status());
    }

    private static boolean bindable(String tradeState) {
        return TradeState.AWAITING_PAYMENT.equals(tradeState) || TradeState.PAID.equals(tradeState);
    }

    /** 有效的就推它；没有就写新一代（锁预约单判「一个预约最多一行未取消的」），再推。 */
    private BtyServiceSubmission ensurePrepay(String entity, String store, String appointmentNo, String buyerUserNo) {
        AppointmentPersistence.require(buyerUserNo != null && !buyerUserNo.isBlank());
        var row = db.industryTx(() -> {
            var root = db.roots.selectScopedForUpdate(entity, store, appointmentNo);
            if (root == null) throw BizException.of(ErrorCode.NOT_FOUND);
            var active = submissions.selectActivePrepayForUpdate(entity, store, appointmentNo);
            if (!active.isEmpty()) return active.getFirst();
            // 新建只在预约确认、还没到店开单时（到店后未建单的走柜台送审）
            AppointmentPersistence.require(BtyAppointment.CONFIRMED.equals(root.getStatus())
                    && db.roots.countWorkOrders(entity, store, appointmentNo) == 0);
            var items = db.items.selectList(Wrappers.<BtyAppointmentItem>lambdaQuery()
                    .eq(BtyAppointmentItem::getTenantNo, BeautyTenant.NO)
                    .eq(BtyAppointmentItem::getEntityNo, entity)
                    .eq(BtyAppointmentItem::getAppointmentNo, appointmentNo)
                    .eq(BtyAppointmentItem::getStatus, BtyAppointmentItem.CONFIRMED)
                    .orderByAsc(BtyAppointmentItem::getSequenceNo, BtyAppointmentItem::getId));
            AppointmentPersistence.require(!items.isEmpty());
            // 代次（R7）：改项目取消旧单后再建，请求键换一代，不撞唯一键
            int generation = submissions.selectPrepayHistory(entity, store, appointmentNo).size() + 1;
            String namespace = IdempotencyScope.requestHash(Action.APPOINTMENT_PREPAY, entity, store, appointmentNo,
                    Integer.toString(generation));
            var lines = items.stream().map(item -> new FrozenTask(null, item.getAppointmentItemNo(), item.getSkuNo(),
                    null, item.getDefinitionVersionNo(), item.getQty(), item.getUom(), 0, 0, null,
                    prepayLine(item.getAppointmentItemNo()), null)).toList();
            var frozen = new Frozen(SCHEMA_VERSION, namespace, namespace, CONSUMER, CONSUMER_KIND, buyerUserNo, 0, 0,
                    CUSTOMER_USER, null, lines, null, null, null);
            var inserted = new BtyServiceSubmission();
            inserted.setEntityNo(entity);
            inserted.setStoreNo(store);
            inserted.setSubmissionNo(BizKey.next("BTSU"));
            inserted.setAppointmentNo(appointmentNo);
            inserted.setAction(Action.APPOINTMENT_PREPAY);
            inserted.setRequestKeyHash(namespace);
            inserted.setPayloadHash(IdempotencyScope.requestHash(namespace, String.join(",",
                    lines.stream().map(line -> line.selectionRef() + ":" + line.skuNo() + ":"
                            + line.qty().stripTrailingZeros().toPlainString()).toList())));
            inserted.setFrozenCommand(db.json.writeValueAsString(frozen));
            inserted.setStatus(BtyServiceSubmission.STATUS_BOUND);
            inserted.setTradeState(TradeState.PLACING);
            inserted.setTradeObservedAt(UtcTime.now(clock));
            submissions.insert(inserted);
            return inserted;
        });
        return placing(row.getTradeState()) ? settlePlacedPrepay(drive(row, SYSTEM)) : row;
    }

    /** 预约项的订单行号：「BTAP」+ 预约项号摘要，32 位以内（{@code ord_item.source_batch_no}）。 */
    static String prepayLine(String appointmentItemNo) {
        return PREPAY_LINE + IdempotencyScope.requestHash(PREPAY_LINE, appointmentItemNo).substring(0, 28);
    }

    /** 预约的单建好（待付、已付）：在同一事务里给每一行建仲裁行，再前进交易进度。 */
    private BtyServiceSubmission recordPrepay(BtyServiceSubmission row, Frozen frozen,
            IndustryStoreOrderPort.View order) {
        String target = tradeState(order);
        if (!bindable(target)) return advance(row, target, order.storeOrderNo(), order.paidMinor(), null, SYSTEM);
        return db.industryTx(() -> {
            var locked = submissions.selectScopedForUpdate(row.getEntityNo(), row.getStoreNo(), row.getSubmissionNo());
            if (!accepting(locked)) return locked;
            lockGuards(row.getEntityNo(), order.storeOrderNo(), lines(frozen));
            AppointmentPersistence.require(submissions.advanceTrade(row.getEntityNo(), row.getSubmissionNo(),
                    locked.getTradeState(), target, order.storeOrderNo(), order.paidMinor(), null,
                    UtcTime.now(clock), SYSTEM) == 1);
            return submissions.selectScopedForUpdate(row.getEntityNo(), row.getStoreNo(), row.getSubmissionNo());
        });
    }

    /**
     * 建好单之后的收口：预约已到店开单的，补绑到店的任务（规则 11）；建单期间预约已取消或爽约的，取消这张没人要的单
     * （恢复任务下一轮再来）。
     */
    private BtyServiceSubmission settlePlacedPrepay(BtyServiceSubmission row) {
        if (!Action.APPOINTMENT_PREPAY.equals(row.getAction()) || !bindable(row.getTradeState())) return row;
        String entity = row.getEntityNo(), store = row.getStoreNo(), number = row.getAppointmentNo();
        var appointment = db.read(() -> db.roots.selectOne(Wrappers.<BtyAppointment>lambdaQuery()
                .eq(BtyAppointment::getTenantNo, BeautyTenant.NO).eq(BtyAppointment::getEntityNo, entity)
                .eq(BtyAppointment::getStoreNo, store).eq(BtyAppointment::getAppointmentNo, number)));
        if (appointment == null) return row;
        try {
            if (BtyAppointment.CANCELLED.equals(appointment.getStatus()) || BtyAppointment.NO_SHOW.equals(appointment.getStatus())) {
                if (TradeState.AWAITING_PAYMENT.equals(row.getTradeState())) {
                    reverseAppointment(entity, store, number, APPOINTMENT_CANCELLED, true);
                }
            } else {
                var workOrder = workOrderOf(row);
                if (workOrder != null) bindAppointmentOrder(entity, store, workOrder.getWorkOrderNo());
            }
        } catch (RuntimeException failure) {
            log.warn("[beauty-store-sale] 预约送审 {} 建单后收口失败，等恢复：{}", row.getSubmissionNo(),
                    failure.toString());
        }
        return db.read(() -> submissions.selectScoped(entity, store, row.getSubmissionNo()));
    }

    /** 规则 9：一项一行（不按 SKU 合并），门店价 × 数量；买家是顾客本人（R2），没有店员（{@code SYSTEM}）。 */
    private IndustryStoreOrderPort.CreateCommand prepayCommand(BtyServiceSubmission row, Frozen frozen) {
        String entity = row.getEntityNo(), store = row.getStoreNo();
        var lines = new ArrayList<IndustryStoreOrderPort.Line>();
        for (var item : frozen.tasks()) {
            int quantity = item.qty().intValueExact();
            long price = prices.price(entity, store, item.skuNo()).minor();
            lines.add(new IndustryStoreOrderPort.Line(item.clientLineRef(), item.skuNo(), null, quantity,
                    Math.multiplyExact(price, (long) quantity)));
        }
        return new IndustryStoreOrderPort.CreateCommand(entity, store, SYSTEM, CALLER, FULFILLMENT,
                row.getSubmissionNo(), row.getSubmissionNo(), prices.currency(entity), lines, 0, null,
                frozen.actorNo());
    }

    /** 调用者的行业库事务内：按行号顺序建或锁订单每一行的仲裁行（{@code source_qty} = 行数量）。 */
    private TreeMap<String, BtySourceAllocationGuard> lockGuards(String entity, String storeOrderNo,
            TreeMap<String, List<FrozenTask>> lines) {
        var locked = new TreeMap<String, BtySourceAllocationGuard>();
        for (var line : lines.entrySet()) {
            var guard = guards.selectSourceForUpdate(entity, BtyTradeBinding.SOURCE_STORE_ORDER, storeOrderNo,
                    line.getKey());
            if (guard == null) {
                guards.insertStoreSale(entity, BizKey.next("BTSG"), storeOrderNo, line.getKey(),
                        quantity(line.getValue()), UOM);
                guard = guards.selectSourceForUpdate(entity, BtyTradeBinding.SOURCE_STORE_ORDER, storeOrderNo,
                        line.getKey());
            }
            locked.put(line.getKey(), guard);
        }
        return locked;
    }

    /** 送审行那张预约开出的工单；还没到店开单为 null。事务外调用。 */
    private BtyWorkOrder workOrderOf(BtyServiceSubmission row) {
        return db.read(() -> orders.selectOne(Wrappers.<BtyWorkOrder>lambdaQuery()
                .eq(BtyWorkOrder::getTenantNo, BeautyTenant.NO).eq(BtyWorkOrder::getEntityNo, row.getEntityNo())
                .eq(BtyWorkOrder::getStoreNo, row.getStoreNo())
                .eq(BtyWorkOrder::getAppointmentNo, row.getAppointmentNo())));
    }

    /** 规则 11 的事务：锁序同柜台绑定（送审行 → 仲裁 → 工单 → 任务）。 */
    private Void bindArrivalLocked(String entity, String store, String workOrderNo, String number, Frozen frozen) {
        var row = submissions.selectScopedForUpdate(entity, store, number);
        if (row == null || !bindable(row.getTradeState())) return null;
        if (row.getWorkOrderNo() == null) {
            AppointmentPersistence.require(submissions.attachWorkOrder(entity, store, number, workOrderNo, SYSTEM,
                    UtcTime.now(clock)) == 1);
        } else if (!workOrderNo.equals(row.getWorkOrderNo())) {
            return null;
        }
        String storeOrderNo = row.getStoreOrderNo();
        var lines = lines(frozen);
        var lockedGuards = lockGuards(entity, storeOrderNo, lines);
        var root = orders.selectScopedForUpdate(entity, store, workOrderNo);
        if (root == null || Boolean.TRUE.equals(root.getScopeFrozen())
                || !BtyWorkOrder.WORKING.contains(root.getStatus())) {
            return null;
        }
        // 先按预约项号对行，对不上的再按 SKU 对剩下的行（确定的顺序：任务号、冻结的行序），重调得到同一组配对
        var candidates = tasks.selectForWorkOrder(entity, store, workOrderNo).stream()
                .filter(task -> task.getAppointmentItemNo() != null)
                .sorted(Comparator.comparing(BtyServiceTask::getTaskNo)).toList();
        var pairs = new LinkedHashMap<String, FrozenTask>();
        var used = new HashSet<String>();
        for (var task : candidates) {
            frozen.tasks().stream().filter(line -> task.getAppointmentItemNo().equals(line.selectionRef())
                    && !used.contains(line.clientLineRef())).findFirst().ifPresent(line -> {
                        pairs.put(task.getTaskNo(), line);
                        used.add(line.clientLineRef());
                    });
        }
        for (var task : candidates) {
            if (pairs.containsKey(task.getTaskNo())) continue;
            frozen.tasks().stream().filter(line -> line.skuNo().equals(task.getSkuNo())
                    && !used.contains(line.clientLineRef())).findFirst().ifPresent(line -> {
                        pairs.put(task.getTaskNo(), line);
                        used.add(line.clientLineRef());
                    });
        }
        boolean bound = false;
        for (var pair : new TreeMap<>(pairs).entrySet()) {
            var task = tasks.selectScopedForUpdate(entity, store, pair.getKey());
            var line = pair.getValue();
            if (task == null || !workOrderNo.equals(task.getWorkOrderNo())
                    || !BtyServiceTask.PENDING.equals(task.getStatus()) || task.getStartedAt() != null
                    || task.getDoneQty().signum() != 0 || task.getVoidedQty().signum() != 0
                    || !line.skuNo().equals(task.getSkuNo()) || line.qty().compareTo(task.getQty()) != 0
                    || !TaskBindingState.unbound(task, bindings)) {
                continue;
            }
            var guard = guards.selectSourceForUpdate(entity, BtyTradeBinding.SOURCE_STORE_ORDER, storeOrderNo,
                    line.clientLineRef());
            if (guard == null || lockedGuards.get(line.clientLineRef()) == null
                    || guards.allocateStoreSaleQuantity(entity, guard.getGuardNo(), guard.getVersion(),
                            task.getQty(), SYSTEM, UtcTime.now(clock)) != 1) {
                continue;
            }
            long next = task.getBindingRevision() + 1;
            bindings.insertStoreSale(entity, BizKey.next("BTTB"), number, task.getTaskNo(), next, storeOrderNo,
                    line.clientLineRef(), task.getQty(), task.getUom(), guard.getGuardNo());
            AppointmentPersistence.require(tasks.switchBindingRevision(entity, store, task.getTaskNo(),
                    task.getVersion(), task.getBindingRevision(), next, SYSTEM, UtcTime.now(clock)) == 1);
            bound = true;
        }
        if (bound) {
            AppointmentPersistence.require(orders.touchSourceBinding(entity, store, workOrderNo, root.getVersion(),
                    root.getScopeRevision(), SYSTEM, UtcTime.now(clock)) == 1);
        }
        return null;
    }

    // ------------------------------------------------------------------ 查询

    /** 送审行的冻结命令（零售门店订单送审）。 */
    public Frozen frozen(BtyServiceSubmission row) {
        return frozen(db, row);
    }

    static Frozen frozen(AppointmentPersistence db, BtyServiceSubmission row) {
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
        var taskViews = Action.APPOINTMENT_PREPAY.equals(row.getAction()) ? prepayTaskViews(row)
                : storeSaleTaskViews(row, frozen);
        String state = row.getTradeState();
        String status = placing(state) ? BtyServiceTask.SOURCE_PENDING
                : TradeState.REJECTED.equals(state) ? BtyServiceSubmission.STATUS_REJECTED
                : BtyServiceSubmission.STATUS_BOUND;
        List<String> blocking = row.getFailureCode() != null ? List.of(row.getFailureCode())
                : TradeState.AWAITING_PAYMENT.equals(state) || TradeState.PAID.equals(state) ? List.of()
                : List.of(state);
        return new ServiceSubmissionVO(row.getSubmissionNo(), row.getWorkOrderNo(), row.getAction(),
                row.getVersion(), frozen.originalScopeRevision(), frozen.targetScopeRevision(), status, state,
                taskViews, RECOVERY_ACTION, blocking, state,
                order == null ? null : new StoreOrderVO(order.storeOrderNo(), order.status(), order.currency(),
                        order.totalMinor(), order.paidMinor(), discount(order)));
    }

    /** 没有优惠的不带这一项 */
    static Long discount(IndustryStoreOrderPort.View order) {
        return order.discountMinor() == null || order.discountMinor() == 0 ? null : order.discountMinor();
    }

    /** 预约线上付送审行：还没到店（没有工单）就没有任务；到店后是绑到这一送审的那些任务（按预约项出的行）。 */
    private List<SubmissionTaskVO> prepayTaskViews(BtyServiceSubmission row) {
        if (row.getWorkOrderNo() == null) return List.of();
        var currentTasks = query.root(row.getEntityNo(), row.getStoreNo(), row.getWorkOrderNo()).tasks();
        var currentBindings = db.read(() ->
                bindings.selectCurrentForWorkOrder(row.getEntityNo(), row.getStoreNo(), row.getWorkOrderNo()));
        return currentBindings.stream().filter(b -> row.getSubmissionNo().equals(b.getSubmissionNo()))
                .flatMap(binding -> currentTasks.stream().filter(t -> t.getTaskNo().equals(binding.getTaskNo()))
                        .map(task -> new SubmissionTaskVO(task.getTaskNo(), task.getSkuNo(),
                                task.getDefinitionVersionNo(), task.getQty(), task.getUom(), task.getVersion(),
                                task.getBindingRevision(), binding.getSourceLineRef(), "BOUND_OBSERVED")))
                .toList();
    }

    private List<SubmissionTaskVO> storeSaleTaskViews(BtyServiceSubmission row, Frozen frozen) {
        var currentTasks = query.root(row.getEntityNo(), row.getStoreNo(), row.getWorkOrderNo()).tasks();
        var currentBindings = db.read(() ->
                bindings.selectCurrentForWorkOrder(row.getEntityNo(), row.getStoreNo(), row.getWorkOrderNo()));
        return frozen.tasks().stream().map(task -> {
            var current = currentTasks.stream().filter(t -> t.getTaskNo().equals(task.taskNo())).findFirst()
                    .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
            var binding = currentBindings.stream().filter(b -> b.getTaskNo().equals(task.taskNo())
                    && b.getSubmissionNo().equals(row.getSubmissionNo())).findFirst().orElse(null);
            return new SubmissionTaskVO(task.taskNo(), task.skuNo(), task.definitionVersionNo(), task.qty(),
                    task.uom(), current.getVersion(), current.getBindingRevision(),
                    binding == null ? task.clientLineRef() : binding.getSourceLineRef(),
                    binding == null ? "UNBOUND" : "BOUND_OBSERVED");
        }).toList();
    }

    static boolean placing(String tradeState) {
        return TradeState.PLACING.equals(tradeState) || TradeState.UNKNOWN.equals(tradeState);
    }

    /** 还等着原内容的单：没有收场，也没有结果。 */
    private static boolean accepting(BtyServiceSubmission row) {
        return placing(row.getTradeState()) && row.getFailureCode() == null;
    }

    // ------------------------------------------------------------------ 建单与绑定

    private BtyServiceSubmission drive(BtyServiceSubmission seen, String actor) {
        return drive(seen.getEntityNo(), seen.getStoreNo(), seen.getSubmissionNo(), actor, false);
    }

    /**
     * 还在建单的就调零售建单（事务外）再绑定；其余原样返回。先认领，同一次结账同一时刻只有一个请求在路上，没认领到的只返回现状
     * （TDD-美业卡住的结账收场 §2 规则 1、2）。
     *
     * @param cancelling 要取消这次结账：这一次还建不成就直接收场，不等满 {@link #PLACE_ATTEMPTS} 次
     */
    private BtyServiceSubmission drive(String entity, String store, String number, String actor, boolean cancelling) {
        var row = db.read(() -> submissions.selectScoped(entity, store, number));
        if (!placing(row.getTradeState())) return row;
        var frozen = frozen(row);
        if (frozen.pricing() != null) return drivePriced(row, frozen, actor);
        var claimedAt = UtcTime.now(clock);
        var held = db.industryTx(() -> submissions.beginPlacing(entity, number, row.getVersion(), claimedAt,
                claimedAt.minus(PLACING_GRACE), actor) == 1 ? submissions.selectScoped(entity, store, number) : null);
        if (held == null) return db.read(() -> submissions.selectScoped(entity, store, number));
        if (held.getFailureCode() != null) return giveUp(held, frozen, actor);
        boolean prepay = Action.APPOINTMENT_PREPAY.equals(row.getAction());
        boolean asked = false;
        IndustryStoreOrderPort.View order;
        try {
            var command = prepay ? prepayCommand(held, frozen) : createCommand(held, frozen, actor);
            asked = true;
            order = storeOrders.getObject().create(command);
        } catch (BizException refused) {
            if (TRANSIENT.contains(refused.errorCode())) return unknown(held, refused, actor);
            // 零售确定性拒绝（价不符、货号没了、停业等）：终态，任务保持未结，可另起一次送审
            if (asked || row.getVersion() == 0) {
                return settle(held, TradeState.REJECTED, refused.errorCode().name(), actor);
            }
            // 取价就被拒、没问到零售，而以前送过：那时可能建成了，要零售答了才算数
            log.warn("[beauty-store-sale] 送审 {} 现在取不到价：{}，收场", number, refused.toString());
            return giveUp(held, frozen, actor);
        } catch (RuntimeException failure) {
            // 连接失败、服务端异常：结果不明，同一 clientOrderNo 再调会拿回原单
            long attempts = attempts(held);
            if (!cancelling && attempts < PLACE_ATTEMPTS) return unknown(held, failure, actor);
            log.warn("[beauty-store-sale] 送审 {} 第 {} 次仍建不成单，收场", number, attempts, failure);
            return giveUp(held, frozen, actor);
        }
        var placed = prepay ? recordPrepay(held, frozen, order) : bind(held, frozen, order, actor);
        // 认领过期、别人接手时已经了结的，这张单没人认
        if (TradeState.terminal(placed.getTradeState()) && placed.getStoreOrderNo() == null) cancelUnowned(placed, order);
        return placed;
    }

    /** 认领着的这次是第几次向零售建单：写下时版本 0，认领、记结果各加一。 */
    private static long attempts(BtyServiceSubmission held) {
        return (held.getVersion() + 1) / 2;
    }

    /**
     * 建不成的结账收场（TDD-美业卡住的结账收场 §2 规则 3）：记下不再按原内容建单，再用同一个 {@code clientOrderNo} 送一张最简单的
     * 占号单。零售同一单号只建一张，所以拿回来的不是早就建成的原单就是占住号的这张，取消它之后，晚到的请求也只会拿回这张取消了的；
     * 零售明确拒绝就是没有、也没建。答不上来的不放开，下次从这里接着做。
     */
    private BtyServiceSubmission giveUp(BtyServiceSubmission claimed, Frozen frozen, String actor) {
        String entity = claimed.getEntityNo(), store = claimed.getStoreNo(), number = claimed.getSubmissionNo();
        var held = claimed.getFailureCode() != null ? claimed : db.industryTx(() -> submissions.markUnplaceable(entity,
                number, claimed.getVersion(), CHECKOUT_FAILED, UtcTime.now(clock), actor) == 1
                ? submissions.selectScoped(entity, store, number) : null);
        if (held == null) return db.read(() -> submissions.selectScoped(entity, store, number));
        IndustryStoreOrderPort.CreateCommand standIn;
        try {
            standIn = standIn(held, frozen, actor);
        } catch (RuntimeException unavailable) {
            return unknown(held, unavailable, actor);
        }
        IndustryStoreOrderPort.View order;
        try {
            order = storeOrders.getObject().create(standIn);
        } catch (BizException refused) {
            if (TRANSIENT.contains(refused.errorCode())) return unknown(held, refused, actor);
            log.warn("[beauty-store-sale] 送审 {} 没有建成的门店订单，占号也被拒：{}，放开", number, refused.toString());
            return settle(held, TradeState.REJECTED, CHECKOUT_FAILED, actor);
        } catch (RuntimeException unknown) {
            return unknown(held, unknown, actor);
        }
        return abandon(held, order, CHECKOUT_FAILED, actor);
    }

    /** 占号单：选中的第一项，一份，不带行号、优惠、顾客和商品。取不到价的按 0 送，建不建由零售答。 */
    private IndustryStoreOrderPort.CreateCommand standIn(BtyServiceSubmission row, Frozen frozen, String actor) {
        String entity = row.getEntityNo(), store = row.getStoreNo(), number = row.getSubmissionNo();
        boolean service = !frozen.tasks().isEmpty();
        String sku = service ? frozen.tasks().getFirst().skuNo() : frozen.goods().getFirst().skuNo();
        long price;
        try {
            price = (service ? prices.price(entity, store, sku) : prices.goods(entity, store, sku)).minor();
        } catch (BizException offSale) {
            price = 0;
        }
        return new IndustryStoreOrderPort.CreateCommand(entity, store, actor, CALLER, FULFILLMENT, number, number,
                prices.currency(entity), List.of(new IndustryStoreOrderPort.Line(null, sku, null, 1, price)), 0);
    }

    /** 结账已经了结，晚到的请求才拿到单：取消它。取消不成只能人工处理，单号写进日志。 */
    private void cancelUnowned(BtyServiceSubmission row, IndustryStoreOrderPort.View order) {
        try {
            storeOrders.getObject().cancel(row.getEntityNo(), row.getStoreNo(), SYSTEM, order.storeOrderNo(),
                    CHECKOUT_ENDED);
            log.warn("[beauty-store-sale] 送审 {} 已了结，晚到的门店订单 {} 已取消", row.getSubmissionNo(),
                    order.storeOrderNo());
        } catch (RuntimeException failure) {
            log.error("[beauty-store-sale] 送审 {} 已了结，晚到的门店订单 {} 没取消成，要人工处理", row.getSubmissionNo(),
                    order.storeOrderNo(), failure);
        }
    }

    /** 规则 1、2：一次送审一张单；服务按 SKU 合并成行，随单买的商品接在后面，都是门店价 × 数量。 */
    private IndustryStoreOrderPort.CreateCommand createCommand(BtyServiceSubmission row, Frozen frozen, String actor) {
        var services = new ArrayList<ServiceLine>();
        lines(frozen).forEach((ref, selected) -> services.add(new ServiceLine(ref, selected.getFirst().skuNo(),
                quantity(selected).intValueExact())));
        return command(row.getEntityNo(), row.getStoreNo(), actor, row.getSubmissionNo(), services, frozen.goods(),
                frozen.memberNo(), frozen.buyerUserNo(), benefit(frozen.benefit(), frozen.manual(), frozen.expectedTotalMinor()));
    }

    /** 订单里的一行服务：同一个 SKU 的任务合并。 */
    private record ServiceLine(String ref, String skuNo, int quantity) {}

    /**
     * 收款前试算：同样的行、同样的选择此刻会算成多少。只读，不写送审、不占优惠；选的用不上与建单一样整笔拒绝。必须在事务外调用。
     *
     * @param quantities 选中的服务：SKU → 份数
     */
    public CheckoutQuoteVO quote(String entity, String store, String actor, String workOrderNo,
            Map<String, Integer> quantities, List<WorkOrderGoods.Line> goods, SubmitServicesReq.SourceSelection source,
            String buyerUserNo, boolean benefitEnabled) {
        var services = quantities.entrySet().stream().map(e -> new ServiceLine(e.getKey(), e.getKey(), e.getValue()))
                .toList();
        var command = command(entity, store, actor, workOrderNo, services, goods,
                source.counterCustomer() == null ? null : source.counterCustomer().memberNo(), buyerUserNo,
                benefit(source.benefit(), source.manual(), null));
        var priced = storeOrders.getObject().quote(command);
        return new CheckoutQuoteVO(command.currency(), priced.goodsMinor(), priced.totalMinor(), priced.discounts(),
                benefitEnabled);
    }

    /** 什么都没选、也不核对应收的为 null：走零售原来的建单。 */
    private static IndustryStoreOrderPort.Benefit benefit(SubmitServicesReq.BenefitChoice chosen,
            SubmitServicesReq.Reprice manual, Long expectedTotalMinor) {
        if (chosen == null && manual == null && expectedTotalMinor == null) return null;
        return new IndustryStoreOrderPort.Benefit(
                chosen == null ? IndustryStoreOrderPort.Benefit.NONE : chosen.activityMode(),
                chosen == null ? null : chosen.activityNos(), chosen == null ? null : chosen.couponNo(),
                expectedTotalMinor, manual == null ? null : manual.toRetail());
    }

    private IndustryStoreOrderPort.CreateCommand command(String entity, String store, String actor, String orderRef,
            List<ServiceLine> services, List<WorkOrderGoods.Line> goods, String memberNo, String buyerUserNo,
            IndustryStoreOrderPort.Benefit benefit) {
        var lines = new ArrayList<IndustryStoreOrderPort.Line>();
        for (var service : services) {
            long price = prices.price(entity, store, service.skuNo()).minor();
            lines.add(new IndustryStoreOrderPort.Line(service.ref(), service.skuNo(), null, service.quantity(),
                    Math.multiplyExact(price, (long) service.quantity())));
        }
        for (var item : goods) {
            long price = prices.goods(entity, store, item.skuNo()).minor();
            lines.add(new IndustryStoreOrderPort.Line(item.lineRef(), item.skuNo(), null, item.quantity(),
                    Math.multiplyExact(price, (long) item.quantity())));
        }
        return new IndustryStoreOrderPort.CreateCommand(entity, store, actor, CALLER, FULFILLMENT, orderRef, orderRef,
                prices.currency(entity), lines, 0, memberNo, buyerUserNo, benefit);
    }

    /**
     * 走试算的送审（TDD-美业接零售试算与记履约 §4.1）：先认领（同一时刻只有一个在建单），没有试算单就试算并记下，再按它
     * 建单、绑定。试算失败直接拒绝，不改按门店现价；试算单一经记下，重放都用它，不再试算。
     */
    private BtyServiceSubmission drivePriced(BtyServiceSubmission seen, Frozen frozen, String actor) {
        String entity = seen.getEntityNo(), store = seen.getStoreNo(), number = seen.getSubmissionNo();
        boolean first = seen.getVersion() == 0, quoteHere = seen.getQuoteNo() == null;
        var claimedAt = UtcTime.now(clock);
        var held = db.industryTx(() -> submissions.claimPlacing(entity, number, seen.getVersion(), claimedAt,
                claimedAt.minus(PLACING_GRACE), actor) == 1 ? submissions.selectScoped(entity, store, number) : null);
        if (held != null && quoteHere) held = quote(held, actor);
        String storeOrderNo = null;
        for (boolean again = first && quoteHere; held != null && storeOrderNo == null; again = false) {
            try {
                var placed = priced.place(held);
                db.industryTx(() -> submissions.attachPayGroup(entity, number, placed.orderNo(), UtcTime.now(clock),
                        actor));
                storeOrderNo = placed.subOrderNo();
            } catch (BizException refused) {
                boolean expired = refused.errorCode() == ErrorCode.CONFLICT
                        && !UtcTime.now(clock).isBefore(held.getQuoteExpiresAt());
                // 零售的有效期最长两分钟、最短一秒（按五分钟整点截断）：第一次建单就赶上过期，重算一次
                if (again && expired) {
                    held = quote(held, actor);
                    continue;
                }
                // 以前有过结果不明的，那一次可能还在路上：试算单过期之前不能认定没建成
                boolean settled = first || UtcTime.now(clock).isAfter(held.getQuoteExpiresAt().plus(QUOTE_SLACK));
                return settled && !TRANSIENT.contains(refused.errorCode())
                        ? settle(held, TradeState.REJECTED, expired ? PRICING_QUOTE_EXPIRED
                                : refused.errorCode().name(), actor)
                        : unknown(held, refused, actor);
            } catch (RuntimeException unknown) {
                return unknown(held, unknown, actor);
            }
        }
        // 没认领到、试算没成（已记下拒绝）、或等零售时别人已经接手：只返回现状
        if (held == null) return db.read(() -> submissions.selectScoped(entity, store, number));
        IndustryStoreOrderPort.View order;
        try {
            order = storeOrders.getObject().get(entity, store, storeOrderNo);
        } catch (RuntimeException unknown) {
            return unknown(held, unknown, actor);
        }
        return bind(held, frozen, order, actor);
    }

    /**
     * 试算并记下试算单。零售跨过有效期整点时会冲突一次，换个键再算；还不成就把送审记成拒绝——这时还没有单，不必留结果不明。
     *
     * @return 带试算单的送审行；试算没成、或别人已经接手时为空
     */
    private BtyServiceSubmission quote(BtyServiceSubmission row, String actor) {
        String entity = row.getEntityNo(), store = row.getStoreNo(), number = row.getSubmissionNo();
        for (int attempt = 0; ; attempt++) {
            PricingCheckoutPort.QuoteVO quote;
            try {
                quote = priced.quote(row, attempt);
            } catch (BizException refused) {
                if (attempt == 0 && refused.errorCode() == ErrorCode.CONFLICT) continue;
                log.warn("[beauty-store-sale] 送审 {} 试算被拒：{}", number, refused.toString());
                settle(row, TradeState.REJECTED, TRANSIENT.contains(refused.errorCode()) ? PRICING_QUOTE_UNAVAILABLE
                        : PRICING_QUOTE_FAILED, actor);
                return null;
            } catch (RuntimeException unavailable) {
                log.warn("[beauty-store-sale] 送审 {} 试算没有应答：{}", number, unavailable.toString());
                settle(row, TradeState.REJECTED, PRICING_QUOTE_UNAVAILABLE, actor);
                return null;
            }
            return db.industryTx(() -> submissions.attachQuote(entity, number, row.getQuoteNo(), quote.quoteNo(),
                    quote.confirmationDigest(), expiry(quote), UtcTime.now(clock), actor) == 1
                    ? submissions.selectScoped(entity, store, number) : null);
        }
    }

    /** 记下认领着的这一次的结果；等零售期间别人已经接手（版本变了）就不动，由接手的那次定结果。 */
    private BtyServiceSubmission settle(BtyServiceSubmission held, String target, String failureCode, String actor) {
        return db.industryTx(() -> {
            var locked = submissions.selectScopedForUpdate(held.getEntityNo(), held.getStoreNo(),
                    held.getSubmissionNo());
            return locked.getVersion().equals(held.getVersion())
                    ? advanceLocked(locked, target, null, null, failureCode, actor) : locked;
        });
    }

    private static LocalDateTime expiry(PricingCheckoutPort.QuoteVO quote) {
        return LocalDateTime.ofInstant(Instant.parse(quote.expiresAt()), ZoneOffset.UTC);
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
        if (!accepting(row)) return row;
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
        boolean goodsOnly = frozen.tasks().isEmpty();
        require(root != null && (goodsOnly ? root.billable()
                : !root.getScopeFrozen() && BtyWorkOrder.WORKING.contains(root.getStatus())), "WORK_ORDER_CHANGED");
        var locked = new ArrayList<BtyServiceTask>();
        for (var task : frozen.tasks().stream().sorted(Comparator.comparing(FrozenTask::taskNo)).toList()) {
            var current = tasks.selectScopedForUpdate(entity, store, task.taskNo());
            require(task.stillOpen(current, row.getWorkOrderNo(), bindings), "TASK_CHANGED");
            locked.add(current);
        }
        for (var line : lines.entrySet()) {
            var guard = lockedGuards.get(line.getKey());
            require(guards.allocateStoreSaleQuantity(entity, guard.getGuardNo(), guard.getVersion(),
                    quantity(line.getValue()), actor, UtcTime.now(clock)) == 1, "SOURCE_QUANTITY_EXCEEDED");
        }
        for (var task : locked) {
            var selected = frozen.tasks().stream().filter(t -> t.taskNo().equals(task.getTaskNo())).findFirst()
                    .orElseThrow();
            long next = task.getBindingRevision() + 1;
            bindings.insertStoreSale(entity, BizKey.next("BTTB"), number, task.getTaskNo(), next, storeOrderNo,
                    selected.clientLineRef(), task.getQty(), task.getUom(),
                    lockedGuards.get(selected.clientLineRef()).getGuardNo());
            require(tasks.switchBindingRevision(entity, store, task.getTaskNo(), task.getVersion(),
                    task.getBindingRevision(), next, actor, UtcTime.now(clock)) == 1, "TASK_CHANGED");
        }
        require(goodsOnly || orders.touchSourceBinding(entity, store, root.getWorkOrderNo(), root.getVersion(),
                root.getScopeRevision(), actor, UtcTime.now(clock)) == 1, "WORK_ORDER_CHANGED");
        AppointmentPersistence.require(submissions.advanceTrade(entity, number, row.getTradeState(), target,
                storeOrderNo, order.paidMinor(), null, UtcTime.now(clock), actor) == 1);
        return submissions.selectScopedForUpdate(entity, store, number);
    }

    /**
     * 零售已建单、本地却绑不上：取消那张单并记 {@code CANCELLED}。取消被拒时不绑任务：没付清的（有人正在付）记
     * {@code CANCELLING}，恢复任务一直取消到成功；已付的记 {@code PAID}，列进收退款异常待办，由门店退款。取消结果不明则记
     * 结果不明，下一轮恢复再来。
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
            String state = tradeState(order);
            return advance(row, TradeState.AWAITING_PAYMENT.equals(state) ? TradeState.CANCELLING : state,
                    order.storeOrderNo(), order.paidMinor(), reason, actor);
        } catch (RuntimeException unknown) {
            return unknown(row, unknown, actor);
        }
    }

    private BtyServiceSubmission unknown(BtyServiceSubmission row, RuntimeException cause, String actor) {
        log.warn("[beauty-store-sale] 送审 {} 建单结果不明，等恢复：{}", row.getSubmissionNo(), cause.toString());
        // 试算那条路途中会再记试算单、支付组号，不能按版本比
        return row.getQuoteNo() != null ? advance(row, TradeState.UNKNOWN, null, null, null, actor)
                : settle(row, TradeState.UNKNOWN, row.getFailureCode(), actor);
    }

    /** 交易进度只前进：不是允许的前进（并发已推进、重复）就原样返回当前行。 */
    private BtyServiceSubmission advance(BtyServiceSubmission row, String target, String storeOrderNo, Long paidMinor,
            String failureCode, String actor) {
        return db.industryTx(() -> {
            var locked = submissions.selectScopedForUpdate(row.getEntityNo(), row.getStoreNo(), row.getSubmissionNo());
            return advanceLocked(locked, target, storeOrderNo, paidMinor, failureCode, actor);
        });
    }

    private BtyServiceSubmission advanceLocked(BtyServiceSubmission row, String target, String storeOrderNo,
            Long paidMinor, String failureCode, String actor) {
        String entity = row.getEntityNo(), store = row.getStoreNo();
        boolean advanced = submissions.advanceTrade(entity, row.getSubmissionNo(), row.getTradeState(), target,
                storeOrderNo, paidMinor, failureCode, UtcTime.now(clock), actor) == 1;
        if (advanced && (TradeState.REJECTED.equals(target) || TradeState.CANCELLED.equals(target))
                && frozen(row).pricing() != null) {
            // 零售一个来源版本只建一张单：让出这个工单版本，改价后才能再试算、再送审（工单已关就不用了）
            var root = orders.selectScopedForUpdate(entity, store, row.getWorkOrderNo());
            if (root != null) {
                orders.touchSourceBinding(entity, store, root.getWorkOrderNo(), root.getVersion(),
                        root.getScopeRevision(), actor, UtcTime.now(clock));
            }
        }
        if (advanced && CHECKOUT_FAILED.equals(row.getFailureCode())
                && (TradeState.REJECTED.equals(target) || TradeState.CANCELLED.equals(target))) {
            db.audit.record(BeautyAudit.Action.CHECKOUT_ABANDON, entity, store,
                    row.getWorkOrderNo() == null ? row.getAppointmentNo() : row.getWorkOrderNo(), null,
                    BeautyAudit.facts("submissionNo", row.getSubmissionNo(), "workOrderNo", row.getWorkOrderNo(),
                            "appointmentNo", row.getAppointmentNo(), "storeOrderNo", storeOrderNo));
        }
        return submissions.selectScopedForUpdate(entity, store, row.getSubmissionNo());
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
    private boolean cancelAppointment(BtyAppointment root, String reason) {
        var scope = AppointmentPersistence.scope(root);
        var hold = root.getHoldNo() == null ? null : db.booking.hold(scope, root.getHoldNo()).orElse(null);
        if (hold == null || !hold.current() || hold.startedAt() != null) {
            log.warn("[beauty-store-sale] 预约 {} 的任务已全部作废，但占用 {} 不能释放，预约保持原状", root.getAppointmentNo(),
                    root.getHoldNo());
            return false;
        }
        var released = db.booking.release(scope, AppointmentPersistence.source(root),
                new BeautyBooking.Target(hold.holdNo(), hold.version()), reason);
        if (!released.succeeded()) {
            log.warn("[beauty-store-sale] 预约 {} 的任务作废后释放占用 {} 被拒：{}，预约保持原状", root.getAppointmentNo(),
                    hold.holdNo(), released.rejection());
            return false;
        }
        db.items.cancelConfirmed(root.getEntityNo(), root.getAppointmentNo());
        if (notices != null && BtyAppointment.CONFIRMED.equals(root.getStatus())) notices.appointmentReleased(root);
        root.setStatus(BtyAppointment.CANCELLED);
        AppointmentPersistence.require(db.roots.updateById(root) == 1);
        return true;
    }

    /**
     * 任务全部作废、从没开过工：预约取消、占用整单释放，工单作废，两边一起。预约因占用不能释放而保持原状时，工单也不动，
     * 交给门店处理。没有预约的现场单只作废工单。
     */
    private boolean voidWorkOrder(BtyWorkOrder order, BtyAppointment appointment, String reason, String actor) {
        if (!BtyWorkOrder.OPEN.equals(order.getStatus()) || order.getStartedAt() != null || appointment != null
                && !(BtyAppointment.ARRIVED.equals(appointment.getStatus()) && cancelAppointment(appointment, reason))) {
            log.warn("[beauty-store-sale] 工单 {} 的任务已全部作废，但工单或预约不能作废，保持原状，由门店处理",
                    order.getWorkOrderNo());
            return false;
        }
        AppointmentPersistence.require(orders.voidUnstarted(order.getEntityNo(), order.getStoreNo(),
                order.getWorkOrderNo(), order.getVersion(), actor, UtcTime.now(clock)) == 1);
        return true;
    }

    /**
     * 调用者已锁预约单与任务：作废的任务对应的预约项目立即释放占用；到店加项没有预约项目，跳过。占用不是当前的或释放
     * 被拒，与 {@link #cancelAppointment} 一样只记日志，退款照样记下。
     */
    private boolean releaseItems(BtyAppointment root, List<BtyServiceTask> voided) {
        var hold = currentHold(root);
        if (hold == null) return false;
        boolean all = true;
        for (var task : voided) {
            if (task.getAppointmentItemNo() == null) continue;
            var released = db.booking.releaseItem(AppointmentPersistence.scope(root),
                    AppointmentPersistence.source(root),
                    new BeautyBooking.Target(hold.holdNo(), hold.version()), task.getAppointmentItemNo());
            if (!released.succeeded()) {
                log.warn("[beauty-store-sale] 预约 {} 作废的项目 {} 释放占用 {} 被拒：{}", root.getAppointmentNo(),
                        task.getAppointmentItemNo(), hold.holdNo(), released.rejection());
                all = false;
            }
        }
        return all;
    }

    /** 工单因退款作废而收尾后收掉整张占用；占用不是当前的或被拒，同样只记日志，工单照样收尾。 */
    private boolean finishHold(BtyAppointment root) {
        var hold = currentHold(root);
        if (hold == null) return false;
        var finished = db.booking.finish(AppointmentPersistence.scope(root), AppointmentPersistence.source(root),
                new BeautyBooking.Target(hold.holdNo(), hold.version()));
        if (!finished.succeeded()) {
            log.warn("[beauty-store-sale] 预约 {} 工单已收尾，但收掉占用 {} 被拒：{}", root.getAppointmentNo(),
                    hold.holdNo(), finished.rejection());
        }
        return finished.succeeded();
    }

    /** 预约当前的占用；缺失或已不是当前的记日志、回空。 */
    private BeautyBooking.Hold currentHold(BtyAppointment root) {
        var hold = root.getHoldNo() == null ? null
                : db.booking.hold(AppointmentPersistence.scope(root), root.getHoldNo()).orElse(null);
        if (hold != null && hold.current()) return hold;
        log.warn("[beauty-store-sale] 预约 {} 有项目作废，但占用 {} 不是当前的，占用未动", root.getAppointmentNo(),
                root.getHoldNo());
        return null;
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
