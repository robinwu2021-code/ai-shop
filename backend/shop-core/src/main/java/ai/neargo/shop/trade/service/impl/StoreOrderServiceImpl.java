package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import ai.neargo.shop.spi.marketing.TimesCardSalePort;
import ai.neargo.shop.spi.member.PosSaleMemberPort;
import ai.neargo.shop.spi.trade.OrderLogAction;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper;
import org.springframework.beans.factory.annotation.Autowired;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.pricing.TaxClass;
import ai.neargo.shop.numbering.DocumentSource;
import ai.neargo.shop.numbering.DocumentType;
import ai.neargo.shop.numbering.store.DocumentNumberCoordinator;
import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.spi.product.GoodsPricingPolicyPort;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.GoodsQueryPort.SkuSnapshot;
import ai.neargo.shop.spi.product.SaleRestrictionPort;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.trade.OfflineTableBillPort;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import ai.neargo.shop.trade.delivery.OrderLineDelivery;
import ai.neargo.shop.trade.delivery.SellableKinds;
import ai.neargo.shop.trade.delivery.SellableKinds.Route;
import ai.neargo.shop.trade.entity.OrdInvoiceDataFill;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers;
import ai.neargo.shop.trade.mapper.TradeMappers.InvoiceDataFillMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderItemMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.PriceQuoteMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import ai.neargo.shop.trade.order.refund.policy.LineShares;
import ai.neargo.shop.trade.order.service.create.CheckoutDigests;
import ai.neargo.shop.trade.policy.InvoiceReadinessPolicy;
import ai.neargo.shop.trade.policy.PriceQuoteStatus;
import ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus;
import ai.neargo.shop.trade.service.StoreOrderService;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.StoreTerminalPaymentService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ai.neargo.shop.trade.order.StoreOrderIndustryPolicy;
import ai.neargo.shop.trade.order.StoreOrderValues;
import ai.neargo.shop.trade.order.projection.StoreOrderProjection;
import ai.neargo.shop.trade.order.machine.order.OrderContext;
import ai.neargo.shop.trade.order.machine.order.OrderEvent;
import ai.neargo.shop.trade.order.statemachine.Actor;
import ai.neargo.shop.trade.order.transition.TradeStatusWriter;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.RefundKind;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql;
import ai.neargo.shop.spi.trade.OrderEvents;

/**
 * 门店零售单的唯一实现（TDD-统一订单与开票资料 P1 / P2）。
 *
 * <p><b>P2</b>：自订行可选门店常用品项（带出品名与课税别，零税率 / 免税不需另授权）、没填课税别取门店默认课税别；
 * 本单开票时机存 {@code ord_order.invoice_timing}；{@code paidMinor} 读已挂收款（{@link StoreOrderSettlementService}）。
 *
 * <p><b>库表口径</b>：{@code customer_kind='WALK_IN'}、{@code admission_kind='STORE_SALE'}、{@code caller='POS'}
 * （V693 约束新支），{@code operation_no} 存幂等键的 SHA-256，{@code client_order_no} 门店内唯一（V692）。
 * 整单优惠落子单 {@code discount_amount}（不落负数订单行）：订单列表、退款分摊（{@link LineShares}）与发票来源
 * 都已按「商品 − 优惠 = 实付」读，负数行会让它们各自多一种情况。
 *
 * <p><b>事务</b>：建单在单号预留之外开事务（{@link DocumentNumberCoordinator#transaction} 要求），
 * 买受人与订单同一事务写入，买受人不合规整单回滚。补资料、取消锁子单行串行化。
 *
 * <p>作用域由调用方给定并显式带进每条查询，所以统一绕开数据域拦截（同一事实不判两次）。
 */
@Service
public class StoreOrderServiceImpl implements StoreOrderService {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(StoreOrderServiceImpl.class);

    /** 订单改造 K2：取消（P2）经状态机 */
    private TradeStatusWriter statusWriter;

    @org.springframework.beans.factory.annotation.Autowired
    public void setStatusWriter(TradeStatusWriter statusWriter) {
        this.statusWriter = statusWriter;
    }

    private ai.neargo.shop.event.EventPublisher events;

    @org.springframework.beans.factory.annotation.Autowired
    public void setEvents(ai.neargo.shop.event.EventPublisher events) {
        this.events = events;
    }

    /** 订单改造 D2：建单后刷新门店订单的投影列（测试里手工构造时可以没有） */
    private StoreOrderProjection projection;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setProjection(StoreOrderProjection projection) {
        this.projection = projection;
    }

    static final String TENANT = "MAIN";
    static final String WALK_IN = "WALK_IN";
    static final String STORE_SALE = ai.neargo.shop.trade.order.StoreOrderValues.Admission.STORE_SALE;
    static final String CALLER = ai.neargo.shop.trade.order.StoreOrderValues.Caller.RETAIL;  // 订单改造 D2：旧行由发布脚本 42 从 POS 改过来
    static final String SOURCE_TYPE = "SUB_ORDER";
    static final String SOURCE_GOODS = "GOODS";
    static final String SOURCE_ENTERED = "ENTERED";
    static final String SOURCE_FILLED = "FILLED";
    /** 自订行选了门店常用品项（P2） */
    static final String SOURCE_STORE_ITEM = "STORE_ITEM";
    /** 自订行没填课税别，取门店默认课税别（P2） */
    static final String SOURCE_STORE_DEFAULT = "STORE_DEFAULT";

    /** 活动名额与券：建单事务里占，取消时放（TDD-试算与报价统一 §6.4） */
    @Autowired private OrderBenefitPort benefits;
    @Autowired private PosSaleMemberPort posMembers;
    /** 建单前判门店能不能接单（70110）；缺装配时不拦 —— 与下单落店「查不到按营业」同一口径 */
    @Autowired(required = false) private ai.neargo.shop.spi.user.StoreDirectoryPort storeDirectory;
    @Autowired private PosActivitySaleMapper posFacts;
    /** 次卡能不能卖；手工构造的测试里没有 */
    @Autowired(required = false) private TimesCardSalePort timesCards;
    /** 柜台报价：建单同一事务标成已用；取消时查这一单用没用券 */
    @Autowired private PriceQuoteMapper counterQuotes;
    /** 临时停售与限量；手工构造的测试里没有 */
    @Autowired private SaleRestrictionPort saleRestrictions;
    /** SKU 行建单锁、付清扣（{@link StoreOrderSettlementServiceImpl}）、取消放；lockNo = 子单号（TDD-统一订单与开票资料 P3 增量 · AC13） */
    @Autowired private StockPort stock;
    /** 指定终端收款（TDD-门店销售单指定终端收款）：P3 还可能刷卡时不能取消销售单，否则钱会落到已取消的单上 */
    @Autowired private ObjectProvider<StoreTerminalPaymentService> terminalPayments;

    @Autowired private ObjectProvider<OfflineTableBillPort> tableBills;

    @Autowired private OrderLineDelivery lineDelivery;
    /** 实付、活动摊到行都落在这个币种的步长上，与报价同一摊法（TDD-试算与报价统一 §3.1） */
    @Autowired private CashSteps cashSteps;

    private final OrderMapper orders;
    private final SubOrderMapper subOrders;
    private final OrderItemMapper items;
    private final InvoiceDataFillMapper fills;
    private final GoodsQueryPort goods;
    private final GoodsPricingPolicyPort pricingPolicies;
    private final StoreOwnershipWritePort ownership;
    private final DocumentNumberCoordinator numbers;
    /** 打包排除发票模块时没有实现：准备度按「未开票、买受人未设」显示，带买受人建单回 26001 */
    private final ObjectProvider<InvoicePort> invoices;
    private final TransactionTemplate writes;
    /** 已挂收款合计（P2）：视图的 paidMinor、取消前判「有没有收过钱」 */
    private final StoreOrderSettlementService settlements;

    public StoreOrderServiceImpl(OrderMapper orders, SubOrderMapper subOrders, OrderItemMapper items,
            InvoiceDataFillMapper fills, GoodsQueryPort goods, GoodsPricingPolicyPort pricingPolicies,
            StoreOwnershipWritePort ownership,
            @Qualifier("coreDocumentNumberCoordinator") DocumentNumberCoordinator numbers,
            ObjectProvider<InvoicePort> invoices,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager,
            StoreOrderSettlementService settlements) {
        this.orders = orders;
        this.subOrders = subOrders;
        this.items = items;
        this.fills = fills;
        this.goods = goods;
        this.pricingPolicies = pricingPolicies;
        this.ownership = ownership;
        this.numbers = numbers;
        this.invoices = invoices;
        this.writes = new TransactionTemplate(manager);
        this.settlements = settlements;
    }

    @Override
    public <T> T withHeldSale(Scope scope, CreateCmd cmd,
            java.util.function.Function<Supplier<StoreSaleView>, T> checkout) {
        return placeSale(scope, cmd, write -> checkout.apply(() -> get(scope, write.get())));
    }

    /**
     * 门店销售单只有这一条路建成（TDD-建单收成一处 §5）：柜台、挂单、离线补传、行业结帐都经这里，各自认重放的办法留在外面。
     *
     * @param inTransaction 在建单的交易事务里跑，拿到的是「写单并回订单号」；挂单在写之前锁自己的行，写完标成已建单
     */
    private <T> T placeSale(Scope scope, CreateCmd cmd, java.util.function.Function<Supplier<String>, T> inTransaction) {
        // 停用 / 停业 / 下线 / 套餐只读的店不开新单（TDD-门店状态三维拆分 AC8）；离线单货已经拿走，照收
        if (storeDirectory != null && cmd.source().offline() == null) {
            storeDirectory.state(scope.storeNo())
                    .ifPresent(ai.neargo.shop.spi.user.StoreAvailability::requireAcceptingOrders);
        }
        // D2：原单必须是本店的门店销售单（号码不是凭证，按门店归属校验）；旧单号、新单号都认
        String replaces = cmd.replacesStoreOrderNo() == null ? null
                : unscoped(() -> requireOrder(scope, cmd.replacesStoreOrderNo())).getStoreOrderNo();
        var plan = plan(scope, cmd);
        var keyHash = CheckoutDigests.hash(cmd.idempotencyKey());
        // 锁写商品库、单写交易库：锁之后交易事务没提交成，锁不会跟着回滚，要自己放（release 幂等，同库时是空操作）
        var locked = new java.util.concurrent.atomic.AtomicReference<String>();
        try {
            // 订单改造 K3：单店零售单不再建合并支付单，只取门店订单号
            return unscoped(() -> numbers.withReservation(Map.of(DocumentType.TRADE_SUBORDER, 1),
                    () -> ownership.withStoreLock(TENANT, scope.entityNo(), scope.storeNo(),
                            () -> writes.execute(tx -> inTransaction.apply(
                                    () -> insert(scope, cmd, keyHash, replaces, plan, locked))))));
        } catch (RuntimeException failure) {
            releaseAbandoned(locked.get());
            throw failure;
        }
    }

    // ------------------------------------------------------------------ create

    @Override
    public OfflineImportResult importOffline(Scope scope, OfflineImportCmd cmd) {
        var now = java.time.Instant.now();
        if (cmd.orderedAt().isBefore(now.minus(OFFLINE_WINDOW)) || cmd.orderedAt().isAfter(now.plus(OFFLINE_SKEW))) {
            throw offlineRefused("OFFLINE_ORDER_TIME_INVALID");
        }
        var recorded = unscoped(() -> byClientNo(scope, cmd.clientOrderNo()));
        boolean duplicate = recorded != null;
        if (!duplicate) requireOfflineSellable(scope, cmd);
        long discount = cmd.lines().stream().filter(l -> !l.gift()).mapToLong(OfflineLine::discountMinor).reduce(0, Math::addExact);
        var lines = cmd.lines().stream().map(l -> new LineCmd(l.skuNo() == null ? OrdItem.LINE_CUSTOM : OrdItem.LINE_SKU,
                l.skuNo(), l.quantity(), l.gift() ? 0 : l.unitPriceMinor(), l.name(), l.taxType(), null)).toList();
        long total = lines.stream().mapToLong(l -> Math.multiplyExact(l.unitPriceMinor(), (long) l.quantity()))
                .reduce(0, Math::addExact) - discount;
        if (total != cmd.totalMinor()) throw offlineRefused("OFFLINE_ORDER_TOTAL_MISMATCH");
        // 会员先认：排在餐饮结帐前面，认会员出了错那桌也还没动
        String memberUser = duplicate ? recorded.getUserNo() : offlineMemberUser(scope, cmd);
        String memberNo = memberUser == null ? null : cmd.memberNo();
        if (!duplicate && cmd.tableCode() != null) {
            var onBill = importToTableBill(scope, cmd, memberUser);
            if (onBill != null) return onBill;
        }
        // 成交价、课税别当时已定，钱也收了：不再看上传的人有没有改价权限
        var view = create(new Scope(scope.entityNo(), scope.storeNo(), scope.operatorNo(), true, true),
                new CreateCmd(cmd.idempotencyKey(), cmd.clientOrderNo(), "POS", cmd.currency(), lines,
                        discount == 0 ? List.of() : List.of(new AdjustmentCmd("DISCOUNT", null, -discount)), null, "MANUAL",
                        null, memberNo, null,
                        new Source(null, null, cmd.quickPay() ? KIND_QUICK_PAY : KIND_NORMAL,
                                new Offline(cmd.orderedAt(), cmd.staffNo())),
                        offlineRemark(cmd, memberUser)));
        return new OfflineImportResult(view.storeOrderNo(), view.storeOrderNo(), memberNo, duplicate);
    }

    /** 会员没有顾客账号、不是本店的、已拉黑：钱已经收了，单照收、不挂会员，回空。别的错是暂时的，照抛，让机台稍后重送 */
    private String offlineMemberUser(Scope scope, OfflineImportCmd cmd) {
        if (cmd.memberNo() == null) return null;
        try {
            return posMembers.userOf(TENANT, scope.entityNo(), scope.storeNo(), cmd.memberNo());
        } catch (BizException refused) {
            if (!MEMBER_NOT_ATTACHABLE.contains(refused.errorCode())) throw refused;
            log.info("[store-order] 离线单 {} 的会员 {} 挂不上：{}", cmd.clientOrderNo(), cmd.memberNo(), refused.errorCode());
            return null;
        }
    }

    /** 说的是「这位会员挂不上」、重送也不会变的错误码 */
    private static final Set<ErrorCode> MEMBER_NOT_ATTACHABLE = Set.of(ErrorCode.NOT_FOUND);

    /** 没挂上的会员号留在备注里，店员查得到；以后也不自动补挂 */
    private static String offlineRemark(OfflineImportCmd cmd, String memberUser) {
        String remark = "離線單 " + cmd.localNo() + "（機台 " + cmd.deviceId() + "）";
        return cmd.memberNo() == null || memberUser != null ? remark : remark + "；會員 " + cmd.memberNo() + " 未掛上";
    }

    /** 餐饮整桌：标成离线单的是结帐建的门店订单，不另建；{@code operation_no} 改记这次的幂等键，关桌后重送也认得。对不上回空 */
    private OfflineImportResult importToTableBill(Scope scope, OfflineImportCmd cmd, String memberUser) {
        String keyHash = CheckoutDigests.hash(cmd.idempotencyKey());
        var prior = unscoped(() -> subOrders.selectOne(storeOrders(scope).eq("operation_no", keyHash)
                .eq("pay_scene", SCENE_OFFLINE).last("LIMIT 1")));
        if (prior != null) {
            return new OfflineImportResult(prior.getStoreOrderNo(), prior.getStoreOrderNo(),
                    memberUser != null && memberUser.equals(prior.getUserNo()) ? cmd.memberNo() : null, true);
        }
        var port = tableBills.getIfAvailable();
        String no = port == null ? null : port.storeOrderOf(new OfflineTableBillPort.PaidTable(
                scope.entityNo(), scope.storeNo(), scope.operatorNo(), cmd.tableCode(), cmd.clientOrderNo(),
                cmd.orderedAt(), cmd.currency(), cmd.totalMinor())).orElse(null);
        if (no == null) return null;
        String remark = offlineRemark(cmd, memberUser);
        int marked = unscoped(() -> subOrders.update(null, new UpdateWrapper<OrdSubOrder>()
                .eq("tenant_no", TENANT).eq("entity_no", scope.entityNo()).eq("store_no", scope.storeNo())
                .eq("store_order_no", no).eq("status", OrdSubOrder.WAIT_PAY).isNull("pay_scene")
                .set("pay_scene", SCENE_OFFLINE).set("operation_no", keyHash).set("invoice_timing", "MANUAL")
                .set("operator_no", cmd.staffNo())
                // 原来的备注留着；放不下时截的是它，离线单号与会员号一定完整
                .setSql("remark=CASE WHEN remark IS NULL OR remark='' THEN {0} ELSE CONCAT(LEFT(remark,{1}),'；',{0}) END",
                        remark, REMARK_MAX - 1 - remark.length())
                .set("checkout_at", java.time.LocalDateTime.ofInstant(cmd.orderedAt(), java.time.ZoneId.systemDefault()))
                .set(memberUser != null, "user_no", memberUser)));
        // 同时被别的离线单认走、或刚被付清取消：照旧另记一张
        return marked == 0 ? null : new OfflineImportResult(no, no, memberUser == null ? null : cmd.memberNo(), false);
    }

    /** {@code ord_store_order.remark} 的长度 */
    private static final int REMARK_MAX = 255;

    /** 离线单最早补 30 天前的；比服务端快 5 分钟以上当机台时间不准 */
    private static final java.time.Duration OFFLINE_WINDOW = java.time.Duration.ofDays(30);
    private static final java.time.Duration OFFLINE_SKEW = java.time.Duration.ofMinutes(5);

    /** 卡要服务端开，虚拟商品没人能发，离线都卖不了 */
    private void requireOfflineSellable(Scope scope, OfflineImportCmd cmd) {
        var skuNos = cmd.lines().stream().map(OfflineLine::skuNo).filter(java.util.Objects::nonNull).distinct().toList();
        if (!skuNos.isEmpty() && goods.snapshot(skuNos, Map.of(scope.entityNo(), scope.storeNo())).values().stream()
                .anyMatch(sku -> !SellableKinds.sellable(Route.OFFLINE, sku.categoryType()))) {
            throw offlineRefused("OFFLINE_ORDER_LINE_UNSUPPORTED");
        }
    }

    /** 原因码放 data.reason，收银机按它分「要人处理」 */
    private static BizException offlineRefused(String reason) {
        return new BizDetailedException(ErrorCode.BAD_REQUEST, Map.of("reason", reason));
    }

    @Override
    public StoreSaleView create(Scope scope, CreateCmd cmd) {
        String keyHash = CheckoutDigests.hash(cmd.idempotencyKey());
        var prior = unscoped(() -> byClientNo(scope, cmd.clientOrderNo()));
        if (prior != null) return view(scope, prior);
        var reused = unscoped(() -> subOrders.selectOne(storeOrders(scope).eq("operation_no", keyHash).last("LIMIT 1")));
        if (reused != null) throw BizException.of(ErrorCode.CONFLICT);
        String orderNo;
        try {
            orderNo = placeSale(scope, cmd, Supplier::get);
        } catch (DuplicateKeyException race) {
            // 同一 clientOrderNo 并发双写：唯一键兜住，输的一路读回赢家那单
            var winner = unscoped(() -> byClientNo(scope, cmd.clientOrderNo()));
            if (winner == null) throw race;
            return view(scope, winner);
        }
        return get(scope, orderNo);
    }

    /**
     * 订单改造 V2：行业结帐建的门店订单按行业策略表（{@link StoreOrderIndustryPolicy}）收；零售不带 caller，也不带履约方式、买家 userNo。
     * 买家 userNo（H5）与会员号（柜台）至多给一个。
     *
     * @return 行业的策略；零售为空
     */
    private static StoreOrderIndustryPolicy policy(CreateCmd cmd) {
        var source = cmd.source();
        if (source.caller() == null) {
            if (source.fulfillment() != null || source.buyerUserNo() != null) throw BizException.of(ErrorCode.BAD_REQUEST);
            return null;
        }
        var policy = StoreOrderIndustryPolicy.of(source.caller())
                .filter(p -> source.fulfillment() != null && p.fulfillments().contains(source.fulfillment()))
                .orElseThrow(() -> BizException.of(ErrorCode.BAD_REQUEST));
        // 行业自己报的活动不收；带着零售算好的报价来的（TDD-行业结账用活动和券）才留活动事实
        if (cmd.activityFactsVersion() != null && cmd.quoted() == null || cmd.replacesStoreOrderNo() != null
                || source.buyerUserNo() != null && cmd.memberNo() != null)
            throw BizException.of(ErrorCode.BAD_REQUEST);
        return policy;
    }

    private static boolean industry(CreateCmd cmd) {
        return policy(cmd) != null;
    }

    /** 快捷支付只有手输金额：带货号、活动、改由别的单替代、行业来源都不是快捷支付 */
    private static String kind(CreateCmd cmd) {
        String kind = cmd.source().orderKind();
        if (kind == null || KIND_NORMAL.equals(kind)) return KIND_NORMAL;
        if (!KIND_QUICK_PAY.equals(kind) || cmd.source().caller() != null || cmd.activityFactsVersion() != null
                || cmd.lines().stream().anyMatch(l -> !OrdItem.LINE_CUSTOM.equals(l.kind())))
            throw BizException.of(ErrorCode.BAD_REQUEST);
        return kind;
    }

    @Override
    public int cancelAbandonedQuickPay(java.time.Duration idle, int limit) {
        var cutoff = java.time.LocalDateTime.now().minus(idle);
        var abandoned = unscoped(() -> subOrders.selectList(new QueryWrapper<OrdSubOrder>().eq("tenant_no", TENANT)
                .eq("order_kind", KIND_QUICK_PAY).eq("status", OrdSubOrder.WAIT_PAY).eq("pay_state", "UNPAID")
                .lt("created_at", cutoff)
                .notExists("SELECT 1 FROM ord_terminal_payment t WHERE t.tenant_no='MAIN'"
                        + " AND t.store_order_no=ord_store_order.store_order_no AND (t.status IN "
                        + CollectionAttemptStatus.ACTIVE_SQL + " OR t.updated_at >= {0})", cutoff)
                // 收过一部分钱的不自动取消，留给店员退款或补收
                .notExists("SELECT 1 FROM ord_payment p WHERE p.tenant_no='MAIN' AND p.store_order_no=ord_store_order.store_order_no"
                        + " AND p.purpose=" + Sql.PAY + " AND p.status=" + Sql.CONFIRMED + " AND p.deleted=0")
                .orderByAsc("id").last("LIMIT " + Math.max(1, limit))));
        int cancelled = 0;
        for (var order : abandoned) {
            try {
                cancel(new Scope(order.getEntityNo(), order.getStoreNo(), "SYSTEM", false, false), order.getStoreOrderNo(),
                        "QUICK_PAY_TIMEOUT");
                cancelled++;
            } catch (RuntimeException e) {
                log.warn("[store-order] 快捷支付 {} 这一轮不取消：{}", order.getStoreOrderNo(), e.toString());
            }
        }
        return cancelled;
    }

    /** 建单前算好的订单行与金额；只读商品资料，不写库。 */
    private record Plan(List<OrdItem> lines, long goodsMinor, long discountMinor, long totalMinor) {}

    static boolean needsQuickPreset(String kind, LineCmd line) {
        return KIND_QUICK_PAY.equals(kind) && OrdItem.LINE_CUSTOM.equals(line.kind())
                && line.storeItemNo() == null && line.taxType() == null && blankToNull(line.name()) == null;
    }

    private Plan plan(Scope scope, CreateCmd cmd) {
        var policy = policy(cmd);
        boolean industry = policy != null;
        // 按门店现价的行业（美业）：行与价都按预约报价取 —— 与行业取价的 ServiceProductFactsPort 同源，闪购时两边才一致
        boolean storePrice = industry && policy.storePrice();
        var skuNos = cmd.lines().stream().filter(l -> OrdItem.LINE_SKU.equals(l.kind())).map(LineCmd::skuNo)
                .distinct().toList();
        Map<String, SkuSnapshot> snapshots = skuNos.isEmpty() ? Map.of()
                : snapshots(goods, scope, skuNos, storePrice);
        Map<String, TaxClass> taxClasses = skuNos.isEmpty() ? Map.of()
                : pricingPolicies.taxClasses(policyScope(scope), skuNos);
        boolean offline = cmd.source().offline() != null;
        var lines = new ArrayList<OrdItem>();
        long goodsMinor = 0;
        InvoicePort.StoreSettings settings = null;
        InvoicePort.StoreItem quickPreset = null;
        if (!industry && !offline && cmd.lines().stream().anyMatch(l -> needsQuickPreset(cmd.source().orderKind(), l))) {
            var port = invoices.getIfAvailable();
            if (port != null) {
                quickPreset = port.defaultStoreItem(invoiceScope(scope)).filter(InvoicePort.StoreItem::enabled).orElse(null);
            }
        }
        for (var line : cmd.lines()) {
            if (!industry && (line.amountMinor() != null || line.sourceBatchNo() != null)
                    || storePrice && !OrdItem.LINE_SKU.equals(line.kind()))   // 按门店现价的行业不自定价：只收货号行
                throw BizException.of(ErrorCode.BAD_REQUEST);
            var item = new OrdItem();
            item.setLineKind(line.kind());
            item.setQty(line.quantity());
            item.setPrice(line.unitPriceMinor());
            item.setAmount(line.amountMinor() != null ? line.amountMinor()
                    : Math.multiplyExact(line.unitPriceMinor(), (long) line.quantity()));
            item.setSourceBatchNo(line.sourceBatchNo());
            if (OrdItem.LINE_SKU.equals(line.kind()) && industry && !storePrice && snapshots.get(line.skuNo()) == null) {
                // 订单改造 V2：行业报价的单（餐饮）菜已由行业按当时的菜单卖出，事后下架、改店也照收；品名取行业给的。
                // 按门店现价的行业查不到货号不在这里收，落到下面回 NOT_FOUND —— 否则就绕过了比价
                item.setGoodsNo("");
                item.setSkuNo(line.skuNo());
                item.setTitle(blankToNull(line.name()));
                item.setInvoiceName(blankToNull(line.name()));
                if (settings == null) settings = storeSettings(scope);
                LineInvoiceFacts.storeDefault(item, settings.defaultTaxType());
            } else if (OrdItem.LINE_SKU.equals(line.kind())
                    && !(offline && !sellsHere(scope, snapshots.get(line.skuNo())))) {
                var sku = snapshots.get(line.skuNo());
                if (sku == null || !scope.entityNo().equals(sku.merchantNo())
                        || sku.storeNo() != null && !scope.storeNo().equals(sku.storeNo()))
                    throw BizException.of(ErrorCode.NOT_FOUND);
                // 行业报价的单（餐饮）成交价由行业定（核心报价、退菜后），不按商品现价比；按门店现价的行业（美业）行金额
                // 必须等于门店现价 × 件数，对不上（价已变）确定地拒，不看改价权限。
                // 按报价建的单从标价开始，限时特价在优惠里；没有报价的（旧建单、离线补传、没用优惠的行业单）仍比成交价
                long storeUnit = cmd.quoted() == null ? sku.price() : sku.listPrice();
                if (storePrice) {
                    if (Math.multiplyExact(storeUnit, (long) line.quantity()) != item.getAmount())
                        throw BizException.of(ErrorCode.PRICE_CHANGED);
                } else if (!industry && storeUnit != line.unitPriceMinor() && !scope.mayReprice())
                    throw forbidden(BizPerms.ORDER_REPRICE);
                item.setGoodsNo(sku.goodsNo());
                item.setSkuNo(sku.skuNo());
                item.setTitle(sku.title());
                item.setCover(sku.cover());
                item.setSpec(sku.spec());
                item.setCategoryType(sku.categoryType());
                item.setCategoryNo(sku.categoryNo());
                // 商品没设课税别（或 OUT_OF_SCOPE）：取门店默认课税别（用户 2026-11-24「用门店默认税别」）
                if (LineInvoiceFacts.goods(item, sku.title(), taxClasses.get(sku.skuNo()))) {
                    if (settings == null) settings = storeSettings(scope);
                    LineInvoiceFacts.storeDefault(item, settings.defaultTaxType());
                }
            } else {
                // 离线单的货号已不在本店：照收，记成手输行
                item.setLineKind(OrdItem.LINE_CUSTOM);
                // 自订行没有商品：goods_no / sku_no 是 NOT NULL 列，存空串（不是任何商品号）
                item.setGoodsNo("");
                item.setSkuNo("");
                var preset = line.storeItemNo() != null ? storeItem(scope, line.storeItemNo())
                        : needsQuickPreset(cmd.source().orderKind(), line) ? quickPreset : null;
                if (preset != null) {
                    // 常用品项：品名与课税别都由门店定好，零税率 / 免税也不需另授权（PRD §五.4「或只能从常用品项里选」）
                    item.setTitle(preset.name());
                    item.setInvoiceName(preset.name());
                    item.setTaxClass(InvoiceReadinessPolicy.taxClass(preset.taxType()));
                    item.setInvoiceDataSource(SOURCE_STORE_ITEM);
                } else {
                    // 行业费用行的课税别是收费规则定的，不是收银员选的
                    if (!industry && line.taxType() != null && InvoiceReadinessPolicy.reducesTax(line.taxType())
                            && !scope.mayOverrideTax()) throw forbidden(BizPerms.INVOICE_TAX_OVERRIDE);
                    item.setTitle(blankToNull(line.name()));
                    item.setInvoiceName(blankToNull(line.name()));
                    item.setTaxClass(line.taxType() == null ? null : InvoiceReadinessPolicy.taxClass(line.taxType()));
                    item.setInvoiceDataSource(item.getInvoiceName() == null && item.getTaxClass() == null
                            ? null : SOURCE_ENTERED);
                    if (item.getTaxClass() == null) {
                        if (settings == null) settings = storeSettings(scope);
                        if (settings.defaultTaxType() != null) {
                            // 门店默认课税别是店长在设定里定的边界，收银员沿用它不算「选」零税率 / 免税
                            item.setTaxClass(InvoiceReadinessPolicy.taxClass(settings.defaultTaxType()));
                            if (item.getInvoiceDataSource() == null) item.setInvoiceDataSource(SOURCE_STORE_DEFAULT);
                        }
                    }
                }
            }
            goodsMinor = Math.addExact(goodsMinor, item.getAmount());
            lines.add(item);
        }
        for (var item : lines) {
            SellableKinds.require(offline ? Route.OFFLINE : Route.COUNTER, item.getCategoryType(), item.getTitle());
        }
        var cardSkus = lines.stream().filter(l -> TimesCardSalePort.GOODS_TYPE.equals(l.getCategoryType()))
                .map(OrdItem::getSkuNo).distinct().toList();
        if (timesCards != null && !cardSkus.isEmpty()) {
            requireCardsSellable(scope, cmd, cardSkus);
        }
        long discountMinor = 0;
        for (var adjustment : cmd.adjustments()) discountMinor = Math.subtractExact(discountMinor, adjustment.amountMinor());
        long total = goodsMinor - discountMinor;
        if (total < 0) throw BizException.of(ErrorCode.STORE_ORDER_TOTAL_INVALID);
        long[] shares = LineShares.allocate(total, lines.stream().mapToLong(OrdItem::getAmount).toArray(),
                fees(cmd, lines), cashSteps.of(cmd.currency()));
        for (int i = 0; i < lines.size(); i++) lines.get(i).setPaidShareMinor(shares[i]);
        return new Plan(lines, goodsMinor, discountMinor, total);
    }

    /** 哪几行是费用（{@link StoreOrderIndustryPolicy#fee}）：不参加整单优惠 */
    private static boolean[] fees(CreateCmd cmd, List<OrdItem> lines) {
        boolean[] out = new boolean[lines.size()];
        for (int i = 0; i < out.length; i++)
            out[i] = StoreOrderIndustryPolicy.fee(cmd.source().caller(), lines.get(i).getLineKind());
        return out;
    }

    /**
     * 建单与行业试算（{@link IndustryBenefitOrderServiceImpl}）共用的商品资料；按门店现价的行业取预约报价
     * （{@link GoodsQueryPort#bookingSnapshot}），查不到的不出现在结果里。
     */
    static Map<String, SkuSnapshot> snapshots(GoodsQueryPort goods, Scope scope, List<String> skuNos,
            boolean storePrice) {
        if (!storePrice) return goods.snapshot(skuNos, Map.of(scope.entityNo(), scope.storeNo()));
        var result = new java.util.HashMap<String, SkuSnapshot>();
        for (String skuNo : skuNos) {
            var quote = goods.bookingSnapshot(scope.entityNo(), scope.storeNo(), skuNo);
            if (quote != null) result.put(skuNo, quote);
        }
        return result;
    }

    /** 次卡发在顾客账号上：没选人、选的会员没有账号都卖不了，两种说法不同 */
    private void requireCardsSellable(Scope scope, CreateCmd cmd, List<String> cardSkus) {
        boolean memberOnly = cmd.memberNo() != null && unscoped(() ->
                posMembers.userOf(TENANT, scope.entityNo(), scope.storeNo(), cmd.memberNo())) == null;
        try {
            timesCards.requireSellable(scope.entityNo(), cardSkus,
                    cmd.memberNo() != null && !memberOnly || cmd.source().buyerUserNo() != null);
        } catch (BizException refused) {
            throw memberOnly && refused.errorCode() == ErrorCode.TIMES_CARD_BUYER_REQUIRED
                    ? BizException.of(ErrorCode.MEMBER_ACCOUNT_REQUIRED) : refused;
        }
    }

    static boolean sellsHere(Scope scope, SkuSnapshot sku) {
        return sku != null && scope.entityNo().equals(sku.merchantNo())
                && (sku.storeNo() == null || scope.storeNo().equals(sku.storeNo()));
    }

    private String insert(Scope scope, CreateCmd cmd, String keyHash, String replaces, Plan plan,
            java.util.concurrent.atomic.AtomicReference<String> locked) {
        var subNo = numbers.takeReserved(DocumentType.TRADE_SUBORDER);
        String memberNo = cmd.memberNo();
        String memberUser = memberNo == null ? null
                : posMembers.userOf(TENANT, scope.entityNo(), scope.storeNo(), memberNo);
        var sub = new OrdSubOrder();
        sub.setTenantNo(TENANT);
        sub.setStoreOrderNo(subNo.value());
        sub.setPayGroupNo(null);   // 订单改造 K3：单店没有合并支付单
        sub.setOperationNo(keyHash);
        sub.setClientOrderNo(cmd.clientOrderNo());
        // 买家：柜台按会员号换 userNo（没有顾客账号的会员换不出来，留空，会员号记在报价事实里）；
        // H5（行业代顾客下单）直接给 userNo。两者至多一个（policy 已判）
        sub.setUserNo(memberUser != null ? memberUser : cmd.source().buyerUserNo());
        sub.setInvoiceTiming(cmd.invoiceTiming());
        sub.setCurrency(cmd.currency());
        sub.setReplacesStoreOrderNo(replaces);
        sub.setCustomerKind(WALK_IN);
        sub.setIdentityRevision(null);
        sub.setAdmissionKind(STORE_SALE);
        // 订单改造 V2：餐饮后付结帐也建门店销售单（收款、现金、退款都按 STORE_SALE 走通用链），caller 记行业
        sub.setCaller(industry(cmd) ? cmd.source().caller() : CALLER);
        sub.setFulfillment(cmd.source().fulfillment());
        sub.setOrderKind(kind(cmd));
        sub.setRemark(cmd.remark());
        var offline = cmd.source().offline();
        sub.setOperatorNo(offline == null ? scope.operatorNo() : offline.staffNo());
        if (offline != null) sub.setPayScene(SCENE_OFFLINE);
        sub.setEntityNo(scope.entityNo());
        sub.setStoreNo(scope.storeNo());
        sub.setTrafficSource(OrdSubOrder.TRAFFIC_MERCHANT_OWNED);
        sub.setGoodsAmount(plan.goodsMinor());
        sub.setFreightAmount(0L);
        sub.setDiscountAmount(plan.discountMinor());
        sub.setDiscountMerchant(plan.discountMinor());
        sub.setDiscountPlatform(0L);
        sub.setPayAmount(plan.totalMinor());
        sub.setStatus(OrdSubOrder.WAIT_PAY);
        sub.setRefundedMinor(0L);
        sub.setRefundProgress("NONE");
        sub.setRequireBuyerConfirm(0);
        // 订单改造 Q1：零售建单即结帐；门店订单列表按 checkout_at 排序、走 idx_store_channel_time
        sub.setCheckoutAt(offline == null ? java.time.LocalDateTime.now()
                : java.time.LocalDateTime.ofInstant(offline.orderedAt(), java.time.ZoneId.systemDefault()));
        ai.neargo.shop.trade.order.StoreOrderWriter.insert(subOrders, projection, sub);
        for (var item : plan.lines()) {
            item.setTenantNo(TENANT);
            item.setPayGroupNo(null);
            item.setStoreOrderNo(subNo.value());
            item.setSupplyStoreNo(scope.storeNo());
            item.setRefundedQty(0);
            item.setRefundedMinor(0L);
            item.setIsGift(false);
            item.setWeighed(false);
            item.setWeighAdjustMinor(0L);
            items.insert(item);
        }
        var selected = cmd.adjustments().stream().filter(a -> "ACTIVITY".equals(a.kind()))
                .sorted(java.util.Comparator.comparing(AdjustmentCmd::activityNo)).toList();
        if (!selected.isEmpty() && cmd.activityFactsVersion() == null
                || selected.stream().map(AdjustmentCmd::activityNo).distinct().count() != selected.size())
            throw BizException.of(ErrorCode.BAD_REQUEST);
        long couponMinor = cmd.adjustments().stream().filter(a -> ADJUSTMENT_COUPON.equals(a.kind()))
                .mapToLong(a -> Math.negateExact(a.amountMinor())).sum();
        var quoted = cmd.quoted();
        // 活动、券都认订单上的买家：柜台会员，或行业代 H5 顾客下单给的 userNo。
        // 券只能随服务端报价来：有金额就得有券号、有买家，反过来也一样
        if ((couponMinor != 0) != (quoted != null && quoted.couponNo() != null) || couponMinor != 0 && sub.getUserNo() == null)
            throw BizException.of(ErrorCode.BAD_REQUEST);
        // 会员价也只能随报价来，金额要与报价里的一样
        var memberPrice = quoted == null ? null : quoted.memberPrice();
        long memberMinor = cmd.adjustments().stream().filter(a -> ADJUSTMENT_MEMBER_PRICE.equals(a.kind()))
                .mapToLong(a -> Math.negateExact(a.amountMinor())).sum();
        if (memberMinor != (memberPrice == null ? 0 : memberPrice.amountMinor())) throw BizException.of(ErrorCode.BAD_REQUEST);
        var picks = new ArrayList<OrderBenefitPort.Pick>();
        for (var activity : selected) picks.add(OrderBenefitPort.Pick.activity(activity.activityNo(),
                Math.negateExact(activity.amountMinor()),
                quoted == null ? null : quoted.itemLines().get(activity.activityNo())));
        if (memberPrice != null) picks.add(OrderBenefitPort.Pick.memberPrice(memberPrice));
        if (couponMinor != 0) picks.add(OrderBenefitPort.Pick.coupon(quoted.couponNo(), couponMinor));
        long cashStep = cashSteps.of(cmd.currency());
        var used = picks.isEmpty() ? List.<OrderBenefitPort.Occupied>of() : benefits.occupy(subNo.value(),
                new OrderBenefitPort.Cart(TENANT, scope.entityNo(), scope.storeNo(), sub.getUserNo(), cmd.currency(),
                        plan.lines().stream().map(l -> new OrderBenefitPort.Line(l.getGoodsNo(), l.getCategoryNo(),
                                l.getQty(), l.getAmount(), false, false,
                                StoreOrderIndustryPolicy.fee(cmd.source().caller(), l.getLineKind()))).toList(),
                        memberNo),
                picks);
        if (used.stream().anyMatch(u -> u.kind().beforeCoupon())) {
            long[] activityTotals = PosSaleQuote.activityTotals(used, plan.lines().size());
            long[] remaining = new long[plan.lines().size()];
            for (int i=0;i<remaining.length;i++) remaining[i]=plan.lines().get(i).getAmount()-activityTotals[i];
            long[] paid = LineShares.allocate(plan.totalMinor(), remaining, fees(cmd, plan.lines()), cashStep);
            for (int i = 0; i < paid.length; i++) {
                var item = plan.lines().get(i);
                item.setPaidShareMinor(paid[i]);
                items.update(null, new UpdateWrapper<OrdItem>().eq("id", item.getId()).set("paid_share_minor", paid[i]));
            }
        }
        if (quoted != null) {
            // 报价与订单同一事务：试算后被新报价取代或刚好过期的，这里拦下
            if (counterQuotes.update(null, counterQuote(scope).eq("quote_no", quoted.quoteNo())
                    .eq("status", PriceQuoteStatus.ACTIVE)
                    .gt("expires_at", java.time.LocalDateTime.now(java.time.ZoneOffset.UTC))
                    .set("status", PriceQuoteStatus.CONSUMED).set("retained_ref", subNo.value())
                    .setSql("version=version+1")) != 1) throw BizException.of(ErrorCode.CHECKOUT_QUOTE_STALE);
        }
        // 会员没有顾客账号时，他是谁只记在这份事实里：没走报价的单也补一份，付清、退款才能计到他名下
        if (cmd.activityFactsVersion() != null || memberNo != null && memberUser == null) {
            PosSaleQuote.record(posFacts, sub, memberNo, Objects.requireNonNullElse(cmd.activityFactsVersion(),
                    StoreOrderBenefitPricing.FACTS_VERSION), plan.lines(), used,
                    cmd.adjustments(), quoted, cashStep);
        }
        numbers.bindReserved(new DocumentSource(TENANT, "CORE", "TRADE_SUBORDER", subNo.value()), subNo);
        if (cmd.buyer() != null) requireInvoices().rememberBuyer(invoiceScope(scope), SOURCE_TYPE, subNo.value(),
                buyer(cmd.buyer()));
        // 次卡先占名额再收钱：卖完了、超过每人限购的在这里拒绝；建单没成会自动放开
        if (timesCards != null && plan.lines().stream()
                .anyMatch(l -> TimesCardSalePort.GOODS_TYPE.equals(l.getCategoryType()))) {
            timesCards.hold(subNo.value());
        }
        registerSale(scope, cmd, subNo.value(), plan.lines());
        // 最后一步才锁：前面任何一步失败都不用放锁。哪些行归核心管看策略表：菜的库存在加菜时已由行业的库存生命周期处理
        // 离线单也不锁：货已经拿走，收银机另报线下卖出扣库存
        if (offline == null && lockStock(subNo.value(), scope.storeNo(), plan.lines().stream()
                .filter(l -> StoreOrderIndustryPolicy.coreStock(cmd.source().caller(), l)).toList())) locked.set(subNo.value());
        return subNo.value();
    }

    /**
     * 登记这张单卖了什么：停售、限量不够的拒（TDD-限量与临时停售 §2.4）。离线单货已经拿走，整张只计数；按门店现价的行业单
     * 按行分：随单卖的实物还没交出去，照拦，服务可能已经做完，只计数。行业自己报价的点单时已经判过，不再计一遍。
     */
    private void registerSale(Scope scope, CreateCmd cmd, String subOrderNo, List<OrdItem> lines) {
        var policy = policy(cmd);
        if (saleRestrictions == null || policy != null && !policy.storePrice()) return;
        var offline = cmd.source().offline();
        saleRestrictions.sell(new SaleRestrictionPort.Sale(scope.entityNo(), scope.storeNo(), subOrderNo,
                offline == null ? java.time.Instant.now() : offline.orderedAt(),
                lines.stream().map(l -> new SaleRestrictionPort.Line(l.getSkuNo(), l.getTitle(), l.getQty(),
                        offline == null && StoreOrderIndustryPolicy.saleRestricted(cmd.source().caller(), l))).toList()));
    }

    /**
     * 锁这几行（同一 SKU 合并成一行），全有或全无。缺货回 {@code 20005}，参数为缺货货号。
     *
     * @return 真的锁了（有要锁的行）
     */
    private boolean lockStock(String subOrderNo, String storeNo, List<OrdItem> lines) {
        var qty = new java.util.LinkedHashMap<String, Integer>();
        for (var line : lines) qty.merge(line.getSkuNo(), line.getQty(), Integer::sum);
        if (qty.isEmpty()) return false;
        var needs = qty.entrySet().stream().map(e -> new StockPort.SkuQty(e.getKey(), e.getValue(), storeNo)).toList();
        List<String> failed;
        try {
            failed = stock.lock(subOrderNo, needs);
        } catch (StockPort.ShortageException shortage) {
            // 端口只说「不够」：按同一套规则（sellable 与 lock 同判据）找出是哪几件，端上一次标红
            var named = needs.stream().filter(n -> stock.sellable(n.skuNo(), storeNo) < n.qty())
                    .map(StockPort.SkuQty::skuNo).toList();
            failed = named.isEmpty() ? List.copyOf(qty.keySet()) : named;
        }
        if (failed == null) throw new IllegalStateException("stock reservation result unknown");
        if (!failed.isEmpty()) throw BizException.of(ErrorCode.STOCK_SHORT_ITEMS, String.join(",", failed));
        return true;
    }

    /** 交易事务没提交成时放掉已锁的库存；放不掉只记日志 —— 原始异常才是调用方要看的 */
    private void releaseAbandoned(String subOrderNo) {
        if (subOrderNo == null) return;
        try {
            stock.release(subOrderNo);
        } catch (RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger(StoreOrderServiceImpl.class)
                    .error("[store-order] 建单失败后放锁 {} 失败，需人工释放", subOrderNo, e);
        }
    }

    // ------------------------------------------------------------------ read

    @Override
    public StoreSaleView get(Scope scope, String storeOrderNo) {
        // 看单与统一退款认同一类单（含到店服务的行业先付单）；补开票资料仍只认门店销售单，取消见 {@code requireCancellable}
        var sub = unscoped(() -> subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", TENANT)
                .eq("entity_no", scope.entityNo()).eq("store_no", scope.storeNo())
                .apply(StoreOrderGate.REFUNDABLE).eq("store_order_no", storeOrderNo)));
        if (sub == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return view(scope, sub);
    }

    @Override
    public List<SaleAmounts> amounts(Collection<String> storeOrderNos) {
        if (storeOrderNos.isEmpty()) return List.of();
        var rows = unscoped(() -> subOrders.selectList(new QueryWrapper<OrdSubOrder>().eq("tenant_no", TENANT)
                .in("store_order_no", storeOrderNos).apply(StoreOrderGate.REFUNDABLE)));
        if (rows.isEmpty()) return List.of();
        var numbers = rows.stream().map(OrdSubOrder::getStoreOrderNo).toList();
        var lineMinor = unscoped(() -> items.sums(numbers)).stream()
                .collect(Collectors.toMap(TradeMappers.LineSum::storeOrderNo, TradeMappers.LineSum::amountMinor));
        var paid = settlements.paidMinor(rows);
        return rows.stream().map(sub -> new SaleAmounts(sub.getEntityNo(), sub.getStoreNo(), sub.getStoreOrderNo(),
                sub.getClientOrderNo(), status(sub), sub.getCurrency(), sub.getPayAmount(),
                paid.getOrDefault(sub.getStoreOrderNo(), 0L), sub.getRefundedMinor() == null ? 0 : sub.getRefundedMinor(),
                lineMinor.get(sub.getStoreOrderNo()))).toList();
    }

    /** 开票品名没填时给菜名、服务名（先付单建单时只有它）；要不要补开票资料仍只看开票品名 */
    private static String shownName(OrdItem line) {
        return line.getInvoiceName() != null ? line.getInvoiceName() : blankToNull(line.getTitle());
    }

    private StoreSaleView view(Scope scope, OrdSubOrder sub) {
        var lines = unscoped(() -> linesOf(sub.getStoreOrderNo()));
        var missing = InvoiceReadinessPolicy.missing(lines);
        var port = invoices.getIfAvailable();
        var invoiceScope = invoiceScope(scope);
        String invoiceNo = port == null ? null : port.activeOf(invoiceScope, SOURCE_TYPE, sub.getStoreOrderNo())
                .map(InvoicePort.InvoiceReceipt::invoiceNo).orElse(null);
        boolean buyerSet = port != null
                && port.rememberedBuyer(invoiceScope, SOURCE_TYPE, sub.getStoreOrderNo()).isPresent();
        var payable = StoreSaleDiscounts.payable(sub, lines);
        var lineViews = new ArrayList<LineView>();
        for (int i = 0; i < lines.size(); i++) {
            var l = lines.get(i);
            String taxType = InvoiceReadinessPolicy.taxType(l.getTaxClass());
            lineViews.add(new LineView(i + 1, l.getLineKind(), blankToNull(l.getSkuNo()), shownName(l), taxType,
                    l.getQty(), l.getPrice(), l.getAmount(), l.getInvoiceName() != null && taxType != null,
                    payable == null ? null : l.getAmount() - payable.get(i), payable == null ? null : payable.get(i)));
        }
        var readiness = new InvoiceReadinessView(InvoiceReadinessPolicy.state(sub, lines,
                cashSteps.of(sub.getCurrency()), invoiceNo != null, missing),
                missing.stream().map(m -> new MissingView(m.lineNo(), m.fields())).toList(), buyerSet, invoiceNo);
        long paidMinor = settlements.paidMinor(sub.getEntityNo(), sub.getStoreNo(), sub.getStoreOrderNo(),
                sub.getCurrency());
        var refunds = settlements.terminalRefunds(sub.getEntityNo(), sub.getStoreOrderNo()).stream().map(r -> {
            // 退回异常收款（P3 review B5）：那笔不是这单的销售收入，没有发票要处理
            if (RefundKind.RETURN.equals(r.kind())) {
                return new RefundView(r.refundNo(), r.amountMinor(), r.kind(), r.refundedAt(), "NONE", null, null);
            }
            var done = port == null ? java.util.Optional.<InvoicePort.RefundAdjustment>empty()
                    : port.refundAdjustment(invoiceScope, SOURCE_TYPE, sub.getStoreOrderNo(), r.refundNo(),
                            r.refundedThroughMinor());
            return new RefundView(r.refundNo(), r.amountMinor(), r.kind(), r.refundedAt(),
                    done.map(InvoicePort.RefundAdjustment::action).orElse("PENDING"),
                    done.map(InvoicePort.RefundAdjustment::invoiceNo).orElse(null),
                    done.map(InvoicePort.RefundAdjustment::allowanceNo).orElse(null));
        }).toList();
        return new StoreSaleView(sub.getStoreOrderNo(), sub.getClientOrderNo(), status(sub),
                sub.getCurrency(), sub.getPayAmount(), paidMinor,
                sub.getRefundedMinor() == null ? 0 : sub.getRefundedMinor(), sub.getInvoiceTiming(), lineViews, readiness,
                refunds, sub.getOrderKind(), sub.getRemark(), lineDelivery.progressOf(sub),
                sub.getDiscountAmount() == null ? 0 : sub.getDiscountAmount());
    }

    private static String status(OrdSubOrder sub) {
        if (OrdSubOrder.WAIT_PAY.equals(sub.getStatus())) return "AWAITING_PAYMENT";
        if (OrdSubOrder.PAID.contains(sub.getStatus())) return "PAID";
        return sub.getStatus(); // CANCELLED / REFUNDED
    }

    // ------------------------------------------------------------------ fill

    @Override
    public StoreSaleView fillInvoiceData(Scope scope, String storeOrderNo, FillCmd cmd) {
        String keyHash = CheckoutDigests.hash(cmd.idempotencyKey());
        var order = unscoped(() -> requireOrder(scope, storeOrderNo));
        unscoped(() -> writes.execute(tx -> {
            var sub = lockSub(order);
            boolean replay = fills.selectCount(new QueryWrapper<OrdInvoiceDataFill>().eq("tenant_no", TENANT)
                    .eq("sub_order_no", sub.getStoreOrderNo()).eq("request_key_hash", keyHash)) > 0;
            if (replay) return null;
            var port = invoices.getIfAvailable();
            var invoiceScope = invoiceScope(scope);
            if (port != null && port.activeOf(invoiceScope, SOURCE_TYPE, sub.getStoreOrderNo()).isPresent())
                throw BizException.of(ErrorCode.INVOICE_DATA_LOCKED);
            var lines = linesOf(sub.getStoreOrderNo());
            for (var fill : cmd.lines()) {
                // 下限由 FillLineBody.lineNo @Min(1) 挡；上限要看这单有几行，是业务判断
                if (fill.lineNo() > lines.size()) throw BizException.of(ErrorCode.BAD_REQUEST);
                var item = lines.get(fill.lineNo() - 1);
                String name = fill.name();
                String taxType = fill.taxType();
                boolean preset = fill.storeItemNo() != null;
                if (preset) {
                    var storeItem = storeItem(scope, fill.storeItemNo());
                    name = storeItem.name();
                    taxType = storeItem.taxType();
                }
                if (name != null && fillField(scope, sub, item, fill.lineNo(), OrdInvoiceDataFill.NAME,
                        item.getInvoiceName(), name, cmd, keyHash))
                    items.update(null, new UpdateWrapper<OrdItem>().eq("id", item.getId()).isNull("invoice_name")
                            .set("invoice_name", name).set("title", name)
                            .set("invoice_data_source", SOURCE_FILLED));
                if (taxType != null) {
                    String taxClass = InvoiceReadinessPolicy.taxClass(taxType);
                    String current = InvoiceReadinessPolicy.taxType(item.getTaxClass()) == null ? null
                            : item.getTaxClass();
                    if (current == null && !preset && InvoiceReadinessPolicy.reducesTax(taxType)
                            && !scope.mayOverrideTax())
                        throw forbidden(BizPerms.INVOICE_TAX_OVERRIDE);
                    if (fillField(scope, sub, item, fill.lineNo(), OrdInvoiceDataFill.TAX_CLASS, current, taxClass,
                            cmd, keyHash))
                        items.update(null, new UpdateWrapper<OrdItem>().eq("id", item.getId())
                                .set("tax_class", taxClass).set("invoice_data_source", SOURCE_FILLED));
                }
            }
            if (cmd.buyer() != null) {
                var invoicePort = requireInvoices();
                if (invoicePort.rememberedBuyer(invoiceScope, SOURCE_TYPE, sub.getStoreOrderNo()).isPresent())
                    throw BizException.of(ErrorCode.INVOICE_DATA_FROZEN);
                invoicePort.rememberBuyer(invoiceScope, SOURCE_TYPE, sub.getStoreOrderNo(), buyer(cmd.buyer()));
                audit(scope, sub, 0, OrdInvoiceDataFill.BUYER, null, cmd.buyer().type(), cmd, keyHash);
            }
            return null;
        }));
        return get(scope, storeOrderNo);
    }

    /**
     * 补一个字段：原值为空 → 记稽核并返回 true（调用方写回订单行）；原值等于新值 → 什么都不做；
     * 原值不同 → 已冻结。
     */
    private boolean fillField(Scope scope, OrdSubOrder sub, OrdItem item, int lineNo, String field, String current,
            String value, FillCmd cmd, String keyHash) {
        if (current != null) {
            if (current.equals(value)) return false;
            throw BizException.of(ErrorCode.INVOICE_DATA_FROZEN);
        }
        audit(scope, sub, lineNo, field, null, value, cmd, keyHash);
        return true;
    }

    private void audit(Scope scope, OrdSubOrder sub, int lineNo, String field, String oldValue, String newValue,
            FillCmd cmd, String keyHash) {
        var row = new OrdInvoiceDataFill();
        row.setTenantNo(TENANT);
        row.setFillNo(BizKey.next("IDF"));
        row.setOrderNo(sub.getStoreOrderNo());
        row.setSubOrderNo(sub.getStoreOrderNo());
        row.setEntityNo(scope.entityNo());
        row.setStoreNo(scope.storeNo());
        row.setLineNo(lineNo);
        row.setFieldCode(field);
        row.setOldValue(oldValue);
        row.setNewValue(newValue);
        row.setReason(cmd.reason());
        row.setOperatorNo(scope.operatorNo());
        row.setRequestKeyHash(keyHash);
        // 唯一键 (sub_order_no, line_no, field_code)：同一空字段被两个请求同时补，后到的这里撞键回滚
        fills.insert(row);
    }

    // ------------------------------------------------------------------ cancel

    /** 门店订单的收款码 / 付款链接（支付服务那边，C6）；没装支付客户端时为空 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.beans.factory.ObjectProvider<ai.neargo.shop.spi.pay.OpenCollectionPort> openCollections;

    /** 收款尝试表里的收款码 / 付款链接（ADR-071）；单测装配可为空 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.beans.factory.ObjectProvider<ai.neargo.shop.trade.service.CollectionAttempts> collectionAttempts;

    @Override
    public StoreSaleView cancel(Scope scope, String storeOrderNo, String reason) {
        var order = unscoped(() -> requireCancellable(scope, storeOrderNo));
        voidCollections(scope, order);
        unscoped(() -> writes.execute(tx -> {
            var sub = lockSub(order);
            if (OrdSubOrder.CANCELLED.equals(sub.getStatus())) return null;
            if (!OrdSubOrder.WAIT_PAY.equals(sub.getStatus())) throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
            var terminal = terminalPayments.getIfAvailable();
            if (terminal != null && terminal.hasActive(sub.getStoreOrderNo()))
                throw BizException.of(ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS);
            // 部分付款的单不能直接取消：钱已经挂在单上，先作废现金记录 / 退收款
            if (settlements.paidMinor(sub.getEntityNo(), sub.getStoreNo(), sub.getStoreOrderNo(),
                    sub.getCurrency()) > 0) throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
            if (sub.getPayGroupNo() != null) {
                // K3 之前建的单还有 1:1 的合并支付单，一起取消；更早的旧柜台单停在待线下付
                int changed = orders.update(null, new UpdateWrapper<OrdOrder>().eq("tenant_no", TENANT)
                        .eq("pay_group_no", sub.getPayGroupNo())
                        .in("status", OrdOrder.WAIT_PAY, OrdOrder.WAIT_OFFLINE_PAY)
                        .set("status", OrdOrder.CANCELLED).set("cancel_reason", reason).setSql("version=version+1"));
                if (changed != 1) throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
            }
            // P2 店员取消（订单状态机 D3：原来直接写、不看行数）。上面已拦下收过钱、终端收款进行中的单
            var fired = statusWriter.order(sub, OrderEvent.CANCEL, Actor.MERCHANT, scope.operatorNo(),
                    OrderLogAction.ORDER_CANCELLED_BY_STAFF.note(reason),
                    OrderContext.authorizedOnly().withCollectionPending(false));
            if (!fired.changed()) throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
            subOrders.update(null, new UpdateWrapper<OrdSubOrder>().eq("id", sub.getId()).set("cancel_reason", reason));
            String saleNo = sub.getStoreOrderNo();
            events.publish(new OrderEvents.StoreOrderCancelled(sub.getStoreOrderNo(), sub.getPayGroupNo(),
                    sub.getCaller(), sub.getEntityNo(), sub.getStoreNo(), "CANCEL", reason));
            var facts = posFacts.canonicalFacts(TENANT, sub.getStoreOrderNo(), saleNo);
            if (facts != null) posFacts.decideAllocations(TENANT, sub.getStoreOrderNo(), saleNo, "CANCELLED");
            stock.release(StoreOrderGate.stockRef(sub));   // 没锁过（无 SKU 行、或本增量前建的单）是空操作
            return null;
        }));
        // 单取消成了才放回活动名额与券，都在交易事务之后：它们在会员营销库自己提交，先放而取消没成，
        // 就成了「单还能付、名额和券已经放掉」。放回幂等；这一步没做成，再取消一次（已取消的单走到这里）会补上
        String cancelledNo = order.getStoreOrderNo();
        if (unscoped(() -> posFacts.canonicalFacts(TENANT, cancelledNo, cancelledNo)) != null)
            benefits.releaseActivities(cancelledNo);
        CounterQuoteCoupons.release(counterQuotes, benefits, order);
        return view(scope, unscoped(() -> requireCancellable(scope, storeOrderNo)));
    }

    // ------------------------------------------------------------------ helpers

    /** 本店的门店销售单（订单改造 K3：只读门店订单，旧单的合并支付单不再读） */
    private QueryWrapper<OrdSubOrder> storeOrders(Scope scope) {
        return new QueryWrapper<OrdSubOrder>().eq("tenant_no", TENANT).eq("entity_no", scope.entityNo())
                .eq("store_no", scope.storeNo()).eq("admission_kind", STORE_SALE);
    }

    /** 本店的柜台报价（{@link ai.neargo.shop.trade.service.CounterQuoteService#SOURCE_TYPE}） */
    private static UpdateWrapper<ai.neargo.shop.trade.entity.OrdPriceQuote> counterQuote(Scope scope) {
        return new UpdateWrapper<ai.neargo.shop.trade.entity.OrdPriceQuote>().eq("tenant_no", TENANT)
                .eq("entity_no", scope.entityNo()).eq("store_no", scope.storeNo())
                .eq("source_type", ai.neargo.shop.trade.service.CounterQuoteService.SOURCE_TYPE).eq("deleted", 0);
    }

    private OrdSubOrder byClientNo(Scope scope, String clientOrderNo) {
        return subOrders.selectOne(storeOrders(scope).eq("client_order_no", clientOrderNo));
    }

    /**
     * 订单改造 C6：取消前先作废本单还开着的收款码 / 付款链接（调支付服务，放在事务外）。作废不了或已收了钱就不取消；
     * 作废后取消没成（比如这时被付清）也无妨：收款单作废了，再出一组码即可。
     */
    private void voidCollections(Scope scope, OrdSubOrder order) {
        if (!OrdSubOrder.WAIT_PAY.equals(order.getStatus())) return;
        // ADR-071：收款尝试表里待付的收款码 / 付款链接先撤回（放开占用），再整单作废其余还开着的收款单
        var attempts = collectionAttempts == null ? null : collectionAttempts.getIfAvailable();
        if (attempts != null && !attempts.revokeActive(order.getStoreNo(), order.getStoreOrderNo(), scope.operatorNo())) {
            throw BizException.of(ErrorCode.STORE_ORDER_COLLECTION_PENDING);
        }
        var open = openCollections == null ? null : openCollections.getIfAvailable();
        if (open != null && !open.voidOpen(order.getStoreNo(), order.getStoreOrderNo(), scope.operatorNo())) {
            throw BizException.of(ErrorCode.STORE_ORDER_COLLECTION_PENDING);
        }
    }

    /** 整单关闭走商城关单那一处：券、活动名额、在线支付单都在那里归还 */
    @Autowired(required = false)
    private ObjectProvider<ai.neargo.shop.trade.service.OrderService> unpaidCloser;

    @Override
    public StoreSaleView cancelForIndustry(Scope scope, String storeOrderNo, String reason) {
        var order = unscoped(() -> subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", TENANT)
                .eq("entity_no", scope.entityNo()).eq("store_no", scope.storeNo())
                .apply(StoreOrderGate.REFUNDABLE).eq("store_order_no", storeOrderNo)));
        if (order == null) throw BizException.of(ErrorCode.NOT_FOUND);
        if (!StoreOrderGate.servicePrepay(order)) return cancel(scope, storeOrderNo, reason);
        if (reason == null || reason.isBlank() || reason.length() > 64 || scope.operatorNo() == null) throw BizException.of(ErrorCode.BAD_REQUEST);
        voidCollections(scope, order);
        if (OrdSubOrder.WAIT_PAY.equals(order.getStatus())) {
            var terminal = terminalPayments.getIfAvailable();
            if (terminal != null && terminal.hasActive(storeOrderNo)) {
                throw BizException.of(ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS);
            }
            var closer = unpaidCloser == null ? null : unpaidCloser.getIfAvailable();
            if (closer == null) throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
            unscoped(() -> {
                closer.cancelUnpaid(order.getPayGroupNo(), reason, scope.operatorNo());
                return null;
            });
        }
        // 关单锁住后再判一次收款，收了钱就不关：以关完之后的状态为准
        var after = unscoped(() -> subOrders.selectById(order.getId()));
        if (!OrdSubOrder.CANCELLED.equals(after.getStatus())) throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        return view(scope, after);
    }

    private OrdSubOrder requireOrder(Scope scope, String storeOrderNo) {
        var sub = subOrders.selectOne(storeOrders(scope).eq("store_order_no", storeOrderNo));
        if (sub == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return sub;
    }

    /** 店员能取消的单：门店销售单，加旧柜台结帐留下的人工收款单（ADR-072，含更早只能取消、不能再收款的那一代） */
    private OrdSubOrder requireCancellable(Scope scope, String storeOrderNo) {
        var sub = subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", TENANT)
                .eq("entity_no", scope.entityNo()).eq("store_no", scope.storeNo())
                .in("admission_kind", STORE_SALE, StoreOrderValues.Admission.MANUAL_OFFLINE)
                .eq("store_order_no", storeOrderNo));
        if (sub == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return sub;
    }

    private OrdSubOrder lockSub(OrdSubOrder sub) {
        return subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("id", sub.getId()).last("FOR UPDATE"));
    }

    private List<OrdItem> linesOf(String subOrderNo) {
        return items.selectList(new QueryWrapper<OrdItem>().eq("tenant_no", TENANT).eq("store_order_no", subOrderNo)
                .orderByAsc("id"));
    }

    /** 本店启用中的常用品项；不存在、别店、已停用或没有发票模块都回 20026。 */
    private InvoicePort.StoreItem storeItem(Scope scope, String storeItemNo) {
        var port = invoices.getIfAvailable();
        return (port == null ? Optional.<InvoicePort.StoreItem>empty()
                : port.storeItem(invoiceScope(scope), storeItemNo)).filter(InvoicePort.StoreItem::enabled)
                .orElseThrow(() -> BizException.of(ErrorCode.STORE_ORDER_STORE_ITEM_UNAVAILABLE));
    }

    /** 门店开票设定；没有发票模块时按「无默认税别、手动开」。 */
    private InvoicePort.StoreSettings storeSettings(Scope scope) {
        var port = invoices.getIfAvailable();
        return port == null ? new InvoicePort.StoreSettings(null, InvoicePort.StoreSettings.MANUAL)
                : port.storeSettings(invoiceScope(scope));
    }

    private InvoicePort requireInvoices() {
        var port = invoices.getIfAvailable();
        if (port == null) throw BizException.of(ErrorCode.INVOICE_REGIME_NOT_ENABLED);
        return port;
    }

    private static InvoicePort.Scope invoiceScope(Scope scope) {
        return new InvoicePort.Scope(TENANT, scope.entityNo(), scope.storeNo(), scope.operatorNo());
    }

    private static GoodsPricingPolicyPort.Scope policyScope(Scope scope) {
        return new GoodsPricingPolicyPort.Scope(TENANT, scope.entityNo(), scope.storeNo());
    }

    /** 四种买受人只取各自的字段，其余一律不带 —— 不让「打统编」顺手捎上一个载具号 */
    static InvoicePort.Buyer buyer(BuyerCmd b) {
        return switch (b.type()) {
            case "COMPANY" -> new InvoicePort.Buyer(b.taxId(), b.name(), null, null, null);
            case "CARRIER" -> new InvoicePort.Buyer(null, null, b.carrierType(), b.carrierId(), null);
            case "DONATE" -> new InvoicePort.Buyer(null, null, null, null, b.donateCode());
            default -> InvoicePort.Buyer.consumer();
        };
    }

    static BizException forbidden(String perm) {
        return BizException.of(ErrorCode.BIZ_ROLE_FORBIDDEN, BizPerms.labelOf(perm));
    }

    private static <T> T unscoped(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action::get);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
