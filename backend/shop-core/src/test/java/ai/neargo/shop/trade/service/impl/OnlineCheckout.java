package ai.neargo.shop.trade.service.impl;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.common.PayModes;
import ai.neargo.shop.common.PayScenes;
import ai.neargo.shop.common.promotion.CouponCalculation;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.numbering.DocumentNumberFormatter;
import ai.neargo.shop.numbering.DocumentType;
import ai.neargo.shop.numbering.ReservedDocumentNumber;
import ai.neargo.shop.numbering.store.DocumentNumberCoordinator;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.entity.PmtActivityGoods;
import ai.neargo.shop.promotion.entity.PmtEnrollment;
import ai.neargo.shop.promotion.mapper.PmtActivityScopeMapper;
import ai.neargo.shop.promotion.mapper.PromotionMappers.ActivityMapper;
import ai.neargo.shop.promotion.mapper.PromotionMappers.EnrollmentMapper;
import ai.neargo.shop.promotion.service.impl.ActivityOrderQuota;
import ai.neargo.shop.promotion.service.impl.ActivityPricingServiceImpl;
import ai.neargo.shop.promotion.service.impl.MarketingCurrency;
import ai.neargo.shop.promotion.service.impl.MerchantActivityScopes;
import ai.neargo.shop.spi.fulfillment.FreightPort;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.marketing.AttributionPort;
import ai.neargo.shop.spi.marketing.CampaignPort;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.spi.marketing.GroupJoinPort;
import ai.neargo.shop.spi.member.MemberQueryPort;
import ai.neargo.shop.spi.member.MemberQueryPort.MemberSnapshot;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.pay.PayChannelMasterPort;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.GoodsQueryPort.SkuSnapshot;
import ai.neargo.shop.spi.product.GoodsTypes;
import ai.neargo.shop.spi.product.PayModePort;
import ai.neargo.shop.spi.product.ReviewQueryPort;
import ai.neargo.shop.spi.product.SaleRestrictionPort;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.settle.SettlePort;
import ai.neargo.shop.spi.trade.ShipmentTraceQueryPort;
import ai.neargo.shop.spi.user.AdmissionPort;
import ai.neargo.shop.spi.user.AppointmentSlotPort;
import ai.neargo.shop.spi.user.CommunityQueryPort;
import ai.neargo.shop.spi.user.MerchantAdminPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.MerchantQueryPort.PayCapability;
import ai.neargo.shop.spi.user.MerchantQueryPort.PaymentRoute;
import ai.neargo.shop.spi.user.PickupQueryPort;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import ai.neargo.shop.spi.user.UserQueryPort;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.promotion.port.OrderBenefitPortImpl;
import ai.neargo.shop.promotion.port.PosActivityPortImpl;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper;
import ai.neargo.shop.trade.policy.OnlinePricing;
import ai.neargo.shop.trade.policy.PricingMarketPolicy;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers.CartItemMapper;
import ai.neargo.shop.trade.order.mapper.AfterSaleMapper;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.OrderStatusLogMapper;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.points.OrderPointsCoordinator;
import ai.neargo.shop.trade.order.points.OrderPointsTargetFactory;
import ai.neargo.shop.trade.order.points.PointsOrderPlacementCoordinator;
import ai.neargo.shop.trade.order.refund.service.RefundCouponScopeService;
import ai.neargo.shop.trade.order.service.create.OrderCreateRequestHasher;
import ai.neargo.shop.trade.order.service.create.OrderCreationRecoveryService;
import ai.neargo.shop.trade.order.service.create.OrderStockAllocator;
import ai.neargo.shop.trade.order.service.lifecycle.PaymentResolutionService;
import ai.neargo.shop.trade.order.service.StoreOrderQueryService;
import ai.neargo.shop.trade.service.AfterSaleRuleService;
import ai.neargo.shop.trade.service.AfterSaleService;
import ai.neargo.shop.trade.service.CloseRuleService;
import ai.neargo.shop.trade.service.OrderService.CreateOrderCommand;
import ai.neargo.shop.trade.support.OrderNoGenerator;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

/**
 * 真的线上下单配真的营销算价，库与别的域是替身。
 *
 * <p>主体 E1 有 S1、S2 两家店，E2 有 S3 一家。活动、券、名额都放在这里的列表里，营销那边按它们算。
 */
final class OnlineCheckout {
    static final String BUYER = "U1", SHOP_COUPON = "CP-SHOP", PLATFORM_COUPON = "CP-PLATFORM";

    /** 规格 → 门店、人民币标价、台币标价（分）。台币只有整元 */
    private record Sku(String entity, String store, long cny, long twd) {}

    private static final Map<String, Sku> SKUS = Map.of("A", new Sku("E1", "S1", 2990, 3000), "B",
            new Sku("E1", "S1", 4550, 4500), "C", new Sku("E1", "S1", 1200, 1200), "D", new Sku("E1", "S2", 3330, 3300),
            "E", new Sku("E2", "S3", 6400, 6400));

    /** @param entity 券的主体；平台券为空 */
    record Coupon(String entity, String mode, long value, long threshold) {}

    final String currency;
    final List<PmtActivity> activities = new ArrayList<>();
    final Map<String, List<String>> activityGoods = new HashMap<>();
    final Map<String, Coupon> coupons = new LinkedHashMap<>();
    /** 占了哪些名额 */
    final List<ActivityOrderQuota.Request> reserved = new ArrayList<>();
    final List<String> usedCoupons = new ArrayList<>();
    final List<OrdOrder> payments = new ArrayList<>();
    final List<OrdSubOrder> subs = new ArrayList<>();
    final List<OrdItem> items = new ArrayList<>();
    /** 积分那边收到的草稿 */
    PointsOrderPlacementCoordinator.Draft pointsDraft;
    /** 库存只够付费的，赠品锁不到 */
    boolean giftsOutOfStock;

    final MerchantQueryPort merchants = mock(MerchantQueryPort.class);
    final ActivityOrderQuota quota = mock(ActivityOrderQuota.class);
    final CouponPort couponPort = mock(CouponPort.class);
    final CashSteps steps = mock(CashSteps.class);
    final MemberQueryPort grades = mock(MemberQueryPort.class);
    final PosActivitySaleMapper saleFacts = mock(PosActivitySaleMapper.class);
    final ActivityPricingServiceImpl marketing;
    final OrderServiceImpl orders;

    static {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        List.of(PmtActivity.class, PmtEnrollment.class, OrdOrder.class, OrdSubOrder.class, OrdItem.class,
                ai.neargo.shop.trade.entity.OrdCartItem.class, ai.neargo.shop.trade.entity.OrdStatusLog.class)
                .forEach(type -> TableInfoHelper.initTableInfo(assistant, type));
    }

    OnlineCheckout(String currency) {
        this.currency = currency;
        login(BUYER);
        marketing = marketing();
        orders = orders();
    }

    static void login(String userNo) {
        var user = LoginUser.consumer(userNo, "买家");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }

    // ------------------------------------------------------------------ 活动与券

    PmtActivity activity(String no, String trigger, String benefit, String... goods) {
        var a = new PmtActivity();
        a.setActivityNo(no);
        a.setTenantNo("MAIN");
        a.setName("活动 " + no);
        a.setEntityNo("E1");
        a.setOwner(PmtActivity.OWNER_MERCHANT);
        a.setStatus(PmtActivity.RUNNING);
        a.setTriggerType(trigger);
        a.setBenefitType(benefit);
        activities.add(a);
        activityGoods.put(no, List.of(goods));
        return a;
    }

    PmtActivity flash(String sku, long price) {
        var a = activity("FLASH", PmtActivity.TRIGGER_GOODS, PmtActivity.BENEFIT_PRICE, "G-" + sku);
        a.setBenefitAmountMinor(price);
        return a;
    }

    PmtActivity gift(String sku, int buy, int free) {
        var a = activity("GIFT", PmtActivity.TRIGGER_QTY, PmtActivity.BENEFIT_GIFT, "G-" + sku);
        a.setTriggerQty(buy);
        a.setBenefitQty(free);
        return a;
    }

    /** 满额减 */
    PmtActivity cut(String no, long threshold, long off) {
        var a = activity(no, PmtActivity.TRIGGER_AMOUNT, PmtActivity.BENEFIT_CUT);
        a.setTriggerAmountMinor(threshold);
        a.setBenefitAmountMinor(off);
        return a;
    }

    /** 平台满额减，E1 报了名 */
    PmtActivity platform(long threshold, long off, int platformShareBp, String... skus) {
        var a = cut("PLATFORM", threshold, off);
        a.setEntityNo(PmtActivity.PLATFORM_ENTITY);
        a.setOwner(PmtActivity.OWNER_PLATFORM);
        a.setPlatformShareBp(platformShareBp);
        activityGoods.put("PLATFORM", List.of(skus).stream().map(s -> "G-" + s).toList());
        return a;
    }

    /** 买家在这家主体是金卡，付标价的几成 */
    void gold(String entity, int payableRateBp) {
        when(grades.gradeDiscount("MAIN", entity, BUYER)).thenReturn(Optional.of(
                new MemberQueryPort.GradeDiscount("GOLD", "金卡", payableRateBp, "LR-1")));
    }

    // ------------------------------------------------------------------ 下单

    CreateOrderCommand cart(String coupon, Long points, Map<String, String> choices, String... skuQty) {
        return command(Fulfillments.MERCHANT_DELIVERY, null, coupon, points, choices, skuQty);
    }

    CreateOrderCommand command(String fulfillment, String payMode, String coupon, Long points,
            Map<String, String> choices, String... skuQty) {
        return new CreateOrderCommand(lines(skuQty), fulfillment, null, "ADDR", coupon, points, null, null, payMode,
                PayScenes.MP_WECHAT, null, null, false, choices);
    }

    CreateOrderCommand opening(String coupon, String... skuQty) {
        return new CreateOrderCommand(lines(skuQty), Fulfillments.MERCHANT_DELIVERY, null, "ADDR", coupon, null, null,
                null, null, PayScenes.MP_WECHAT, null, null, true, null);
    }

    private static List<CreateOrderCommand.Item> lines(String... skuQty) {
        return List.of(skuQty).stream().map(s -> s.split("\\*")).map(p -> new CreateOrderCommand.Item("G-" + p[0],
                p[0], Integer.parseInt(p[1]))).toList();
    }

    /**
     * 建成的单：{@code 商品额|运费|优惠|应收}，每张子单一段
     * {@code 门店 商品额+运费-优惠(平台/商家)=应收[规格×件数@单价:实付:活动优惠类型 金额,…]}，再是占的名额（记的减额/占的预算）、券、交给积分的行金额。
     */
    String placed(CreateOrderCommand cmd) {
        orders.createFor(BUYER, cmd, "K-" + payments.size());
        return written();
    }

    String written() {
        var order = payments.getLast();
        return order.getGoodsAmount() + "|" + order.getFreightAmount() + "|" + order.getDiscountAmount() + "|"
                + order.getPayAmount() + subs.stream().map(s -> " " + s.getStoreNo() + " " + s.getGoodsAmount() + "+"
                        + s.getFreightAmount() + "-" + s.getDiscountAmount() + "(" + s.getDiscountPlatform() + "/"
                        + s.getDiscountMerchant() + ")=" + s.getPayAmount() + items.stream()
                                .filter(i -> s.getStoreOrderNo().equals(i.getStoreOrderNo())).map(OnlineCheckout::text)
                                .collect(Collectors.joining(",", "[", "]"))).collect(Collectors.joining())
                + reserved.stream().map(r -> " " + r.activityNo() + "=" + r.amountMinor() + "/" + r.budgetMinor())
                        .collect(Collectors.joining())
                + usedCoupons.stream().map(c -> " " + c).collect(Collectors.joining())
                + (pointsDraft == null ? "" : " 积分按 " + pointsDraft.basePayMinor() + pointsDraft.candidates().stream()
                        .flatMap(c -> c.target().target().items().stream()).map(i -> String.valueOf(i.goodsMinor()))
                        .collect(Collectors.joining(",", "[", "]")));
    }

    private static String text(OrdItem i) {
        return i.getSkuNo() + "×" + i.getQty() + "@" + i.getPrice() + ":" + i.getPaidShareMinor()
                + (i.getActivityNo() == null ? "" : ":" + i.getActivityBenefitType() + " " + i.getActivityBenefitMinor());
    }

    // ------------------------------------------------------------------ 装配

    private ActivityPricingServiceImpl marketing() {
        var heads = mock(ActivityMapper.class);
        when(heads.selectList(any())).thenAnswer(this::activitiesOf);
        when(heads.selectOne(any())).thenAnswer(a -> activitiesOf(a).stream().findFirst().orElse(null));
        var scopes = mock(MerchantActivityScopes.class);
        when(scopes.goods(anyCollection())).thenAnswer(a -> goodsScopes(no -> a.<Collection<String>>getArgument(0).contains(no)));
        when(scopes.goodsReferencing(any(), any(), anyCollection())).thenAnswer(a -> goodsScopes(no -> true).stream()
                .filter(s -> a.<Collection<String>>getArgument(2).contains(s.getRefNo())).toList());
        when(scopes.audience(anyCollection())).thenReturn(List.of());
        when(scopes.rules(anyString())).thenReturn(List.of());
        var members = mock(MemberQueryPort.class);
        when(members.judge(any(), any())).thenReturn(MemberSnapshot.notMember());
        when(quota.reserve(any())).thenAnswer(a -> {
            reserved.add(a.getArgument(0));
            return new ActivityOrderQuota.Taken("USE-" + reserved.size(), true, false);
        });
        var currencies = mock(MarketingCurrency.class);
        when(currencies.of(any())).thenReturn(currency);
        var service = new ActivityPricingServiceImpl(heads, scopes, members, quota, currencies);

        var markets = mock(MarketPort.class);
        when(markets.find("M")).thenReturn(Optional.of(new MarketPort.MarketBrief("M", "市场", currency, 2,
                "Asia/Taipei", 1, true)));
        when(merchants.marketOf(any())).thenReturn("M");
        ReflectionTestUtils.setField(service, "posMarkets", markets);
        ReflectionTestUtils.setField(service, "posMerchants", merchants);
        ReflectionTestUtils.setField(service, "snapshotJson", JsonMapper.builder().build());
        var products = mock(GoodsQueryPort.class);
        when(products.skuCounts(anyCollection())).thenReturn(Map.of());
        service.setProducts(new StaticListableBeanFactory(Map.of("products", products)).getBeanProvider(GoodsQueryPort.class));

        var enrollments = mock(EnrollmentMapper.class);
        when(enrollments.selectList(any())).thenAnswer(a -> activities.stream()
                .filter(x -> PmtActivity.OWNER_PLATFORM.equals(x.getOwner()) && values(a).contains("E1")).map(x -> {
                    var e = new PmtEnrollment();
                    e.setTenantNo("MAIN");
                    e.setEnrollmentNo("EN-" + x.getActivityNo());
                    e.setActivityNo(x.getActivityNo());
                    e.setScopeVersionNo("V1");
                    e.setEntityNo("E1");
                    return e;
                }).toList());
        var enrolled = mock(PmtActivityScopeMapper.class);
        when(enrolled.enrollmentGoods(any(), anyString(), any())).thenAnswer(a -> activityGoods.get(
                a.<String>getArgument(1).substring(3)));
        service.setEnrollmentMappers(enrollments, enrolled);
        return service;
    }

    /** 条件里点了活动号的按活动号，否则按主体 */
    private List<PmtActivity> activitiesOf(InvocationOnMock call) {
        var values = values(call);
        boolean named = activities.stream().anyMatch(a -> values.contains(a.getActivityNo()));
        return activities.stream().filter(a -> values.contains(named ? a.getActivityNo() : a.getEntityNo())).toList();
    }

    private static Collection<Object> values(InvocationOnMock call) {
        AbstractWrapper<?, ?, ?> where = call.getArgument(0);
        where.getSqlSegment();
        return where.getParamNameValuePairs().values();
    }

    private List<PmtActivityGoods> goodsScopes(java.util.function.Predicate<String> activity) {
        return activityGoods.entrySet().stream().filter(e -> activity.test(e.getKey()))
                .flatMap(e -> e.getValue().stream().map(ref -> {
                    var g = new PmtActivityGoods();
                    g.setActivityNo(e.getKey());
                    g.setScopeType(PmtActivityGoods.GOODS);
                    g.setRefNo(ref);
                    return g;
                })).toList();
    }

    /** 与 shop-gateway 的 CampaignPortRouter 一样转给营销；它在上层模块，这里够不着 */
    private CampaignPort campaigns() {
        return new CampaignPort() {
            @Override
            public Discount autoDiscount(List<MerchantAmount> groups) {
                return CampaignPort.pick(candidates(groups), Map.of());
            }

            @Override
            public Discount autoDiscount(List<MerchantAmount> groups, Map<String, String> choices) {
                return CampaignPort.pick(candidates(groups), choices == null ? Map.of() : choices);
            }

            @Override
            public List<AppliedActivity> candidates(List<MerchantAmount> groups) {
                return marketing.candidates(BUYER, groups);
            }

            @Override
            public Map<String, Long> flashPrices(Collection<String> goodsNos) {
                return marketing.flashPrices(BUYER, goodsNos);
            }

            @Override
            public Map<String, GiftRule> giftRules(Collection<String> goodsNos) {
                return marketing.giftRules(BUYER, goodsNos);
            }

            @Override
            public void release(String orderNo) {
                marketing.release(orderNo);
            }

            @Override
            public void commit(String userNo, String orderNo, Discount discount) {
                marketing.commit(userNo, orderNo, discount);
            }

            @Override
            public void commitItemBenefits(String userNo, String orderNo, List<ItemBenefitUse> uses) {
                uses.stream().filter(u -> u.activityNo() != null).forEach(u -> marketing.commitItemUsage(userNo, orderNo,
                        u.activityNo(), u.merchantNo(), 1, u.amountMinor()));
            }
        };
    }

    private SkuSnapshot snapshot(String no) {
        var sku = SKUS.get(no);
        long list = "TWD".equals(currency) ? sku.twd() : sku.cny();
        var flash = marketing.flashOffers(BUYER, List.of("G-" + no)).get("G-" + no);
        boolean hit = flash != null && flash.priceMinor() < list;
        return new SkuSnapshot(no, "G-" + no, sku.entity(), "品名 " + no, null, null, GoodsTypes.NORMAL, "C1",
                hit ? flash.priceMinor() : list, 100, true, List.of(), null, null, null, null, 500, sku.store(),
                hit ? flash.activityNo() : null, hit ? list - flash.priceMinor() : 0);
    }

    /** 券的算法与营销那边（CouponUseServiceImpl#quote）相同：按本店商品额判门槛，减额按各店金额摊 */
    private CouponPort.Allocation allocate(String no, List<CouponPort.MerchantAmount> groups) {
        var c = coupons.get(no);
        if (c == null) throw BizException.of(ErrorCode.COUPON_NOT_APPLICABLE);
        var mine = groups.stream().filter(g -> c.entity() == null || c.entity().equals(g.merchantNo())).toList();
        long base = mine.stream().mapToLong(CouponPort.MerchantAmount::goodsAmount).sum();
        if (mine.isEmpty() || base < c.threshold()) throw BizException.of(ErrorCode.COUPON_NOT_APPLICABLE);
        long total = CouponCalculation.discount(c.mode(), c.value(), null, base);
        if (total <= 0) return CouponPort.Allocation.none();
        var parts = CouponCalculation.allocate(total, mine.stream().map(CouponPort.MerchantAmount::goodsAmount).toList());
        var shares = new ArrayList<CouponPort.MerchantDiscount>();
        for (int i = 0; i < mine.size(); i++) {
            shares.add(new CouponPort.MerchantDiscount(mine.get(i).merchantNo(), parts.get(i), mine.get(i).storeNo()));
        }
        return new CouponPort.Allocation(total, c.entity() != null, shares, "券 " + no);
    }

    private OrderServiceImpl orders() {
        when(couponPort.allocate(any(), any(), anyList())).thenAnswer(a -> allocate(a.getArgument(1), a.getArgument(2)));
        when(couponPort.heldUsable(any())).thenAnswer(a -> List.copyOf(coupons.keySet()));
        org.mockito.Mockito.doAnswer(a -> {
            CouponPort.Allocation used = a.getArgument(3);
            return a.getArgument(1) == null ? null : usedCoupons.add(a.getArgument(1) + "=" + used.totalDiscount());
        }).when(couponPort).markUsed(any(), any(), any(), any());

        var paymentMapper = mock(PaymentMapper.class);
        when(paymentMapper.insert(any(OrdOrder.class))).thenAnswer(a -> payments.add(a.getArgument(0)) ? 1 : 0);
        when(paymentMapper.selectOne(any())).thenAnswer(a -> payments.getLast());
        var subMapper = mock(StoreOrderMapper.class);
        when(subMapper.insert(any(OrdSubOrder.class))).thenAnswer(a -> subs.add(a.getArgument(0)) ? 1 : 0);
        when(subMapper.selectList(any())).thenAnswer(a -> List.copyOf(subs));
        var itemMapper = mock(OrderItemMapper.class);
        when(itemMapper.insert(any(OrdItem.class))).thenAnswer(a -> {
            a.<OrdItem>getArgument(0).setId((long) items.size() + 1);
            return items.add(a.getArgument(0)) ? 1 : 0;
        });
        when(itemMapper.selectList(any())).thenReturn(List.of());

        var goods = mock(GoodsQueryPort.class);
        when(goods.snapshot(anyList())).thenAnswer(a -> snapshots(a.getArgument(0)));
        when(goods.snapshot(anyList(), anyMap())).thenAnswer(a -> snapshots(a.getArgument(0)));
        merchants();
        var users = mock(UserQueryPort.class);
        when(users.receiverOf(any(), any())).thenReturn(Optional.of(
                new UserQueryPort.Receiver("收件人", "13800000000", "地址", null, null)));
        var closing = mock(CloseRuleService.class);
        when(closing.unpaidMinutes()).thenReturn(15);
        var replay = mock(RequestIdempotencyPort.class);
        when(replay.execute(any(), any(), any(), any(), any(), any())).thenAnswer(a -> a.<Supplier<?>>getArgument(5).get());
        var payModes = mock(PayModePort.class);
        when(payModes.availablePayModes(any(), any(), any())).thenReturn(Set.of(PayModes.ONLINE, PayModes.OFFLINE));

        var service = new OrderServiceImpl(mock(AppointmentSlotPort.class), mock(ReviewQueryPort.class),
                mock(AfterSaleService.class), mock(AfterSaleRuleService.class), paymentMapper, subMapper, itemMapper, payModes,
                mock(CartItemMapper.class), goods, mock(StockPort.class), merchants, mock(MerchantAdminPort.class),
                mock(AttributionPort.class), couponPort, campaigns(), payChannels(), mock(SettlePort.class),
                mock(OrderStatusLogMapper.class), mock(AfterSaleMapper.class), mock(PickupQueryPort.class),
                mock(CommunityQueryPort.class), users, mock(CommunityQueryPort.class), replay, mock(OutboxEventBus.class),
                mock(AdmissionPort.class), closing, mock(ShipmentTraceQueryPort.class), mock(OrderNoGenerator.class),
                mock(RefundCouponScopeService.class));
        service.setOwnershipWrites(mock(StoreOwnershipWritePort.class));
        service.setGroupJoinPort(groups());
        points(service);

        var stock = mock(OrderStockAllocator.class);
        when(stock.reserve(any(), anyList(), anyList())).thenAnswer(a -> !giftsOutOfStock
                || a.getArgument(1).equals(a.getArgument(2)));
        var recovery = mock(OrderCreationRecoveryService.class);
        when(recovery.register(any(), any(), any(), any(), any())).thenAnswer(a -> a.getArgument(0));
        Map.of("documentNumbers", numbers(), "createRequestHasher",
                new OrderCreateRequestHasher(JsonMapper.builder().build()), "creationRecovery", recovery, "stockAllocator",
                stock, "saleRestrictions", mock(SaleRestrictionPort.class), "paymentResolutions",
                mock(PaymentResolutionService.class), "storeQueries", mock(StoreOrderQueryService.class), "freightPort", freight())
                .forEach((field, value) -> ReflectionTestUtils.setField(service, field, value));
        when(steps.of(any())).thenReturn("TWD".equals(currency) ? 100L : 1L);
        ReflectionTestUtils.setField(service, "orderBenefits",
                new OrderBenefitPortImpl(new PosActivityPortImpl(marketing), couponPort, steps, grades));
        ReflectionTestUtils.setField(service, "saleQuotes", new OnlineSaleQuote(saleFacts, steps));
        var market = mock(PricingMarketPolicy.class);
        when(market.require(any())).thenReturn(new MarketPort.MarketBrief("M", "市场", currency, 2, "Asia/Taipei", 1, true));
        ReflectionTestUtils.setField(service, "marketPolicy", market);
        when(saleFacts.linkLine(any(), any(), org.mockito.ArgumentMatchers.anyLong(), any())).thenReturn(1);
        when(saleFacts.linkOnlineQuote(any(), any(), any(), any())).thenReturn(1);
        return service;
    }

    /** 换算法；默认 LEGACY */
    OnlineCheckout pricing(OnlinePricing mode) {
        ReflectionTestUtils.setField(orders, "onlinePricing", mode);
        return this;
    }

    private Map<String, SkuSnapshot> snapshots(List<String> nos) {
        return nos.stream().collect(Collectors.toMap(no -> no, this::snapshot));
    }

    private void merchants() {
        when(merchants.find(any())).thenReturn(Optional.empty());
        when(merchants.payCapabilityOf(any(), any())).thenReturn(new PayCapability(Set.of(), false, 0, 0));
        when(merchants.expressTemplateNo(any(), any())).thenReturn(Optional.of("T1"));
        when(merchants.entityOfStores(anyCollection())).thenReturn(Map.of("S1", "E1", "S2", "E1", "S3", "E2"));
        when(merchants.activeChannelsOf(any(), any())).thenReturn(Set.of("CH"));
        when(merchants.paymentRouteOf(any(), any(), any())).thenAnswer(a -> Optional.of(new PaymentRoute(
                a.getArgument(0), a.getArgument(1), "PM", a.getArgument(2), "SUB", "V1", "DIRECT")));
    }

    private static PayChannelMasterPort payChannels() {
        var port = mock(PayChannelMasterPort.class);
        when(port.payableChannels(any())).thenReturn(List.of("CH"));
        return port;
    }

    private static DocumentNumberCoordinator numbers() {
        var numbers = mock(DocumentNumberCoordinator.class);
        var sequence = new AtomicLong();
        when(numbers.takeReserved(any())).thenAnswer(a -> {
            DocumentType type = a.getArgument(0);
            return new ReservedDocumentNumber(type, LocalDate.now(),
                    DocumentNumberFormatter.format(type, LocalDate.now(), sequence.incrementAndGet()));
        });
        when(numbers.bindReserved(any(), any())).thenAnswer(a -> a.<ReservedDocumentNumber>getArgument(1).value());
        return numbers;
    }

    /** 商品满 100 元免邮，不满收 8 元 */
    private static FreightPort freight() {
        var port = mock(FreightPort.class);
        when(port.quoteMerged(anyList(), any())).thenAnswer(a -> {
            boolean free = a.<List<FreightPort.FreightLine>>getArgument(0).stream()
                    .mapToLong(FreightPort.FreightLine::goodsAmountMinor).sum() >= 10_000;
            return Optional.of(new FreightPort.Quote("T1", free ? 0 : 800, false, null, free));
        });
        return port;
    }

    /** 开团：A 的团价 20 元 */
    private static GroupJoinPort groups() {
        var port = mock(GroupJoinPort.class);
        when(port.quote(any(), any(), anyBoolean(), any())).thenReturn(
                new GroupJoinPort.GroupQuote(null, "GROUP", "G-A", "A", "E1", 2000, null));
        return port;
    }

    private void points(OrderServiceImpl service) {
        var coordinator = mock(OrderPointsCoordinator.class);
        when(coordinator.decide(any())).thenReturn(new OrderPointsCoordinator.Decision(
                OrderPointsCoordinator.Action.READY, 1, false, true, null));
        var placement = mock(PointsOrderPlacementCoordinator.class);
        when(placement.stage(any())).thenAnswer(a -> staged(pointsDraft = a.getArgument(0)));
        when(placement.inspect(any())).thenAnswer(a -> staged(pointsDraft));
        service.setPointsIntegration(coordinator, placement, new OrderPointsTargetFactory(merchants));
    }

    private static PointsOrderPlacementCoordinator.Placement staged(PointsOrderPlacementCoordinator.Draft draft) {
        return new PointsOrderPlacementCoordinator.Placement(draft, null, 1, null, null, null);
    }

    /** 只有积分用例打开：开着时每一单都会问积分 */
    void acceptPoints() {
        ReflectionTestUtils.setField(orders, "pointsEnabled", true);
    }
}
