package ai.neargo.shop.merchant.chain.impl;

import ai.neargo.shop.common.time.BusinessCalendar;
import static ai.neargo.shop.merchant.brand.ManagementRepository.bool;
import static ai.neargo.shop.merchant.brand.ManagementRepository.num;
import static ai.neargo.shop.merchant.brand.ManagementRepository.str;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.brand.ManagementModels.Actor;
import ai.neargo.shop.merchant.brand.ManagementRepository;
import ai.neargo.shop.merchant.chain.ChainPeerService;
import ai.neargo.shop.merchant.chain.ChainScopeResolver;
import ai.neargo.shop.spi.org.StoreChainPort;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.trade.TradeStatsPort;
import ai.neargo.shop.spi.user.StoreState;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * 连锁门店侧（n_base 四域 WP5）。
 *
 * <p>成员、门店状态、连锁与品牌是商户域自己的表，经 {@link ManagementRepository} 读（与连锁命令同一个平台库句柄）；
 * 他店的今日成交与库存属于交易、商品域，只经 {@link TradeStatsPort}、{@link GoodsQueryPort} 取。
 */
@Service
public class ChainPeerServiceImpl implements ChainPeerService {

    /** 偏低库存的线：可售量 ≤ 它。与进销存问答的默认阈值（{@code shop.ai.low-stock-threshold}）一致 */
    public static final int LOW_STOCK_THRESHOLD = 10;

    private final ManagementRepository db;
    private final ChainScopeResolver resolver;
    private final TradeStatsPort trade;
    private final GoodsQueryPort goods;

    public ChainPeerServiceImpl(ManagementRepository db, ChainScopeResolver resolver, TradeStatsPort trade, GoodsQueryPort goods) {
        this.db = db;
        this.resolver = resolver;
        this.trade = trade;
        this.goods = goods;
    }

    /** 当前门店所在连锁与它的在用成员；当前门店不在连锁 → 70120 */
    private Scope scope(Actor a, String storeNo) {
        String chainNo = resolver.chain(a, null, storeNo);
        var chain = db.one("SELECT * FROM mch_chain WHERE tenant_no=? AND chain_no=? AND deleted=0", a.tenantNo(), chainNo);
        var members = new LinkedHashMap<String, Member>();
        for (var row : db.rows("SELECT s.store_no,s.name,s.entity_no,s.status,s.business_state,s.pause_reason,s.offline_violation_no,"
                + "s.plan_suspended,s.accepting_orders,e.management_no AS entity_management_no"
                + " FROM mch_chain_store b JOIN mch_store s ON s.tenant_no=b.tenant_no AND s.store_no=b.store_no AND s.deleted=0"
                + " LEFT JOIN mch_entity e ON e.tenant_no=s.tenant_no AND e.entity_no=s.entity_no AND e.deleted=0"
                + " WHERE b.tenant_no=? AND b.chain_no=? AND b.status='ACTIVE' AND b.deleted=0 ORDER BY s.store_no LIMIT 1000",
                a.tenantNo(), chainNo)) {
            var fact = new StoreChainPort.Chain(chainNo, str(chain, "brand_no"), str(chain, "management_no"), str(chain, "entity_no"),
                    str(row, "entity_no"), str(row, "entity_management_no"), num(chain, "scope_revision"));
            var state = StoreState.of(str(row, "status"), str(row, "business_state"), str(row, "pause_reason"),
                    str(row, "offline_violation_no"), bool(row, "plan_suspended"),
                    row.get("accepting_orders") == null ? null : bool(row, "accepting_orders"));
            members.put(str(row, "store_no"), new Member(str(row, "store_no"), str(row, "name"), str(row, "entity_no"), fact, state));
        }
        var self = members.get(storeNo);
        if (self == null) {
            throw BizException.of(ErrorCode.CHAIN_NOT_FOUND_FOR_STORE);
        }
        return new Scope(chain, self, members);
    }

    private record Member(String storeNo, String name, String entityNo, StoreChainPort.Chain fact, StoreState state) {
    }

    private record Scope(Map<String, Object> chain, Member self, Map<String, Member> members) {

        Member peer(String storeNo) {
            var peer = members.get(storeNo);
            if (peer == null) {
                throw BizException.of(ErrorCode.CHAIN_PEER_NOT_IN_CHAIN);
            }
            return peer;
        }

        /** 营业额只在直营店之间互看：加盟店是别人的生意 */
        boolean seesSales(Member peer) {
            return self.fact().direct() && peer.fact().direct();
        }
    }

    private Map<String, StoreTotal> today(List<String> storeNos) {
        return trade.storeTotalsOf(BusinessCalendar.current().today(), storeNos).stream()
                .collect(Collectors.toMap(TradeStatsPort.StoreTotal::storeNo, t -> new StoreTotal(t.gmv(), t.orderCount()), (x, y) -> x));
    }

    private record StoreTotal(long gmv, long orders) {
    }

    private static Map<String, Object> card(Member m) {
        var item = new LinkedHashMap<String, Object>();
        item.put("storeNo", m.storeNo());
        item.put("name", m.name());
        item.put("ownership", m.fact().ownership().name());
        item.put("state", state(m.state()));
        return item;
    }

    private static Map<String, Object> state(StoreState s) {
        var state = new LinkedHashMap<String, Object>();
        state.put("lifecycle", s.lifecycle());
        state.put("businessState", s.businessState());
        state.put("pauseReason", s.pauseReason());
        state.put("offline", s.offline());
        state.put("planSuspended", s.planSuspended());
        state.put("acceptingOrders", s.acceptingOrders());
        return state;
    }

    @Override
    public Map<String, Object> overview(Actor a, String storeNo) {
        var scope = scope(a, storeNo);
        var chain = scope.chain();
        var brand = db.one("SELECT brand_no,name,logo FROM mch_brand WHERE tenant_no=? AND brand_no=? AND deleted=0",
                a.tenantNo(), str(chain, "brand_no"));
        var brandRef = new LinkedHashMap<String, Object>();
        brandRef.put("brandNo", str(chain, "brand_no"));
        brandRef.put("name", str(brand, "name"));
        brandRef.put("logo", str(brand, "logo"));
        var ref = new LinkedHashMap<String, Object>();
        ref.put("chainNo", str(chain, "chain_no"));
        ref.put("name", str(chain, "name"));
        ref.put("brand", brandRef);
        ref.put("chainEntityNo", str(chain, "entity_no"));
        ref.put("ownership", scope.self().fact().ownership().name());
        ref.put("clearingRequired", scope.self().fact().clearingRequired());

        var others = scope.members().values().stream().filter(m -> !m.storeNo().equals(storeNo)).toList();
        var visible = others.stream().filter(scope::seesSales).map(Member::storeNo).toList();
        var totals = visible.isEmpty() ? Map.<String, StoreTotal>of() : today(visible);
        var peers = new ArrayList<Map<String, Object>>();
        for (var m : others) {
            var item = card(m);
            if (visible.contains(m.storeNo())) {
                item.put("todaySales", totals.getOrDefault(m.storeNo(), new StoreTotal(0, 0)).gmv());
            }
            peers.add(item);
        }
        var result = new LinkedHashMap<String, Object>();
        result.put("chain", ref);
        result.put("peers", peers);
        return result;
    }

    @Override
    public Map<String, Object> peer(Actor a, String storeNo, String peerStoreNo) {
        var scope = scope(a, storeNo);
        var peer = scope.peer(peerStoreNo);
        var result = card(peer);
        if (scope.seesSales(peer)) {
            var total = today(List.of(peer.storeNo())).getOrDefault(peer.storeNo(), new StoreTotal(0, 0));
            result.put("todaySales", total.gmv());
            result.put("todayOrders", total.orders());
        }
        result.put("lowStockCount", goods.lowStockCount(peer.entityNo(), peer.storeNo(), LOW_STOCK_THRESHOLD));
        return result;
    }

    @Override
    public List<Map<String, Object>> peerStock(Actor a, String storeNo, PeerStockQuery q) {
        var peer = scope(a, storeNo).peer(q.storeNo());
        var codes = q.codes().stream().distinct().toList();
        Map<String, GoodsQueryPort.SkuSnapshot> found = goods.snapshot(codes, Map.of(peer.entityNo(), peer.storeNo()));
        var bySku = found.values().stream().filter(s -> Objects.equals(peer.entityNo(), s.merchantNo()))
                .collect(Collectors.toMap(GoodsQueryPort.SkuSnapshot::skuNo, Function.identity(), (x, y) -> x));
        var result = new ArrayList<Map<String, Object>>();
        for (String code : codes) {
            var sku = bySku.get(code);
            if (sku == null) {
                continue;
            }
            var item = new LinkedHashMap<String, Object>();
            item.put("code", code);
            item.put("goodsNo", sku.goodsNo());
            item.put("title", sku.title());
            item.put("spec", sku.spec());
            item.put("available", sku.available());
            item.put("onSale", sku.onSale());
            result.add(item);
        }
        return result;
    }
}
