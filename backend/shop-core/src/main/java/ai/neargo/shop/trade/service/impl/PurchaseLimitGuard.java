package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.platform.PlatformSwitchPort;
import ai.neargo.shop.spi.user.UserQueryPort;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.mapper.DineBatchMapper;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.math.BigDecimal;

/**
 * 每人限购（待办设计 P1）。
 *
 * <p><b>这条规则此前一处都没拦</b>：商家在 B 端设了「每人限购 5 件」，C 端详情页也显示了，
 * 而下单链路从未读过它 —— 只有 c-app 的 mock 在拦，于是本机点一遍是对的，线上买 50 件照样成交。
 *
 * <p>口径（已拍板）：
 * <ul>
 *   <li>按<b>商品</b>算，不按规格 —— 商家填的是「这件货每人几件」；</li>
 *   <li><b>终身累计</b>，不设窗口；</li>
 *   <li>已买量 = 该用户在这件货上、子单<b>不是</b>已取消 / 已退款的行数量之和
 *       （待付款也算 —— 它占着库存，不算的话开十张待付款单就绕过去了）；赠品行不算。</li>
 * </ul>
 *
 * <p>开关 {@value #FLAG}（运营端功能开关，默认开）。关掉 = 回到只显示不拦，给误伤时紧急放行。
 * 下单、预览、加购三处共用这一份，<b>不各写一遍</b> —— 购物车说能加、结账却被拒，比两边都拒更糟。
 */
@Component
public class PurchaseLimitGuard {

    public static final String FLAG = "trade.purchase-limit.enforce";

    private final StoreOrderMapper subOrderMapper;
    private final OrderItemMapper itemMapper;
    private final DineBatchMapper dineBatches;
    private final PlatformSwitchPort switchPort;
    private final UserQueryPort userPort;

    public PurchaseLimitGuard(StoreOrderMapper subOrderMapper, OrderItemMapper itemMapper,
                              DineBatchMapper dineBatches, PlatformSwitchPort switchPort, UserQueryPort userPort) {
        this.subOrderMapper = subOrderMapper;
        this.itemMapper = itemMapper;
        this.dineBatches = dineBatches;
        this.switchPort = switchPort;
        this.userPort = userPort;
    }

    public boolean enforced() {
        return switchPort.bool(FLAG, true);
    }

    /**
     * 该用户在这些商品上已经买了几件（口径见类注释）。没买过的不在结果里。
     *
     * <p><b>绕开数据域</b>：代客下单是商家身份在调，接着域查 C 端用户的子单会静默查出 0 行，
     * 而 0 行恰好是「不拦」—— 闸门在最该生效的那条路上悄悄失效。
     */
    public Map<String, Integer> boughtQty(String userNo, Collection<String> goodsNos) {
        return boughtQty(userNo, goodsNos, false);
    }

    /** @param currentRead 用锁定读（FOR UPDATE）读最新已提交的行，而不是本事务的快照（见 {@link #requireForCreate}） */
    private Map<String, Integer> boughtQty(String userNo, Collection<String> goodsNos, boolean currentRead) {
        Map<String, Integer> out = new HashMap<>();
        if (userNo == null || goodsNos == null || goodsNos.isEmpty()) {
            return out;
        }
        List<String> subNos = countedOrders(userNo, currentRead);
        if (subNos.isEmpty()) {
            return out;
        }
        List<OrdItem> rows = DataScopeContext.executeWithoutScope(() -> itemMapper.selectList(
                Wrappers.<OrdItem>lambdaQuery()
                        .in(OrdItem::getStoreOrderNo, subNos)
                        .in(OrdItem::getGoodsNo, goodsNos)
                        .last(currentRead, "FOR UPDATE")));
        for (OrdItem r : rows) {
            if (Boolean.TRUE.equals(r.getIsGift()) || r.getQty() == null) {
                continue;
            }
            out.merge(r.getGoodsNo(), r.getQty(), Integer::sum);
        }
        return out;
    }

    /**
     * 算已买量的订单。先吃后付的菜在点菜单和结帐单上各有一份：结帐单记着这位顾客时只算结帐单（扣过付款前退的菜），否则算点菜单。
     */
    private List<String> countedOrders(String userNo, boolean currentRead) {
        return DataScopeContext.executeWithoutScope(() -> {
            var orders = subOrderMapper.selectList(Wrappers.<OrdSubOrder>lambdaQuery()
                    .select(OrdSubOrder::getStoreOrderNo, OrdSubOrder::getStatus, OrdSubOrder::getOrderKind,
                            OrdSubOrder::getPayGroupNo)
                    .eq(OrdSubOrder::getUserNo, userNo)
                    .ne(OrdSubOrder::getStatus, OrdSubOrder.CANCELLED)
                    .last(currentRead, "FOR UPDATE"));
            var batches = orders.stream().filter(PurchaseLimitGuard::dineBatch).map(OrdSubOrder::getPayGroupNo).toList();
            // 已退款的结帐单自己不算，它收的点菜单也不该算回来
            var bills = orders.stream().filter(o -> !dineBatch(o)).map(OrdSubOrder::getStoreOrderNo).toList();
            Set<String> billed = batches.isEmpty() || bills.isEmpty() ? Set.of()
                    : dineBatches.billedGroups(batches, bills, currentRead);
            return orders.stream().filter(o -> !OrdSubOrder.REFUNDED.equals(o.getStatus()))
                    .filter(o -> !dineBatch(o) || !billed.contains(o.getPayGroupNo()))
                    .map(OrdSubOrder::getStoreOrderNo).toList();
        });
    }

    private static boolean dineBatch(OrdSubOrder order) {
        return OrdSubOrder.DINE_BATCH.equals(order.getOrderKind());
    }

    /**
     * 这一次要买的量（按商品汇总）加上已买量超过限购就拒。开关关着时什么都不做。
     *
     * @param wanted 商品号 → 这一次的件数
     * @param limits 商品号 → 每人限购（只放设了限购的）
     */
    /** Exact physical-quantity variant includes old integral rows without truncating measured history. */
    public void requireMeasured(String userNo, Map<String, BigDecimal> wanted, Map<String, Integer> limits) {
        if (limits.isEmpty() || !enforced()) return;
        var subNos = countedOrders(userNo, false);
        var bought = new HashMap<String, BigDecimal>();
        if (!subNos.isEmpty()) {
            var rows = DataScopeContext.executeWithoutScope(() -> itemMapper.selectList(Wrappers.<OrdItem>lambdaQuery()
                    .in(OrdItem::getStoreOrderNo, subNos).in(OrdItem::getGoodsNo, limits.keySet())));
            for (var row : rows) if (!Boolean.TRUE.equals(row.getIsGift())) {
                var quantity = row.getSaleQuantity() != null ? row.getSaleQuantity()
                        : row.getQty() == null ? BigDecimal.ZERO : BigDecimal.valueOf(row.getQty());
                bought.merge(row.getGoodsNo(), quantity, BigDecimal::add);
            }
        }
        for (var limit : limits.entrySet()) {
            var remaining = BigDecimal.valueOf(limit.getValue()).subtract(bought.getOrDefault(limit.getKey(), BigDecimal.ZERO));
            if (wanted.getOrDefault(limit.getKey(), BigDecimal.ZERO).compareTo(remaining) > 0) {
                throw BizException.of(ErrorCode.PURCHASE_LIMIT_EXCEEDED, remaining.max(BigDecimal.ZERO));
            }
        }
    }
    public void require(String userNo, Map<String, Integer> wanted, Map<String, Integer> limits) {
        check(userNo, wanted, limits, false);
    }

    /**
     * 下单用的那一版：<b>必须在建单事务里调</b>，同一个买家的几张单在这里排队。
     *
     * <p>{@link #require} 是先读已买量、再放行 —— 两张单并发时各读到「已买 0」，限购 5 件能成交 10 件。
     * 这里先锁买家的账户行（{@link UserQueryPort#lockBuyer}），后到的那张等前一张提交了再读。
     * <b>只排同一个人</b>，不锁商品：别人买同一件货不受影响。
     *
     * <p>已买量用<b>锁定读</b>：MySQL / MariaDB 默认可重复读，本事务在锁到账户行之前早已读过别的表，
     * 快照定格在那一刻 —— 普通 SELECT 读不到前一张刚提交的单，排了队也白排。
     * H2 是读已提交，不加也能过测试；这一句是给生产的。
     *
     * <p>购物车（加购 / 改数量）仍用 {@link #require}：它只是提前提示，最后一道在这里。
     */
    public void requireForCreate(String userNo, Map<String, Integer> wanted, Map<String, Integer> limits) {
        check(userNo, wanted, limits, true);
    }

    private void check(String userNo, Map<String, Integer> wanted, Map<String, Integer> limits, boolean serialized) {
        if (limits.isEmpty() || !enforced()) {
            return;
        }
        if (serialized) {
            userPort.lockBuyer(userNo);
        }
        Map<String, Integer> bought = boughtQty(userNo, limits.keySet(), serialized);
        for (var e : limits.entrySet()) {
            int want = wanted.getOrDefault(e.getKey(), 0);
            int had = bought.getOrDefault(e.getKey(), 0);
            if (want + had > e.getValue()) {
                throw BizException.of(ErrorCode.PURCHASE_LIMIT_EXCEEDED, Math.max(0, e.getValue() - had));
            }
        }
    }
}
