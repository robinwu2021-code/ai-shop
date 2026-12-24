package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.merchant.StoreStaffPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.trade.dto.OrderVO;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.CourierTaskMapper;
import ai.neargo.shop.trade.mapper.CourierTaskMapper.TaskRow;
import ai.neargo.shop.trade.order.mapper.StatusCasMapper;
import ai.neargo.shop.trade.service.CourierTaskService;
import ai.neargo.shop.trade.service.DeliveryTaskCodes;
import ai.neargo.shop.trade.service.MerchantOrderService;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 每个写入都先锁订单行再动任务：顺序一致才不会互相等，「一单一条进行中」也靠这把锁。 */
@Service
public class CourierTaskServiceImpl implements CourierTaskService {
    private final CourierTaskMapper mapper;
    private final StatusCasMapper locks;
    private final MerchantOrderService orders;
    private final StoreStaffPort staff;
    private final MerchantQueryPort merchants;

    public CourierTaskServiceImpl(CourierTaskMapper mapper, StatusCasMapper locks, MerchantOrderService orders,
            StoreStaffPort staff, MerchantQueryPort merchants) {
        this.mapper = mapper;
        this.locks = locks;
        this.orders = orders;
        this.staff = staff;
        this.merchants = merchants;
    }

    @Override
    public List<Task> tasks(String entity, String store, String actor) {
        requireAssignmentScope(entity, store, actor);
        // SELF on ord_store_order means buyer. CourierTaskMapper scopes by tenant, entity, store and rider.
        var rows = DataScopeContext.executeWithoutScope(() -> mapper.assigned(entity, store, actor));
        var receivers = receivers(entity, store, rows.stream().map(CourierTaskMapper.OwnRow::storeOrderNo).toList());
        return rows.stream().map(row -> new Task(row.storeOrderNo(), OrdSubOrder.FULFILLING, row.status(),
                receivers.get(row.storeOrderNo()))).toList();
    }

    /** 收件人跟着「看订单」的权限走：在订单详情里看得到的人，这里才给 */
    private Map<String, OrderVO.Receiver> receivers(String entity, String store, List<String> numbers) {
        return numbers.isEmpty() || !BizContext.current().can(BizPerms.ORDER_VIEW) ? Map.of()
                : orders.receivers(entity, store, numbers);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, isolation = Isolation.READ_COMMITTED)
    public void start(String entity, String store, String actor, String number) {
        Long id = lockOwnTask(entity, store, actor, number);
        requireOne(DataScopeContext.executeWithoutScope(() -> mapper.start(id, entity, store, actor)));
        orders.startDelivery(entity, store, number, actor);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, isolation = Isolation.READ_COMMITTED)
    public void complete(String entity, String store, String actor, String number) {
        Long id = lockOwnTask(entity, store, actor, number);
        requireOne(DataScopeContext.executeWithoutScope(() -> mapper.finish(id, entity, store, actor)));
        orders.delivered(entity, store, number);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, isolation = Isolation.READ_COMMITTED)
    public StoreTask assign(Scope scope, String number, String courierNo, String replaceTaskNo) {
        // 查人要读商家库，放在锁订单之前，不占着行锁等另一个库
        if (couriers(scope).stream().noneMatch(c -> c.courierNo().equals(courierNo))) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        orders.lockForDelivery(scope.entity(), scope.store(), number);
        return DataScopeContext.executeWithoutScope(() -> {
            TaskRow current = mapper.lockCurrent(scope.entity(), scope.store(), number);
            if (current != null) {
                if (courierNo.equals(courierOf(current))) return view(scope, List.of(current)).getFirst();
                if (!current.taskNo().equals(replaceTaskNo)) throw BizException.of(ErrorCode.CONFLICT);
                requireOne(mapper.cancel(scope.entity(), scope.store(), current.taskNo(), scope.operator()));
            } else if (replaceTaskNo != null) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
            requireOne(mapper.insert(scope.entity(), scope.store(), number, BizKey.next(BizKey.DELIVERY_TASK),
                    courierNo, scope.operator()));
            return view(scope, List.of(mapper.lockCurrent(scope.entity(), scope.store(), number))).getFirst();
        });
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, isolation = Isolation.READ_COMMITTED)
    public void cancel(Scope scope, String number) {
        DataScopeContext.executeWithoutScope(() -> {
            locks.lockOrder(number);
            TaskRow current = mapper.lockCurrent(scope.entity(), scope.store(), number);
            if (current == null) throw BizException.of(ErrorCode.NOT_FOUND);
            requireOne(mapper.cancel(scope.entity(), scope.store(), current.taskNo(), scope.operator()));
            return null;
        });
    }

    @Override
    public PageData<StoreTask> storeTasks(Scope scope, String number, String status, int page, int size) {
        return DataScopeContext.executeWithoutScope(() -> {
            long total = mapper.count(scope.entity(), scope.store(), number, status);
            List<TaskRow> rows = mapper.page(scope.entity(), scope.store(), number, status, size,
                    (page - 1L) * size);
            return PageData.of(view(scope, rows), total, page, size);
        });
    }

    @Override
    public List<Courier> couriers(Scope scope) {
        return staff.staffWith(scope.entity(), scope.store(), BizPerms.DELIVERY_SELF).stream()
                .map(s -> new Courier(s.staffNo(), s.name())).toList();
    }

    /** 店员动任务前的共同检查：锁订单，再锁指给他自己的那条。不是自己的、已收尾的、不存在的单都按没有权限回。 */
    private Long lockOwnTask(String entity, String store, String actor, String number) {
        requireAssignmentScope(entity, store, actor);
        Long id = DataScopeContext.executeWithoutScope(() -> {
            locks.lockOrder(number);
            return mapper.lockAssigned(entity, store, actor, number);
        });
        if (id == null) throw BizException.of(ErrorCode.FORBIDDEN);
        return id;
    }

    private List<StoreTask> view(Scope scope, List<TaskRow> rows) {
        Set<String> people = new HashSet<>();
        rows.forEach(row -> people.add(courierOf(row)));
        Map<String, String> names = merchants.staffDisplayNames(scope.entity(), people);
        var receivers = receivers(scope.entity(), scope.store(), rows.stream().map(TaskRow::storeOrderNo).toList());
        return rows.stream().map(row -> new StoreTask(row.taskNo(), row.storeOrderNo(), courierOf(row),
                names.get(courierOf(row)), row.status(), row.assignedBy(), millis(row.assignedAt()),
                millis(row.deliveredAt()), receivers.get(row.storeOrderNo()))).toList();
    }

    private static String courierOf(TaskRow row) {
        return row.riderRef().substring(DeliveryTaskCodes.RIDER_PREFIX.length());
    }

    private static Long millis(LocalDateTime at) {
        return at == null ? null : at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    private static void requireOne(int updated) {
        if (updated != 1) throw BizException.of(ErrorCode.CONFLICT);
    }

    private static void requireAssignmentScope(String entity, String store, String actor) {
        if (entity == null || entity.isBlank() || store == null || store.isBlank() || actor == null || actor.isBlank()) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
    }
}
