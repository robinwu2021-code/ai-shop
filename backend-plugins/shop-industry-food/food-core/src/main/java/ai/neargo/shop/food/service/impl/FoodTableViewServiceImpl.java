package ai.neargo.shop.food.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.GetPolicyQuery;
import ai.neargo.shop.food.dto.StoreTradingOptions;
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
import ai.neargo.shop.food.service.FoodTableViewService;
import ai.neargo.shop.food.service.StoreOperationService;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import tools.jackson.databind.json.JsonMapper;

/**
 * 桌面同步（TDD-餐饮点餐事件与旁路 P3）。会话核验交给购物车服务（同一套规则），这里只读、只拼摘要：
 * 顾客收到刷新信号后先拉摘要，比对编号与版本，再决定拉哪张车、哪一批、哪张结帐单的明细。
 */
public class FoodTableViewServiceImpl implements FoodTableViewService {
    private static final String CHECK_PREFIX = "CHECK:";

    private static final JsonMapper JSON = JsonMapper.builder().build();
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
            return batch == null || batch.getCheckNo() != null ? null : frozenTable(batch.getFrozenRequest());
        });
    }

    private StoreOperationService policies;

    /** 装上后先付用餐时长按门店设定（{@link StoreTradingOptions#PREPAY_DINING_MINUTES}）；不装或读不到按预设值。 */
    public FoodTableViewServiceImpl withPolicies(StoreOperationService policies) {
        this.policies = policies;
        return this;
    }

    private Duration prepayDiningWindow(String entity, String store) {
        List<String> capabilities = null;
        if (policies != null) {
            try {
                capabilities = policies.getPolicy(entity, store, new GetPolicyQuery(null)).capabilities();
            } catch (RuntimeException missingOrInvalid) {
                // 门店没有设定或设定坏了：桌台图照样出，用预设时长
            }
        }
        return Duration.ofMinutes(StoreTradingOptions.prepayDiningMinutes(capabilities));
    }

    @Override
    public Set<String> prepayDiningTables(String entity, String store) {
        if (entity == null || store == null) throw BizException.of(ErrorCode.BAD_REQUEST);
        var now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        var window = prepayDiningWindow(entity, store);
        return DataScopeContext.executeWithoutScope(() -> {
            Set<String> result = new HashSet<>();
            batches.selectList(Wrappers.<FnbOrderBatch>lambdaQuery()
                            .select(FnbOrderBatch::getFrozenRequest)
                            .eq(FnbOrderBatch::getEntityNo, entity)
                            .eq(FnbOrderBatch::getStoreNo, store)
                            .eq(FnbOrderBatch::getPayMode, "PREPAY")
                            .eq(FnbOrderBatch::getFulfillment, "DINE_IN")
                            .isNull(FnbOrderBatch::getCheckNo)
                            .and(w -> w.eq(FnbOrderBatch::getStatus, "BOUND")
                                    .or(x -> x.eq(FnbOrderBatch::getStatus, "ACCEPTED")
                                            .ge(FnbOrderBatch::getAcceptedAt, now.minus(window)))))
                    .forEach(b -> {
                        var table = frozenTable(b.getFrozenRequest());
                        if (table != null) result.add(table);
                    });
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

    private static String frozenTable(String frozen) {
        if (frozen == null) return null;
        var node = JSON.readTree(frozen).get("tableNo");
        return node == null || node.isNull() || node.asString().isBlank() ? null : node.asString();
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
                sessionCount(guest), carts(guest), checkNo == null ? List.of() : batches(entity, checkNo),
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

    /** 和看车的核验一致：共用车要有授权；没挂单的车只有自己的会话看得到。 */
    private List<CartRef> carts(FnbGuestSession guest) {
        var query = Wrappers.<FnbCheckCart>lambdaQuery()
                .eq(FnbCheckCart::getEntityNo, guest.getEntityNo())
                .eq(FnbCheckCart::getStoreNo, guest.getStoreNo())
                .eq(FnbCheckCart::getStatus, "OPEN");
        if (carts.sharesCheckCart(guest))
            query.and(w -> w.eq(FnbCheckCart::getCheckNo, guest.getCheckNo())
                    .or(x -> x.isNull(FnbCheckCart::getCheckNo).eq(FnbCheckCart::getSessionNo, guest.getSessionNo())));
        else query.isNull(FnbCheckCart::getCheckNo).eq(FnbCheckCart::getSessionNo, guest.getSessionNo());
        return cartRows.selectList(query.orderByAsc(FnbCheckCart::getId)).stream()
                .map(c -> new CartRef(c.getCartNo(), c.getVersion() == null ? 0 : c.getVersion()))
                .toList();
    }

    private List<BatchRef> batches(String entity, String checkNo) {
        return batches.selectList(Wrappers.<FnbOrderBatch>lambdaQuery()
                        .eq(FnbOrderBatch::getEntityNo, entity)
                        .eq(FnbOrderBatch::getCheckNo, checkNo)
                        .orderByAsc(FnbOrderBatch::getId))
                .stream()
                .map(b -> new BatchRef(b.getBatchNo(), b.getStatus(), Math.toIntExact(lines.selectCount(
                        Wrappers.<FnbOrderLine>lambdaQuery()
                                .eq(FnbOrderLine::getEntityNo, entity)
                                .eq(FnbOrderLine::getBatchNo, b.getBatchNo())))))
                .toList();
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
