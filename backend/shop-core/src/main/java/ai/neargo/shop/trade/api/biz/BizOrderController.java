package ai.neargo.shop.trade.api.biz;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.trade.support.CounterOperator;
import org.springframework.security.access.prepost.PreAuthorize;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.logistics.LogisticsPort;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.trade.dto.CourierOrderVO;
import ai.neargo.shop.trade.dto.OrderVO;
import ai.neargo.shop.trade.payment.OfflineReceiptCodes;
import ai.neargo.shop.trade.policy.CancelReasons;
import ai.neargo.shop.trade.service.MerchantOrderService;
import ai.neargo.shop.trade.service.FulfillmentChangeService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.RestController;

/**
 * B 端商家订单（[API 清单 §3.4]）。作用域是 {@code entity_no}。
 *
 * <p>返回的是**子单**（一个子单 = 一个商家的一次交易）—— 与 C 端 Q6 的粒度一致，
 * 双方谈同一个订单号时不会各说各的。
 */
@Profile("api")
@RestController
public class BizOrderController {

    private final MerchantOrderService merchantOrderService;
    private final LogisticsPort logisticsPort;
    private final FulfillmentChangeService fulfillmentChanges;
    private final CounterOperator operator;

    public BizOrderController(MerchantOrderService merchantOrderService, LogisticsPort logisticsPort,
                              FulfillmentChangeService fulfillmentChanges, CounterOperator operator) {
        this.merchantOrderService = merchantOrderService;
        this.logisticsPort = logisticsPort;
        this.fulfillmentChanges = fulfillmentChanges;
        this.operator = operator;
    }

    /**
     * 订单列表。
     *
     * <p><b>返回两种档次</b>：配送员拿 {@link CourierOrderVO}（无金额、无核销码），
     * 其余角色拿完整 {@link OrderVO}。判断见 {@link BizContext#courierOnlyOrderView()} ——
     * 一人多岗时以更宽的那一档为准，店员兼配送仍是完整视图。
     */
    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/order")
    public Object orders(@RequestParam(required = false) String status,
                              @RequestParam(required = false) java.util.List<String> fulfillments,
                              @RequestParam(required = false) Boolean allStores,
                              @RequestParam(required = false) String from,
                              @RequestParam(required = false) String to,
                              @RequestParam(required = false) String caller,
                              @RequestParam(defaultValue = "1") long page,
                              @RequestParam(defaultValue = "10") long size,
                              @RequestParam(required = false) java.util.List<String> orderChannel,
                              @RequestParam(required = false) java.util.List<String> payState,
                              @RequestParam(required = false) java.util.List<String> progress,
                              @RequestParam(required = false) String cursor,
                              @RequestParam(required = false) java.util.List<String> orderKind,
                              @RequestParam(required = false) java.util.List<String> entry,
                              @RequestParam(required = false) String q) {
        // 订单改造 Q1、Q4：带 orderChannel 走新查询（游标、不计总数、行上回付款状态与摘要）；不带的旧端照旧
        if (orderChannel != null && !orderChannel.isEmpty()) {
            var ctx = BizContext.current();
            return storeOrderQueries.page(ctx.requireMerchantNo(), storesOf(ctx, allStores),
                    query(orderChannel, payState, progress, from, to, caller, cursor, size, orderKind, entry, q));
        }
        return legacyOrders(status, fulfillments, allStores, from, to, caller, page, size);
    }

    /** 订单改造 Q1、Q4：标签计数，门店订单按 payState、线上按 progress */
    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/order/summary")
    public java.util.Map<String, Long> summary(@RequestParam java.util.List<String> orderChannel,
                                               @RequestParam(required = false) java.util.List<String> payState,
                                               @RequestParam(required = false) java.util.List<String> progress,
                                               @RequestParam(required = false) Boolean allStores,
                                               @RequestParam(required = false) String from,
                                               @RequestParam(required = false) String to,
                                               @RequestParam(required = false) String caller,
                                               @RequestParam(required = false) java.util.List<String> orderKind,
                                               @RequestParam(required = false) java.util.List<String> entry,
                                               @RequestParam(required = false) String q) {
        var ctx = BizContext.current();
        return storeOrderQueries.summary(ctx.requireMerchantNo(), storesOf(ctx, allStores),
                query(orderChannel, payState, progress, from, to, caller, null, 1, orderKind, entry, q));
    }

    /** 金额统计：卖了多少、收了多少、退了多少，按渠道、类型、付款方式分；日期含当天，不传 = 今天 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.PAY_STATEMENT + "')")
    @GetMapping("/biz/order/money-summary")
    public ai.neargo.shop.trade.service.MoneySummaryService.Summary moneySummary(
            @RequestParam(required = false) String from, @RequestParam(required = false) String to,
            @RequestParam(required = false) Boolean allStores) {
        var ctx = BizContext.current();
        return moneySummaries.summary(ctx.requireMerchantNo(), storesOf(ctx, allStores), parseDay(from, "from"),
                parseDay(to, "to"));
    }

    @org.springframework.beans.factory.annotation.Autowired
    private ai.neargo.shop.trade.service.MoneySummaryService moneySummaries;

    private static java.util.Collection<String> storesOf(BizContext ctx, Boolean allStores) {
        return Boolean.TRUE.equals(allStores) ? ctx.allowedStoresOrAll()
                : java.util.List.of(ctx.currentStoreNo() == null ? "" : ctx.currentStoreNo());
    }

    private static ai.neargo.shop.trade.service.OrderPageQueryService.Query query(java.util.List<String> channels,
            java.util.List<String> payStates, java.util.List<String> progresses, String from, String to, String caller,
            String cursor, long size, java.util.List<String> orderKinds, java.util.List<String> entries, String q) {
        return new ai.neargo.shop.trade.service.OrderPageQueryService.Query(channels, payStates, progresses,
                parseDay(from, "from"), parseDay(to, "to"), caller, cursor, (int) Math.min(Math.max(size, 1), 50),
                orderKinds, entries, q);
    }

    @org.springframework.beans.factory.annotation.Autowired
    private ai.neargo.shop.trade.service.OrderPageQueryService storeOrderQueries;

    private PageData<?> legacyOrders(String status, java.util.List<String> fulfillments, Boolean allStores,
                                     String from, String to, String caller, long page, long size) {
        /*
         * 默认只给**当前门店**的单。要看全部时端上传 allStores=true ——
         * 默认给全部的话，多门店老板打开订单页看到的是几家店混在一起的流水，
         * 而他要做的事（今天这家店要发哪些货）恰恰是分店的。
         *
         * **「全部」对老板和店员不是一回事**：老板的全部是主体名下所有店，
         * 店员的全部只是他被授权的那几家。不区分的话，店员点一下「全部门店」
         * 就能看到别家店的单 —— 而这不会报错，只会安静地多看到一些东西。
         */
        var ctx = BizContext.current();
        java.util.Collection<String> storeNos = Boolean.TRUE.equals(allStores)
                ? ctx.allowedStoresOrAll()
                : java.util.List.of(ctx.currentStoreNo() == null ? "" : ctx.currentStoreNo());
        PageData<OrderVO> full = merchantOrderService.list(ctx.requireMerchantNo(), storeNos,
                status, fulfillments, parseDay(from, "from"), parseDay(to, "to"), caller,
                page, Math.min(size, 50));
        return ctx.courierOnlyOrderView() ? narrow(full) : full;
    }

    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/order/worklist")
    public PageData<?> worklist(
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "20") long size) {
        var ctx = BizContext.current();
        PageData<MerchantOrderService.WorkItem> rows = merchantOrderService.worklist(ctx.requireMerchantNo(),
                java.util.List.of(ctx.currentStoreNo() == null ? "" : ctx.currentStoreNo()),
                ctx.can(BizPerms.AFTERSALE) && !ctx.courierOnlyOrderView(),
                Math.max(page, 1), Math.max(1, Math.min(size, 50)));
        if (!ctx.courierOnlyOrderView()) return rows;
        return PageData.of(rows.records().stream().map(row -> new CourierWorkItem(
                CourierOrderVO.of(row.order()), row.actionKind(), row.priority())).toList(),
                rows.total(), rows.page(), rows.size());
    }

    public record CourierWorkItem(CourierOrderVO order, String actionKind, int priority) { }

    /**
     * 解析 {@code yyyy-MM-dd}。
     *
     * <p><b>非法日期要报错，不要静默忽略</b> —— 忽略的话调用方拿到的是一个
     * <b>没筛过的全量列表</b>，而他以为那就是那一天的单。
     * 从报表点进来时这意味着「本月 3 万」对应的那一页其实是全部订单。
     */
    private static java.time.LocalDate parseDay(String raw, String name) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return java.time.LocalDate.parse(raw.trim());
        } catch (java.time.format.DateTimeParseException e) {
            throw new IllegalArgumentException(
                    name + " 要是 yyyy-MM-dd，收到的是「" + raw + "」", e);
        }
    }

    /** 整页裁到配送员那一档。分页元信息原样带过去 —— 裁的是每一行，不是这一页有几行。 */
    private static PageData<CourierOrderVO> narrow(PageData<OrderVO> p) {
        return PageData.of(p.records().stream().map(CourierOrderVO::of).toList(),
                p.total(), p.page(), p.size());
    }

    /**
     * 订单详情。
     *
     * <p>作用域是**当前门店**：多门店之后店员只被授权到某几家，
     * 只按主体判的话 A 店店员能翻出 B 店的单。
     *
     * <p>与列表**同一档次规则**：配送员在这里也只拿裁剪档。
     * 两个端点分开判的话，列表裁了详情没裁，点进去照样看得到金额 ——
     * 而那种漏洞看起来完全正常。
     */
    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/order/{subOrderNo}")
    public Object detail(@PathVariable String subOrderNo) {
        var ctx = BizContext.current();
        OrderVO full = merchantOrderService.detail(ctx.requireMerchantNo(),
                ctx.currentStoreNo(), subOrderNo);
        return ctx.courierOnlyOrderView() ? CourierOrderVO.of(full) : full;
    }

    /**
     * 完整详情（TDD-B端收款订单与商城接口对齐 P2）：详情原样 + 币种、顾客备注、付款列表、操作记录、发票。
     * 配送员与 {@link #detail} 同一档次：只给裁剪档，金额、付款一概不给。
     */
    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/order/{subOrderNo}/full")
    public Object full(@PathVariable String subOrderNo) {
        var ctx = BizContext.current();
        if (ctx.courierOnlyOrderView()) {
            return CourierOrderVO.of(merchantOrderService.detail(ctx.requireMerchantNo(), ctx.currentStoreNo(), subOrderNo));
        }
        return merchantOrderService.full(ctx.requireMerchantNo(), ctx.currentStoreNo(), subOrderNo);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.SHIP + "')")
    @GetMapping("/biz/order/{subOrderNo}/fulfillment-options")
    public FulfillmentChangeService.Options fulfillmentOptions(@PathVariable String subOrderNo) {
        var ctx = BizContext.current();
        return fulfillmentChanges.options(ctx.requireMerchantNo(), ctx.currentStoreNo(), subOrderNo);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.SHIP + "')")
    @PostMapping("/biz/order/{subOrderNo}/fulfillment-change")
    public FulfillmentChangeService.Changed changeFulfillment(@PathVariable String subOrderNo,
                                                               @RequestBody FulfillmentChangeReq req) {
        var ctx = BizContext.current();
        return fulfillmentChanges.change(ctx.requireMerchantNo(), ctx.currentStoreNo(), subOrderNo,
                req.targetFulfillment(), req.reason(), req.expectedVersion(), SecurityUtils.currentUserNo());
    }

    public record FulfillmentChangeReq(String targetFulfillment, String reason, Long expectedVersion) { }

    /**
     * 物流页（TDD-物流模块 B2）：完整轨迹。看订单的人就能看物流（同详情的权限码与门店判法）。
     * {@code refresh} 默认不真去问渠道 —— 要配置对 {@code BIZ} 放行（快递100 短期额度只够订阅）。
     */
    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/order/{subOrderNo}/trace")
    public OrderVO.Trace trace(@PathVariable String subOrderNo,
                               @RequestParam(defaultValue = "false") boolean refresh) {
        var ctx = BizContext.current();
        return merchantOrderService.trace(ctx.requireMerchantNo(), ctx.currentStoreNo(), subOrderNo, refresh);
    }

    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/order/{subOrderNo}/logistics-updates")
    public java.util.List<LogisticsPort.UpdateRecord> logisticsUpdates(@PathVariable String subOrderNo) {
        var ctx = BizContext.current();
        return merchantOrderService.logisticsUpdates(ctx.requireMerchantNo(), ctx.currentStoreNo(), subOrderNo);
    }

    /**
     * 发货：快递单号与<b>快递公司</b>都必填。
     *
     * <p>单号：没有单号的「已发货」对买家没有任何用处。
     * <p>公司：微信发货信息录入要求两者<b>成对</b>，缺一就拒 ——
     * 而不报的后果是那笔订单的货款一直冻在微信那边。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.SHIP + "')")
    @PostMapping("/biz/order/{subOrderNo}/ship")
    public OrderVO ship(@PathVariable String subOrderNo, @RequestBody ShipReq req) {
        var ctx = BizContext.current();
        OrderVO before = merchantOrderService.detail(ctx.requireMerchantNo(), ctx.currentStoreNo(), subOrderNo);
        boolean sameCommittedShipment = "FULFILLING".equals(before.status())
                && req.expressNo() != null && req.expressNo().trim().equals(before.expressNo())
                && req.expressCompany() != null && req.expressCompany().equals(before.expressCompany());
        if (!sameCommittedShipment) {
            LogisticsPort.Precheck check = logisticsPort.precheck(subOrderNo, req.expressCompany(),
                    req.expressNo(), before.receiver() == null ? null : before.receiver().phone());
            if ("INVALID".equals(check.verdict()) || (check.confirmationRequired()
                    && !Boolean.TRUE.equals(req.confirmExistingTrace()))) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
        }
        OrderVO committed = merchantOrderService.ship(ctx.requireMerchantNo(), ctx.currentStoreNo(),
                subOrderNo, req.expressNo(), req.expressCompany(), SecurityUtils.currentUserNo());
        LogisticsPort.SyncResult sync = logisticsPort.syncAfterShip(subOrderNo);
        return committed.withLogisticsSync(new OrderVO.LogisticsSync(sync.status(), sync.source(),
                sync.lastEventAt(), sync.pending(), sync.reason()));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.SHIP + "')")
    @PostMapping("/biz/order/{subOrderNo}/ship/precheck")
    public LogisticsPort.Precheck precheck(@PathVariable String subOrderNo, @RequestBody ShipReq req) {
        var ctx = BizContext.current();
        OrderVO order = merchantOrderService.detail(ctx.requireMerchantNo(), ctx.currentStoreNo(), subOrderNo);
        return logisticsPort.precheck(subOrderNo, req.expressCompany(), req.expressNo(),
                order.receiver() == null ? null : order.receiver().phone());
    }

    /**
     * 开始备货。只记时刻、不改状态（仍待发货）。生鲜备货后，非质量退款从「自由退」
     * 变成「商家确认」（TDD-售后规则 §2.1）。用发货权限（备货是发货前一步）。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.SHIP + "')")
    @PostMapping("/biz/order/{subOrderNo}/prepare")
    public OrderVO prepare(@PathVariable String subOrderNo) {
        var ctx = BizContext.current();
        return merchantOrderService.prepare(ctx.requireMerchantNo(), ctx.currentStoreNo(), subOrderNo);
    }

    /**
     * 标记送达。**不是「确认收货」** —— 那是买家的动作，
     * 两者都推到 COMPLETED 但责任方不同，所以各走各的入口、各自留痕。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.SHIP + "')")
    @PostMapping("/biz/order/{subOrderNo}/delivered")
    public OrderVO delivered(@PathVariable String subOrderNo) {
        var ctx = BizContext.current();
        return merchantOrderService.delivered(ctx.requireMerchantNo(), ctx.currentStoreNo(), subOrderNo);
    }

    /**
     * 确认已收到线下货款。
     *
     * <p><b>权限用 {@code RECEIVE} 不用 {@code ORDER_VIEW}</b>：后者是只读权限，
     * 连配送员（{@code COURIER} 角色）都持有 —— 给只读角色一个能把订单推成「已支付」
     * 的动作是越权。{@code RECEIVE} 是「收东西」那一类，与核销、到货确认同族。
     *
     * <p>⚠️ <b>买家侧没有这个入口</b>。钱是当面给商家的，只有商家知道收没收到；
     * 让买家能点，等于让他自己宣布已付款。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.RECEIVE + "')")
    @PostMapping("/biz/order/{subOrderNo}/confirm-offline-pay")
    public OrderVO confirmOfflinePay(@PathVariable String subOrderNo) {
        var ctx = BizContext.current();
        return merchantOrderService.confirmOfflinePay(
                ctx.requireMerchantNo(), ctx.currentStoreNo(), subOrderNo, ctx.requireMerchantNo(), null);
    }

    /**
     * 确认已收到线下货款，带收款方式（TDD-线上单当面收款与备注取消 §2.2）。权限与上面的旧入口相同；
     * 旧入口不带方式、确认人记商家号，旧版 App 还在用。固定路径 {@code confirm-offline-pay} 是旧入口的网关别名，不能再用。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.RECEIVE + "')")
    @PostMapping("/biz/order/offline-pay/confirm")
    public OrderVO confirmOfflinePayWithMethod(@Valid @RequestBody ConfirmOfflinePayReq req) {
        var ctx = BizContext.current();
        return merchantOrderService.confirmOfflinePay(ctx.requireMerchantNo(), ctx.currentStoreNo(),
                req.subOrderNo(), operator.currentNo(), req.method());
    }

    /** 改店内备注；顾客看不到，也不动顾客自己的留言。空 = 清掉 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.ORDER_CREATE + "')")
    @PostMapping("/biz/order/remark/update")
    public OrderRemark updateRemark(@Valid @RequestBody OrderRemark req) {
        var ctx = BizContext.current();
        return new OrderRemark(req.subOrderNo(), merchantOrderService.updateRemark(ctx.requireMerchantNo(),
                ctx.currentStoreNo(), req.subOrderNo(), req.remark()));
    }

    /** 取消还没付款的线上单；柜台单走 {@code /biz/store-order/cancel}，两处同一个权限 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.ORDER_CREATE + "')")
    @PostMapping("/biz/order/cancel")
    public OrderVO cancel(@Valid @RequestBody CancelReq req) {
        var ctx = BizContext.current();
        return merchantOrderService.cancel(ctx.requireMerchantNo(), ctx.currentStoreNo(), req.subOrderNo(),
                req.reason(), operator.currentNo());
    }

    /** @param method 收款方式，取值见 {@link OfflineReceiptCodes#METHODS} */
    public record ConfirmOfflinePayReq(@NotBlank @Size(max = 64) String subOrderNo,
                                       @NotNull @Pattern(regexp = OfflineReceiptCodes.METHODS) String method) {
    }

    /** 店内备注，入参与返回同一个形状 */
    public record OrderRemark(@NotBlank @Size(max = 64) String subOrderNo, @Size(max = 255) String remark) {
    }

    /** @param reason 顾客在订单时间线上看得到；流水文案一列 64 宽，留出前缀 */
    public record CancelReq(@NotBlank @Size(max = 64) String subOrderNo, @NotBlank @Size(max = CancelReasons.MAX_WITH_PREFIX) String reason) {
    }

    /**
     * @param expressNo      快递单号
     * @param expressCompany 快递公司，取 {@code ExpressCompanies} 里的码（如 SF / ZTO）。
     *                       <b>原样是微信的 delivery_id</b>，上报时直接发过去 ——
     *                       中间再映射一次就多一处会错的地方
     */
    public record ShipReq(String expressNo, String expressCompany, Boolean confirmExistingTrace) {
    }
}
