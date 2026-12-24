package ai.neargo.shop.food.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.TableBillVO;
import ai.neargo.shop.food.dto.TableContracts.BatchRef;
import ai.neargo.shop.food.dto.TableContracts.CartRef;
import ai.neargo.shop.food.dto.TableContracts.SettlementRef;
import ai.neargo.shop.food.dto.TableContracts.TableAccessVO;
import ai.neargo.shop.food.dto.TableContracts.TableViewVO;
import ai.neargo.shop.food.entity.FnbCheck;
import ai.neargo.shop.food.entity.FnbCheckCart;
import ai.neargo.shop.food.entity.FnbGuestSession;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.entity.FnbSettlement;
import ai.neargo.shop.food.entity.FnbTable;
import ai.neargo.shop.food.mapper.FoodMappers.CheckCartMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.GuestSessionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableMapper;
import ai.neargo.shop.food.policy.OrderedSummary;
import ai.neargo.shop.food.service.FoodTableViewService;
import ai.neargo.shop.food.service.StoreOperationService;

import ai.neargo.shop.food.service.support.DiningPostpayCheckout;
import ai.neargo.shop.food.service.support.PrepayDiningBatches;
import ai.neargo.shop.food.service.support.TableOccupancyOperations;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 桌面同步（TDD-餐饮点餐事件与旁路 P3）。会话核验交给购物车服务（同一套规则），这里只读、只拼摘要：
 * 顾客收到刷新信号后先拉摘要，比对编号与版本，再决定拉哪张车、哪一批、哪张结帐单的明细。
 */
public class FoodTableViewServiceImpl implements FoodTableViewService {
    private static final String CHECK_PREFIX = "CHECK:";

    private final CheckCartServiceImpl carts;
    private final CheckMapper checks;
    private final TableMapper tables;
    private final GuestSessionMapper sessions;
    private final CheckCartMapper cartRows;
    private final OrderBatchMapper batches;
    private final OrderLineMapper lines;
    private final SettlementMapper settlements;
    private final Clock clock;

    public FoodTableViewServiceImpl(CheckCartServiceImpl carts, CheckMapper checks, TableMapper tables,
            GuestSessionMapper sessions, CheckCartMapper cartRows, OrderBatchMapper batches, OrderLineMapper lines,
            SettlementMapper settlements, Clock clock) {
        this.carts = carts;
        this.checks = checks;
        this.tables = tables;
        this.sessions = sessions;
        this.cartRows = cartRows;
        this.batches = batches;
        this.lines = lines;
        this.settlements = settlements;
        this.clock = clock;
    }

    @Override
    public TableAccessVO customerAccess(CartAccess access) {
        var guest = carts.authenticatedSession(access);
        return new TableAccessVO(guest.getEntityNo(), guest.getStoreNo(), guest.getSessionNo(), guest.getCheckNo(),
                guest.getTableNo());
    }

    @Override
    public TableViewVO customerView(CartAccess access) {
        var guest = carts.authenticatedSession(access);
        // 只在顾客自己来看桌面时续；推送连接定时核对会话走 customerAccess，不能靠它一直续下去
        carts.renew(guest);
        return DataScopeContext.executeWithoutScope(() -> view(guest));
    }

    private Supplier<DiningPostpayCheckout> postpay = () -> null;
    private Supplier<GoodsCatalogQueryPort> goods = () -> null;

    /** 装上后顾客能看整桌帐单；菜名取商品现在的名字，没有商品端口时不带。 */
    public FoodTableViewServiceImpl withBill(Supplier<DiningPostpayCheckout> postpay,
            Supplier<GoodsCatalogQueryPort> goods) {
        this.postpay = postpay;
        this.goods = goods;
        return this;
    }

    @Override
    public TableBillVO customerBill(CartAccess access) {
        var guest = carts.authenticatedSession(access);
        // 没挂预点单：还没开台，或者是先付桌
        if (guest.getCheckNo() == null) throw BizException.of(ErrorCode.NOT_FOUND);
        var checkout = postpay.get();
        if (checkout == null) throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
        return checkout.bill(guest.getEntityNo(), guest.getStoreNo(), guest.getCheckNo(),
                numbers -> titles(guest, numbers));
    }

    private Map<String, String> titles(FnbGuestSession guest, List<String> goodsNos) {
        var catalog = goods.get();
        if (catalog == null || goodsNos.isEmpty()) return Map.of();
        var result = new HashMap<String, String>();
        for (var item : catalog.getGoodsBatch(guest.getEntityNo(), guest.getStoreNo(), goodsNos))
            result.put(item.goodsNo(), item.title());
        return result;
    }

    @Override
    public String checkOfBatch(String entity, String batchNo) {
        if (entity == null || batchNo == null) throw BizException.of(ErrorCode.BAD_REQUEST);
        return DataScopeContext.executeWithoutScope(() -> {
            var batch = batches.selectOne(Wrappers.<FnbOrderBatch>lambdaQuery()
                    .eq(FnbOrderBatch::getEntityNo, entity)
                    .eq(FnbOrderBatch::getBatchNo, batchNo));
            return batch == null ? null : batch.getCheckNo();
        });
    }

    @Override
    public String tableOfBatch(String entity, String batchNo) {
        if (entity == null || batchNo == null) throw BizException.of(ErrorCode.BAD_REQUEST);
        return DataScopeContext.executeWithoutScope(() -> {
            var batch = batches.selectOne(Wrappers.<FnbOrderBatch>lambdaQuery()
                    .eq(FnbOrderBatch::getEntityNo, entity)
                    .eq(FnbOrderBatch::getBatchNo, batchNo));
            return batch == null || batch.getCheckNo() != null ? null : PrepayDiningBatches.tableOf(batch);
        });
    }

    @Override
    public String fulfillmentOfBatch(String entity, String batchNo) {
        if (entity == null || batchNo == null) throw BizException.of(ErrorCode.BAD_REQUEST);
        return DataScopeContext.executeWithoutScope(() -> {
            var batch = batches.selectOne(Wrappers.<FnbOrderBatch>lambdaQuery()
                    .eq(FnbOrderBatch::getEntityNo, entity)
                    .eq(FnbOrderBatch::getBatchNo, batchNo));
            return batch == null ? null : batch.getFulfillment();
        });
    }

    private StoreOperationService policies;

    /** 装上后先付用餐时长按门店设定（{@code StoreTradingOptions.PREPAY_DINING_MINUTES}）；不装或读不到按预设值。 */
    public FoodTableViewServiceImpl withPolicies(StoreOperationService policies) {
        this.policies = policies;
        return this;
    }

    private Supplier<TableOccupancyOperations> occupancies = () -> null;

    /** 装上后以进行中的先付占用为准，没有占用行的旧单仍按批次推算；不装只按批次推算。 */
    public FoodTableViewServiceImpl withOccupancies(Supplier<TableOccupancyOperations> occupancies) {
        this.occupancies = occupancies;
        return this;
    }

    @Override
    public Set<String> prepayDiningTables(String entity, String store) {
        if (entity == null || store == null) throw BizException.of(ErrorCode.BAD_REQUEST);
        var now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        var dining = prepaid();
        var tables = occupancies.get();
        return DataScopeContext.executeWithoutScope(() -> {
            Set<String> result = new HashSet<>();
            if (tables != null) result.addAll(tables.prepayTables(entity, store));
            dining.dining(entity, store).stream().map(PrepayDiningBatches::tableOf)
                    .filter(Objects::nonNull).forEach(result::add);
            // 会话的权限是 JSON 文字（有的库读回来还包一层引号），认得出 TABLE_CART 就算先付桌码会话
            sessions.selectList(Wrappers.<FnbGuestSession>lambdaQuery()
                            .select(FnbGuestSession::getTableNo, FnbGuestSession::getScope)
                            .eq(FnbGuestSession::getEntityNo, entity)
                            .eq(FnbGuestSession::getStoreNo, store)
                            .isNull(FnbGuestSession::getCheckNo)
                            .isNotNull(FnbGuestSession::getTableNo)
                            .isNull(FnbGuestSession::getRevokedAt)
                            .gt(FnbGuestSession::getExpiresAt, now))
                    .stream()
                    .filter(g -> g.getScope() != null && g.getScope().contains("TABLE_CART"))
                    .forEach(g -> result.add(g.getTableNo()));
            return result;
        });
    }

    private TableViewVO view(FnbGuestSession guest) {
        String entity = guest.getEntityNo();
        String checkNo = guest.getCheckNo();
        var table = guest.getTableNo() == null ? null : tables.selectOne(Wrappers.<FnbTable>lambdaQuery()
                .eq(FnbTable::getEntityNo, entity)
                .eq(FnbTable::getStoreNo, guest.getStoreNo())
                .eq(FnbTable::getTableNo, guest.getTableNo()));
        var check = checkNo == null ? null : checks.selectOne(Wrappers.<FnbCheck>lambdaQuery()
                .eq(FnbCheck::getEntityNo, entity)
                .eq(FnbCheck::getStoreNo, guest.getStoreNo())
                .eq(FnbCheck::getCheckNo, checkNo));
        return new TableViewVO(guest.getTableNo(), label(table), checkNo,
                check == null ? null : check.getStatus(), check == null ? null : check.getVersion(),
                sessionCount(guest), carts(guest), batches(guest),
                checkNo == null ? null : settlement(entity, guest.getStoreNo(), checkNo));
    }

    /** 同一张预点单上（没开单时同一张桌上、还没挂单的）还有效的会话。 */
    private int sessionCount(FnbGuestSession guest) {
        var now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        var query = Wrappers.<FnbGuestSession>lambdaQuery()
                .eq(FnbGuestSession::getEntityNo, guest.getEntityNo())
                .eq(FnbGuestSession::getStoreNo, guest.getStoreNo())
                .isNull(FnbGuestSession::getRevokedAt)
                .gt(FnbGuestSession::getExpiresAt, now)
                // 店员替散客送单时建的代客方不是坐在桌边的人
                .notLike(FnbGuestSession::getScope, "STAFF_PARTY");
        if (guest.getCheckNo() != null) query.eq(FnbGuestSession::getCheckNo, guest.getCheckNo());
        else if (guest.getTableNo() != null)
            query.eq(FnbGuestSession::getTableNo, guest.getTableNo()).isNull(FnbGuestSession::getCheckNo);
        else return 1;
        return Math.toIntExact(sessions.selectCount(query));
    }

    /** 和看车的核验一致：共用车要有授权，先付桌的共用车同桌都看得到；其余没挂单的车只有自己的会话看得到。 */
    private List<CartRef> carts(FnbGuestSession guest) {
        var query = Wrappers.<FnbCheckCart>lambdaQuery()
                .eq(FnbCheckCart::getEntityNo, guest.getEntityNo())
                .eq(FnbCheckCart::getStoreNo, guest.getStoreNo())
                .eq(FnbCheckCart::getStatus, "OPEN");
        if (carts.sharesCheckCart(guest))
            query.and(w -> w.eq(FnbCheckCart::getCheckNo, guest.getCheckNo())
                    .or(x -> x.isNull(FnbCheckCart::getCheckNo).eq(FnbCheckCart::getSessionNo, guest.getSessionNo())));
        else if (carts.usesTableCart(guest))
            query.isNull(FnbCheckCart::getCheckNo).and(w -> w.eq(FnbCheckCart::getTableNo, guest.getTableNo())
                    .or(x -> x.isNull(FnbCheckCart::getTableNo)
                            .eq(FnbCheckCart::getSessionNo, guest.getSessionNo())));
        else query.isNull(FnbCheckCart::getCheckNo).eq(FnbCheckCart::getSessionNo, guest.getSessionNo());
        return cartRows.selectList(query.orderByAsc(FnbCheckCart::getId)).stream()
                .map(c -> new CartRef(c.getCartNo(), c.getVersion() == null ? 0 : c.getVersion()))
                .toList();
    }

    private List<BatchRef> batches(FnbGuestSession guest) {
        String entity = guest.getEntityNo();
        var query = Wrappers.<FnbOrderBatch>lambdaQuery().eq(FnbOrderBatch::getEntityNo, entity);
        if (guest.getCheckNo() != null) query.eq(FnbOrderBatch::getCheckNo, guest.getCheckNo());
        else {
            // 先付桌：只列这一桌客人的，离开的客人不算，口径同桌台图；只有看菜单权限的会话看不到
            if (!carts.usesTableCart(guest)) return List.of();
            var dining = prepaid().dining(entity, guest.getStoreNo(), guest.getTableNo());
            if (dining.isEmpty()) return List.of();
            query.in(FnbOrderBatch::getBatchNo, dining.stream().map(FnbOrderBatch::getBatchNo).toList());
        }
        return batches.selectList(query.orderByAsc(FnbOrderBatch::getId)).stream().map(b -> {
            var amount = b.getCheckNo() == null ? OrderedSummary.read(b.getFrozenRequest()) : null;
            return new BatchRef(b.getBatchNo(), b.getStatus(), Math.toIntExact(lines.selectCount(
                    Wrappers.<FnbOrderLine>lambdaQuery()
                            .eq(FnbOrderLine::getEntityNo, entity)
                            .eq(FnbOrderLine::getBatchNo, b.getBatchNo()))),
                    amount == null ? null : amount.quotedAmountMinor(), amount == null ? null : amount.currency());
        }).toList();
    }

    private PrepayDiningBatches prepaid() {
        return new PrepayDiningBatches(batches, policies, clock).withOccupancies(occupancies);
    }

    /** 正在收款或已付清的最近一张；取消了的不给，顾客看到的是「没有在结帐」。 */
    private SettlementRef settlement(String entity, String store, String checkNo) {
        var row = settlements.selectOne(Wrappers.<FnbSettlement>lambdaQuery()
                .eq(FnbSettlement::getEntityNo, entity)
                .eq(FnbSettlement::getStoreNo, store)
                .eq(FnbSettlement::getQuoteRef, CHECK_PREFIX + checkNo)
                .in(FnbSettlement::getStatus, "COLLECTING", "SETTLED")
                .orderByDesc(FnbSettlement::getId)
                .last("LIMIT 1"));
        return row == null ? null : new SettlementRef(row.getSettlementNo(), row.getStatus());
    }

    private static String label(FnbTable table) {
        if (table == null) return null;
        return table.getName() == null || table.getName().isBlank() ? table.getCode() : table.getName();
    }
}
