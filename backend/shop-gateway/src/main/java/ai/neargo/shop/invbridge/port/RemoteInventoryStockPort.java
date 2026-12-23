package ai.neargo.shop.invbridge.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryHostApi;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.invbridge.IndustryDemandPlans;
import ai.neargo.shop.invbridge.InvMirrorEvent;
import ai.neargo.shop.invbridge.InventoryLifecycleCommand;
import ai.neargo.shop.invbridge.ReservationHoldTtl;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import ai.neargo.shop.product.service.PresaleStockService;
import ai.neargo.shop.spi.product.InventoryProductPort;
import ai.neargo.shop.spi.product.OnlineQuotaPort;
import ai.neargo.shop.spi.product.OriginalStockReturnPort;
import ai.neargo.shop.spi.product.StockDispositionContract.ReservationOwner;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.trade.entity.OrdAfterSale;
import ai.neargo.shop.trade.mapper.TradeMappers.AfterSaleMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * 远程形态 + {@code stock-authority=INVENTORY}：线上下单的库存全部经独立服务（TDD-进销存独立服务与多业态 §2.30）。
 *
 * <p>与内嵌 {@link InventoryStockPort} 同一份语义，只是每个商家都按「已翻到服务」走（远程形态没有本地账）：
 * <ul>
 *   <li>锁货按 SKU 所属商家分组，每家一笔预留（物料 = SKU 号、库位 = 门店号，由服务换号）；全成全败 ——
 *       任一家失败撤回已占的几家再抛；</li>
 *   <li>按单号 / 履约单号的动作（提交、付款分配、出库、释放）走服务的系统级接口，只碰本系统写在服务上的商家；</li>
 *   <li>v2 付款确认照内嵌落一条 {@code ALLOCATE} 发件箱命令，由 {@code RemoteInventoryLifecycleConsumer} 送到服务（可重投）；</li>
 *   <li>退货回补按原单（售后单 → 原订单 + 商家）、退货收货按售后单的商家；</li>
 *   <li>服务不可用（连不上、超时、熔断中）→ 锁货抛错、拒单（§7.2 Q7，与内嵌已翻商家相同）；释放失败只记日志，交给预留到期回收。</li>
 * </ul>
 */
@Component
@Primary
@ConditionalOnInventoryService
@ConditionalOnProperty(prefix = "shop.inventory", name = "stock-authority", havingValue = "INVENTORY")
public class RemoteInventoryStockPort implements StockPort, ReservationOwner {

    private static final Logger log = LoggerFactory.getLogger(RemoteInventoryStockPort.class);

    private final ServiceStockRoute route;
    private final InventoryClient client;
    private final InventoryProductPort products;
    private final AfterSaleMapper afterSales;
    private final ReservationHoldTtl holdTtl;
    private final OutboxEventBus events;
    private final ObjectProvider<OriginalStockReturnPort> originalReturns;
    /** 门店交易库里的门店库存：实物数在服务上；商品页按店看的那一行由它开，线上额度的占用由它释放与确认 */
    private final StockPort storeStock;
    private final ObjectProvider<OnlineQuotaPort> onlineQuota;
    private final PresaleStockService presale;
    private final PresaleArrivals arrivals;

    private IndustryDemandPlans plans;

    @Autowired(required = false)
    void demandPlans(IndustryDemandPlans plans) {
        this.plans = plans;
    }

    @Autowired
    public RemoteInventoryStockPort(InventoryClient client, InventoryProductPort products, AfterSaleMapper afterSales,
                                    ReservationHoldTtl holdTtl, OutboxEventBus events,
                                    ObjectProvider<OriginalStockReturnPort> originalReturns,
                                    @Qualifier("stockPortImpl") StockPort storeStock,
                                    ObjectProvider<OnlineQuotaPort> onlineQuota,
                                    PresaleStockService presale, PresaleArrivals arrivals, StoreLocations locations) {
        this(new ServiceStockRoute(client.reservations(), locations), client, products, afterSales, holdTtl, events,
                originalReturns, storeStock, onlineQuota, presale, arrivals);
    }

    RemoteInventoryStockPort(ServiceStockRoute route, InventoryClient client, InventoryProductPort products,
                             AfterSaleMapper afterSales, ReservationHoldTtl holdTtl, OutboxEventBus events,
                             ObjectProvider<OriginalStockReturnPort> originalReturns, StockPort storeStock,
                             ObjectProvider<OnlineQuotaPort> onlineQuota,
                             PresaleStockService presale, PresaleArrivals arrivals) {
        this.route = route;
        this.client = client;
        this.products = products;
        this.afterSales = afterSales;
        this.holdTtl = holdTtl;
        this.events = events;
        this.originalReturns = originalReturns;
        this.storeStock = storeStock;
        this.onlineQuota = onlineQuota;
        this.presale = presale;
        this.arrivals = arrivals;
    }

    @Override
    public String stockAuthority() {
        return "INVENTORY";
    }

    @Override
    public List<String> lock(String lockNo, List<SkuQty> items) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        long ttl = ReservationHoldTtl.secondsOf(holdTtl);
        List<String> reserved = new ArrayList<>();
        try {
            for (var group : byMerchant(items).entrySet()) {
                int lifecycleVersion = group.getValue().stream().mapToInt(SkuQty::lifecycleVersion).max().orElse(1);
                route.reserve(group.getKey(), lockNo, group.getValue(), ttl, lifecycleVersion);
                reserved.add(group.getKey());
            }
        } catch (RuntimeException e) {
            reserved.forEach(merchant -> route.cancelQuietly(merchant, lockNo));
            throw e;
        }
        return List.of();
    }

    /**
     * 线上单：先占「线上放多少」，再向服务预留。服务没预留成，占的额度随保存点一起退回，外层下单事务不受影响 ——
     * 去掉赠品会用同一个单号再来一次。
     */
    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.NESTED)
    public List<String> lockOnline(String lockNo, List<SkuQty> items) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        List<SkuQty> inStock = new ArrayList<>();
        byMerchant(items).forEach((merchant, group) -> {
            List<SkuQty> early = new ArrayList<>();
            List<SkuQty> now = new ArrayList<>();
            merged(group).forEach(item -> (onPresale(merchant, item) ? early : now).add(item));
            presale.hold(lockNo, merchant, early);
            onlineQuota.getObject().hold(lockNo, merchant, now);
            inStock.addAll(now);
        });
        return lock(lockNo, inStock);
    }

    /** 同一张门店订单里的同一件合成一行：整件要么走现货要么走预售，不拆开 */
    private static List<SkuQty> merged(List<SkuQty> items) {
        Map<List<Object>, SkuQty> out = new LinkedHashMap<>();
        items.forEach(i -> out.merge(Arrays.asList(i.skuNo(), i.storeNo(), i.fulfillmentRef(), i.lifecycleVersion()), i,
                (a, b) -> new SkuQty(a.skuNo(), Math.addExact(a.qty(), b.qty()), a.storeNo(), a.fulfillmentRef(),
                        a.lifecycleVersion())));
        return List.copyOf(out.values());
    }

    /**
     * 这一件要不要走预售：现货够就走现货，不够才用预售额度（与平台库存同一次序，先吃额度会让采购按虚高的数备货）。
     * 现货不够、预售也不够，但货已经欠着别的预售单时直接拒：服务上看着有货，那些货不是给这张单的。
     */
    private boolean onPresale(String merchant, SkuQty item) {
        var facts = presale.facts(item.storeNo(), item.skuNo());
        if (facts.open() <= 0 && facts.owed() <= 0
                || inStockOnline(merchant, item.skuNo(), item.storeNo(), facts.owed()) >= item.qty()) {
            return false;
        }
        if (facts.open() >= item.qty() && item.lifecycleVersion() == 2 && item.fulfillmentRef() != null
                && onlineQuota.getObject().follows(merchant, item.storeNo(), item.skuNo())) {
            return true;
        }
        if (facts.owed() > 0) {
            throw new ShortageException();
        }
        return false;
    }

    @Override
    public void release(String lockNo, List<SkuQty> originalNeeds) {
        storeStock.release(lockNo);
        byMerchant(originalNeeds).keySet().forEach(merchant -> route.cancel(merchant, lockNo));
    }

    @Override
    public void release(String lockNo) {
        storeStock.release(lockNo);
        // 计划单没有到期清理兜底，关单事务里落命令、提交后送到服务，失败可重投
        if (plans != null && plans.planned(lockNo)) {
            events.publish(new InventoryLifecycleCommand(InvMirrorEvent.RELEASE, lockNo, List.of(), lockNo));
            return;
        }
        route.releaseByRef(lockNo);
    }

    /** 付清：线上额度就此用掉。之后退款不还它，与限量相同；按比例、留货这几种规则由写回重算 */
    @Override
    public void confirm(String lockNo) {
        presale.paid(lockNo);
        storeStock.confirm(lockNo);
        route.commitByRef(lockNo);
    }

    @Override
    public void confirm(String lockNo, int lifecycleVersion) {
        if (lifecycleVersion == 2) {
            presale.paid(lockNo);   // 先把预售行挪到等货，下一句只剩线上额度的行要扣
            storeStock.confirm(lockNo);
            events.publish(new InventoryLifecycleCommand(InvMirrorEvent.ALLOCATE, lockNo, List.of(), lockNo));
        } else {
            confirm(lockNo);
        }
    }

    @Override
    public void allocatePaid(String lockNo) {
        if (plans != null && plans.allocatePaid(lockNo)) return;
        route.allocatePaidByRef(lockNo);
    }

    /** 出库。预售的货还没入库就抛错，由发件箱重投，入库后补上；正常走不到，发货时已经拦过 */
    @Override
    public void issue(String fulfillmentRef) {
        arrivals.fillOrder(fulfillmentRef);
        route.issue(fulfillmentRef);
        if (presale.awaiting(fulfillmentRef)) {
            throw BizException.of(ErrorCode.PRESALE_NOT_ARRIVED);
        }
    }

    @Override
    public boolean awaitingArrival(String fulfillmentRef) {
        return presale.awaiting(fulfillmentRef);
    }

    @Override
    public void releaseAllocated(String fulfillmentRef) {
        presale.releaseWaiting(fulfillmentRef);
        route.releaseAllocated(fulfillmentRef);
    }

    @Override
    public void releaseAllocatedTo(String fulfillmentRef, String orderNo, List<SkuQty> targets) {
        if (targets == null || targets.isEmpty()) throw new IllegalArgumentException("ALLOCATION_TARGETS_REQUIRED");
        var split = presale.releaseTo(fulfillmentRef, targets);
        byMerchant(split.onOrder()).forEach((merchant, group) ->
                route.releaseAllocatedTo(merchant, orderNo, fulfillmentRef, group));
        byMerchant(split.onArrival()).forEach((merchant, group) -> group.forEach(item -> route.releaseAllocatedTo(
                merchant, PresaleArrivals.ref(fulfillmentRef, item.skuNo()), fulfillmentRef, List.of(item))));
    }

    /** 按冻结来源选回补的账（柜台单 / 服务执行在这里分流），账在服务上时回到 {@link #restoreAtService} */
    @Override
    public RestoreResult restore(String restoreNo, String originalOrderNo, List<SkuQty> items) {
        var router = originalReturns.getIfAvailable();
        if (router == null) throw new IllegalStateException("FROZEN_RETURN_AUTHORITY_UNAVAILABLE");
        return router.restore(restoreNo, originalOrderNo, items);
    }

    /** 柜台门店订单退完：没有售后单可查，原单号由调用方给（建单预留用的门店订单号） */
    @Override
    public void restoreSale(String restoreNo, String originalLockNo, List<SkuQty> items) {
        restoreOriginal(restoreNo, originalLockNo, items);
    }

    /** 退款资源的原单回补（用途号不是售后单号）：按 SKU 所属商家分组 */
    @Override
    public RestoreResult restoreOriginal(String purpose, String originalRef, List<SkuQty> items) {
        byMerchant(items).forEach((merchant, group) -> route.restore(merchant, purpose, originalRef, group));
        return RestoreResult.COMPLETED;
    }

    /** 线上单的原单回补：预售那几件占用在另一个单号下，分开还 */
    @Override
    public RestoreResult restoreOriginal(String purpose, String originalRef, String fulfillmentRef, List<SkuQty> items) {
        byOriginal(purpose, originalRef, fulfillmentRef, items, SkuQty::skuNo).forEach(part ->
                restoreOriginal(part.no(), part.originalRef(), part.lines()));
        return RestoreResult.COMPLETED;
    }

    /** 冻结来源为 INVENTORY 的柜台单 / 服务执行：商家取自冻结来源 */
    public RestoreResult restoreAtService(String entityNo, String restoreNo, String originalOrderNo,
                                          List<SkuQty> items) {
        route.restore(entityNo, restoreNo, originalOrderNo, items);
        return RestoreResult.COMPLETED;
    }

    @Override
    public void receiveReturn(String receiptNo, String afterSaleNo, String originalOrderNo,
                              String fulfillmentRef, List<ReturnLine> lines) {
        if (lines == null || lines.isEmpty()) throw new IllegalArgumentException("RETURN_RECEIPT_LINES_REQUIRED");
        String merchant = afterSale(afterSaleNo).getEntityNo();
        byOriginal(receiptNo, originalOrderNo, fulfillmentRef, lines, ReturnLine::skuNo).forEach(part ->
                route.receiveReturn(merchant, part.no(), afterSaleNo, part.originalRef(), fulfillmentRef, part.lines()));
    }

    /** 服务一次只认一个原占用单号、一个编号 */
    private record Part<T>(String no, String originalRef, List<T> lines) {
    }

    /**
     * 按原占用单号分开：现货一份，预售每个 SKU 一份。最后一份沿用调用方的编号，其余由它派生 ——
     * 按这个编号查到「完成」时，前面几份一定也完成了。
     */
    private <T> List<Part<T>> byOriginal(String no, String orderNo, String fulfillmentRef, List<T> lines,
                                         Function<T, String> skuNo) {
        Set<String> received = presale.receivedSkus(fulfillmentRef);
        Map<String, List<T>> byRef = new TreeMap<>();
        lines.forEach(line -> byRef.computeIfAbsent(received.contains(skuNo.apply(line))
                ? PresaleArrivals.ref(fulfillmentRef, skuNo.apply(line)) : orderNo, k -> new ArrayList<>()).add(line));
        List<Part<T>> out = new ArrayList<>();
        byRef.forEach((ref, group) -> out.add(new Part<>(out.size() == byRef.size() - 1 ? no
                : ServiceStockRoute.key("PS", no, ref), ref, group)));
        return out;
    }

    /**
     * 收货单号由售后单号派生（{@code RR-} + 售后单号，见 AfterSaleServiceImpl），据此找回商家。
     * 认不出的单号不归库存服务管（NOT_TRACKED）；服务没回应时按未完成（PENDING）显示。
     */
    @Override
    public String returnReceiptStatus(String receiptNo) {
        if (receiptNo == null || !receiptNo.startsWith("RR-")) {
            return "NOT_TRACKED";
        }
        try {
            return route.returnReceiptStatus(afterSale(receiptNo.substring(3)).getEntityNo(), receiptNo);
        } catch (RuntimeException e) {
            log.warn("退货收货状态没取到 receiptNo={} 原因={}", receiptNo, e.getClass().getSimpleName());
            return "PENDING";
        }
    }

    /** 商品页改库存 → 服务上落一张盘点单。没改成就报错；不记库存的货服务上本来就没有账，不用改 */
    @Override
    public void setOnHand(String skuNo, String storeNo, int onHand, String reason) {
        String merchant = products.entityOfSkus(List.of(skuNo)).get(skuNo);
        if (merchant != null && managed(merchant, skuNo)) {
            route.setOnHand(merchant, skuNo, storeNo, onHand, reason);
        }
    }

    private boolean managed(String merchant, String skuNo) {
        return products.skus(merchant, List.of(skuNo)).stream()
                .anyMatch(sku -> products.isManaged(merchant, sku.goodsNo()));
    }

    /** 建商品那一刻服务上还没有物料（投影是异步的），初始数设不进去：只记日志，不挡建商品 */
    @Override
    public void seedOnHand(String skuNo, String storeNo, int onHand, String reason) {
        try {
            setOnHand(skuNo, storeNo, onHand, reason);
        } catch (BizException e) {
            if (e.errorCode() != ErrorCode.NOT_FOUND) throw e;
            log.warn("新商品的初始库存没有设进库存服务 sku={} qty={}", skuNo, onHand);
        }
    }

    @Override
    public void startStoreStock(String entityNo, String storeNo, String skuNo) {
        storeStock.startStoreStock(entityNo, storeNo, skuNo);
    }

    @Override
    public int sellable(String skuNo) {
        return sellable(skuNo, null);
    }

    /**
     * 这家店此刻可下单件数 = 服务 {@code stock-at} 的 available（与锁货同一个库位：门店的出货库位，空门店落默认库位）。
     * 服务上没有这件物料回 0；服务不可用回「不拦」—— 加购误拒的代价比结算时再拦大，锁货仍是唯一的闸。
     */
    @Override
    public int sellable(String skuNo, String storeNo) {
        String merchant = products.entityOfSkus(List.of(skuNo)).get(skuNo);
        if (merchant == null) {
            return 0;
        }
        try {
            return client.owner(merchant, null, "SYSTEM").stockAt(storeNo, List.of(skuNo)).stream()
                    .filter(r -> skuNo.equals(r.itemRef())).mapToInt(InventoryHostApi.StockAtRow::available)
                    .findFirst().orElse(0);
        } catch (InventoryException e) {
            if (e.error() == InventoryError.NOT_FOUND) {
                return 0;
            }
            log.warn("加购可售量没取到，放行 sku={} 原因={}", skuNo, e.error().key());
            return Integer.MAX_VALUE;
        }
    }

    /** 现货与预售取大，不相加：下单是整件先试现货，不够再整件走预售 */
    @Override
    public int sellableOnline(String skuNo, String storeNo) {
        String merchant = products.entityOfSkus(List.of(skuNo)).get(skuNo);
        if (merchant == null) {
            return 0;
        }
        var facts = presale.facts(storeNo, skuNo);
        int now = inStockOnline(merchant, skuNo, storeNo, facts.owed());
        return facts.open() > now && onlineQuota.getObject().follows(merchant, storeNo, skuNo) ? facts.open() : now;
    }

    /** 线上单能用的现货：服务可用减去欠预售单的，再与线上额度取小 */
    private int inStockOnline(String merchant, String skuNo, String storeNo, int owed) {
        int there = sellable(skuNo, storeNo);
        int free = there == Integer.MAX_VALUE ? there : Math.max(0, there - owed);
        Integer left = free == 0 ? null : onlineQuota.getObject().left(merchant, storeNo, skuNo);
        return left == null ? free : Math.min(free, left);
    }

    /** SKU 归哪家商家（商品域按 SKU 号查）；查不到的 SKU 不下单 */
    private Map<String, List<SkuQty>> byMerchant(List<SkuQty> items) {
        Map<String, String> owners = products.entityOfSkus(items.stream().map(SkuQty::skuNo).distinct().toList());
        Map<String, List<SkuQty>> out = new LinkedHashMap<>();
        for (SkuQty item : items) {
            String merchant = owners.get(item.skuNo());
            if (merchant == null) {
                throw BizException.of(ErrorCode.NOT_FOUND);
            }
            out.computeIfAbsent(merchant, k -> new ArrayList<>()).add(item);
        }
        return out;
    }

    private OrdAfterSale afterSale(String afterSaleNo) {
        var rows = DataScopeContext.executeWithoutScope(() -> afterSales.selectList(
                Wrappers.<OrdAfterSale>lambdaQuery().eq(OrdAfterSale::getAfterSaleNo, afterSaleNo)));
        if (rows.size() != 1 || rows.getFirst().getPayGroupNo() == null || rows.getFirst().getEntityNo() == null) {
            throw new IllegalStateException("STOCK_RETURN_SOURCE_UNAVAILABLE");
        }
        return rows.getFirst();
    }
}
