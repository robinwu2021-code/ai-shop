package ai.neargo.shop.trade.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageBounds;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.trade.SoldServicePort;
import ai.neargo.shop.store.entity.OrdFulfillmentUnit;
import ai.neargo.shop.store.mapper.FulfillmentMappers.FulfillmentUnitMapper;
import ai.neargo.shop.trade.delivery.DeliveryUnitState;
import ai.neargo.shop.trade.delivery.OrderLineDelivery;
import ai.neargo.shop.trade.delivery.OrderLineDelivery.ServiceLine;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.StoreOrderValues.Caller;
import ai.neargo.shop.trade.order.mapper.StatusCasMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 行业认领零售卖出的服务（TDD-付清后按商品种类交接 §3.4）。只改待交付单元自己的状态，不改订单。
 *
 * <p>可不可以认领看 {@link OrderLineDelivery#services}：退款、整单核销不一定回写单元，不能只看单元上的状态。
 */
@Component
public class SoldServicePortImpl implements SoldServicePort {

    private static final String TENANT = "MAIN";
    private static final int MAX_PAGE = 100;

    private final StoreOrderMapper orders;
    private final FulfillmentUnitMapper units;
    private final StatusCasMapper locks;
    private final OrderLineDelivery deliveries;

    public SoldServicePortImpl(StoreOrderMapper orders, FulfillmentUnitMapper units, StatusCasMapper locks,
                               OrderLineDelivery deliveries) {
        this.orders = orders;
        this.units = units;
        this.locks = locks;
        this.deliveries = deliveries;
    }

    @Override
    public Page list(String entityNo, String storeNo, String cursor, int size) {
        int limit = PageBounds.size(size, MAX_PAGE);
        return DataScopeContext.executeWithoutScope(() -> {
            // 按订单翻页，不按份：一张单的几份不会被拆到两页
            var heads = units.selectList(new QueryWrapper<OrdFulfillmentUnit>()
                    .select("store_order_no", "MAX(id) AS id")
                    .eq("tenant_no", TENANT).eq("entity_no", entityNo).eq("store_no", storeNo)
                    .eq("state", DeliveryUnitState.PENDING.name())
                    .groupBy("store_order_no")
                    .having(cursor != null, "MAX(id) < {0}", cursor == null ? null : Long.valueOf(cursor))
                    .last("ORDER BY MAX(id) DESC LIMIT " + (limit + 1)));
            boolean more = heads.size() > limit;
            var page = more ? heads.subList(0, limit) : heads;
            if (page.isEmpty()) {
                return new Page(List.of(), null);
            }
            var nos = page.stream().map(OrdFulfillmentUnit::getStoreOrderNo).toList();
            Map<String, OrdSubOrder> found = orders.selectList(Wrappers.<OrdSubOrder>lambdaQuery()
                            .in(OrdSubOrder::getStoreOrderNo, nos)).stream()
                    .collect(Collectors.toMap(OrdSubOrder::getStoreOrderNo, Function.identity()));
            return new Page(sold(nos.stream().map(found::get).filter(Objects::nonNull).toList()),
                    more ? String.valueOf(page.getLast().getId()) : null);
        });
    }

    @Override
    public Optional<SoldOrder> find(String entityNo, String storeNo, String verifyCode) {
        return DataScopeContext.executeWithoutScope(() -> sold(orders.selectList(Wrappers.<OrdSubOrder>lambdaQuery()
                .eq(OrdSubOrder::getTenantNo, TENANT).eq(OrdSubOrder::getEntityNo, entityNo)
                .eq(OrdSubOrder::getStoreNo, storeNo).eq(OrdSubOrder::getVerifyCode, verifyCode))).stream().findFirst());
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public Claimed claim(ClaimCommand c) {
        return DataScopeContext.executeWithoutScope(() -> {
            // 锁订单行：同一张单的认领、退款、核销在这里排队
            OrdSubOrder order = locks.lockOrder(c.storeOrderNo());
            if (order == null || !c.entityNo().equals(order.getEntityNo()) || !c.storeNo().equals(order.getStoreNo())) {
                throw BizException.of(ErrorCode.NOT_FOUND);
            }
            var lines = deliveries.services(List.of(order)).getOrDefault(order.getStoreOrderNo(), List.of());
            var mine = ofTask(c.entityNo(), c.taskNo());
            if (mine != null) {
                return lines.stream().filter(l -> l.item().getLineNo().equals(c.lineNo())
                                && c.lineNo().equals(mine.getSourceLineNo())).findFirst()
                        .map(l -> claimed(mine, l.item())).orElseThrow(() -> BizException.of(ErrorCode.CONFLICT));
            }
            if (locks.openAfterSaleNo(order.getStoreOrderNo()) != null) {
                throw BizException.of(ErrorCode.ORDER_STATE_ILLEGAL);
            }
            var line = lines.stream().filter(l -> l.item().getLineNo().equals(c.lineNo())).findFirst()
                    .orElseThrow(() -> BizException.of(ErrorCode.ORDER_STATE_ILLEGAL));
            var unit = line.open().findFirst().orElseThrow(() -> BizException.of(ErrorCode.ORDER_STATE_ILLEGAL));
            if (occupy(unit, c) == 0) {
                throw BizException.of(ErrorCode.ORDER_STATE_ILLEGAL);
            }
            return claimed(unit, line.item());
        });
    }

    private int occupy(OrdFulfillmentUnit unit, ClaimCommand c) {
        try {
            return units.update(null, change().eq(OrdFulfillmentUnit::getId, unit.getId())
                    .eq(OrdFulfillmentUnit::getState, DeliveryUnitState.PENDING.name())
                    .set(OrdFulfillmentUnit::getState, DeliveryUnitState.DOING.name())
                    .set(OrdFulfillmentUnit::getTaskNo, c.taskNo())
                    .set(OrdFulfillmentUnit::getWorkOrderNo, c.workOrderNo()));
        } catch (DuplicateKeyException e) {
            // 同一个任务号同时认领了另一张订单，唯一键 uk_seu_task 只让一边成功
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public void start(String entityNo, String taskNo) {
        DataScopeContext.executeWithoutScope(() -> {
            int changed = units.update(null, doing(entityNo, taskNo).isNull(OrdFulfillmentUnit::getStartedAt)
                    .set(OrdFulfillmentUnit::getStartedAt, LocalDateTime.now()));
            if (changed == 0) {
                requireTask(entityNo, taskNo);
            }
            return changed;
        });
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public void complete(String entityNo, String taskNo) {
        DataScopeContext.executeWithoutScope(() -> {
            int changed = units.update(null, doing(entityNo, taskNo)
                    .set(OrdFulfillmentUnit::getState, DeliveryUnitState.DONE.name())
                    .set(OrdFulfillmentUnit::getFinishedAt, LocalDateTime.now()).setSql("done_qty = quantity"));
            if (changed == 0) {
                requireTask(entityNo, taskNo);
            }
            return changed;
        });
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public void release(String entityNo, String taskNo) {
        DataScopeContext.executeWithoutScope(() -> {
            int changed = units.update(null, doing(entityNo, taskNo)
                    .set(OrdFulfillmentUnit::getState, DeliveryUnitState.PENDING.name())
                    .set(OrdFulfillmentUnit::getTaskNo, null).set(OrdFulfillmentUnit::getWorkOrderNo, null)
                    .set(OrdFulfillmentUnit::getStartedAt, null));
            // 任务号还在，说明这一份已经做完；不在就是放回过了
            if (changed == 0 && ofTask(entityNo, taskNo) != null) {
                throw BizException.of(ErrorCode.ORDER_STATE_ILLEGAL);
            }
            return changed;
        });
    }

    private static LambdaUpdateWrapper<OrdFulfillmentUnit> change() {
        return Wrappers.<OrdFulfillmentUnit>lambdaUpdate().setSql("version = version + 1");
    }

    private static LambdaUpdateWrapper<OrdFulfillmentUnit> doing(String entityNo, String taskNo) {
        return change().eq(OrdFulfillmentUnit::getTenantNo, TENANT).eq(OrdFulfillmentUnit::getEntityNo, entityNo)
                .eq(OrdFulfillmentUnit::getCaller, Caller.RETAIL).eq(OrdFulfillmentUnit::getTaskNo, taskNo)
                .eq(OrdFulfillmentUnit::getState, DeliveryUnitState.DOING.name());
    }

    private OrdFulfillmentUnit ofTask(String entityNo, String taskNo) {
        return units.selectOne(Wrappers.<OrdFulfillmentUnit>lambdaQuery()
                .eq(OrdFulfillmentUnit::getTenantNo, TENANT).eq(OrdFulfillmentUnit::getEntityNo, entityNo)
                .eq(OrdFulfillmentUnit::getCaller, Caller.RETAIL).eq(OrdFulfillmentUnit::getTaskNo, taskNo));
    }

    private void requireTask(String entityNo, String taskNo) {
        if (ofTask(entityNo, taskNo) == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
    }

    private List<SoldOrder> sold(List<OrdSubOrder> found) {
        var services = deliveries.services(found);
        return found.stream().map(o -> new SoldOrder(o.getStoreOrderNo(), o.getUserNo(),
                        o.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                        services.getOrDefault(o.getStoreOrderNo(), List.of()).stream()
                                .filter(l -> l.open().findAny().isPresent()).map(SoldServicePortImpl::line).toList()))
                .filter(o -> !o.lines().isEmpty()).toList();
    }

    private static SoldLine line(ServiceLine l) {
        OrdItem i = l.item();
        return new SoldLine(i.getLineNo(), i.getGoodsNo(), i.getSkuNo(), i.getTitle(), i.getSpec(), l.due(),
                l.open().mapToInt(OrdFulfillmentUnit::getQuantity).sum());
    }

    private static Claimed claimed(OrdFulfillmentUnit unit, OrdItem item) {
        return new Claimed(unit.getUnitNo(), unit.getStoreOrderNo(), unit.getSourceLineNo(), unit.getUnitOrdinal(),
                item.getSkuNo(), item.getTitle());
    }
}
