package ai.neargo.shop.trade.delivery;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.spi.product.GoodsTypes;
import ai.neargo.shop.store.entity.OrdFulfillmentUnit;
import ai.neargo.shop.store.mapper.FulfillmentMappers.FulfillmentUnitMapper;
import ai.neargo.shop.trade.dto.ServiceDeliveryVO;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.StoreOrderIndustryPolicy;
import ai.neargo.shop.trade.order.StoreOrderValues.Admission;
import ai.neargo.shop.trade.order.StoreOrderValues.Caller;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.support.DerivedNumbers;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/**
 * 付清后每一份东西交付了没有（TDD-付清后按商品种类交接 §2.2、§2.3）：待交付单元 {@code ord_fulfillment_unit}
 * 由这里登记和作废；认领以后做到哪一步由 {@code SoldServicePortImpl} 写。
 *
 * <p>按订单现状对齐，不按事件增减：该做多少份就有多少份，重复调用不会多出来。编号由订单行算出，唯一键兜底。
 *
 * <p>登记失败不吞：和付清在同一个事务里，一起回滚。「收了钱却没有待交付记录」没有别的地方补得回来，
 * 而付清可以重试（收银员再按一次、支付通道重推）。
 */
@Component
public class OrderLineDelivery {

    private static final Result NOTHING = new Result(false);
    private static final Set<String> CLOSED = Set.of(OrdSubOrder.CANCELLED, OrdSubOrder.REFUNDED);

    private final OrderItemMapper items;
    private final FulfillmentUnitMapper units;

    public OrderLineDelivery(OrderItemMapper items, FulfillmentUnitMapper units) {
        this.items = items;
        this.units = units;
    }

    /** @param servicePending 有没有还没做完的服务 */
    public record Result(boolean servicePending) {
    }

    /**
     * 让待交付单元与订单现状一致：该做 = 数量 − 已退数量，订单关闭了就是 0；少了补建，多了作废没人动过的。
     *
     * <p>在交易库事务里、锁住这张订单之后调；付清、接单或退款记账之后才调 —— 转状态之前订单还是待付款，
     * 从状态看不出钱收没收齐，由调用方保证。
     */
    public Result sync(OrdSubOrder order) {
        // 行业的单由行业库记交付；退役前的服务执行单另有自己的执行记录（ADR-072）
        if (StoreOrderIndustryPolicy.industry(order.getCaller())
                || OrdSubOrder.SERVICE_EXECUTION.equals(order.getFulfillmentAuthority())) {
            return NOTHING;
        }
        return DataScopeContext.executeWithoutScope(() -> align(order));
    }

    /**
     * 一行服务眼下的样子。
     *
     * @param due    一共要做几份，退掉的不算
     * @param shares 登记过的每一份，按第几份排
     */
    public record ServiceLine(OrdItem item, int due, List<Share> shares) {
        /** 还没人动、可以认领或核销的 */
        public Stream<OrdFulfillmentUnit> open() {
            return shares.stream().filter(s -> s.state() == DeliveryUnitState.PENDING).map(Share::unit);
        }
    }

    /** @param state 眼下算什么，可能和单元上记的不一样，见 {@link #services} */
    public record Share(OrdFulfillmentUnit unit, DeliveryUnitState state) {
    }

    /**
     * 登记过的服务各做到哪一步，按门店订单号分；没登记过的订单（老单、行业的单、含实物的线上单）不在结果里。只读。
     *
     * <p>登记以后订单又变了、单元没跟着改的，按订单现状折算：退掉的份数算 {@code VOIDED}，与 {@link #sync} 会作废的是同几份；
     * 线上单整单核销、确认送达时不写单元，订单已完成就算 {@code DONE}。柜台单付清即已完成，不能这样推。
     */
    public Map<String, List<ServiceLine>> services(Collection<OrdSubOrder> orders) {
        if (orders.isEmpty()) {
            return Map.of();
        }
        return DataScopeContext.executeWithoutScope(() -> {
            Map<String, OrdSubOrder> byNo = orders.stream()
                    .collect(Collectors.toMap(OrdSubOrder::getStoreOrderNo, Function.identity()));
            List<OrdItem> lines = items.selectList(Wrappers.<OrdItem>lambdaQuery()
                    .in(OrdItem::getStoreOrderNo, byNo.keySet()).eq(OrdItem::getCategoryType, GoodsTypes.SERVICE)
                    .isNotNull(OrdItem::getLineNo).orderByAsc(OrdItem::getId));
            if (lines.isEmpty()) {
                return Map.of();
            }
            var registered = units(orders.iterator().next().getTenantNo(), lines);
            return lines.stream().filter(l -> registered.containsKey(l.getLineNo())).collect(Collectors.groupingBy(
                    OrdItem::getStoreOrderNo, Collectors.mapping(l -> now(byNo.get(l.getStoreOrderNo()), l,
                            registered.get(l.getLineNo())), Collectors.toList())));
        });
    }

    /** 订单详情要看的：每行服务共几份、做了几份、各份到哪一步。没登记过的给空列表 */
    public List<ServiceDeliveryVO> progressOf(OrdSubOrder order) {
        return services(List.of(order)).getOrDefault(order.getStoreOrderNo(), List.of()).stream()
                .map(OrderLineDelivery::progress).toList();
    }

    private static ServiceDeliveryVO progress(ServiceLine line) {
        int done = line.shares().stream().filter(s -> s.state() == DeliveryUnitState.DONE)
                .mapToInt(s -> s.unit().getQuantity()).sum();
        return new ServiceDeliveryVO(line.item().getLineNo(), line.item().getSkuNo(), line.item().getTitle(),
                line.item().getSpec(), line.due(), done, line.shares().stream().map(s -> new ServiceDeliveryVO.Unit(
                        s.unit().getUnitNo(), s.unit().getUnitOrdinal(), s.state().name(), s.unit().getWorkOrderNo(),
                        millis(s.unit().getStartedAt()), millis(s.unit().getFinishedAt()))).toList());
    }

    private static Long millis(LocalDateTime at) {
        return at == null ? null : at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    private static ServiceLine now(OrdSubOrder order, OrdItem line, List<OrdFulfillmentUnit> units) {
        int due = due(order, line);
        var surplus = surplus(units, due);
        boolean finished = OrdSubOrder.COMPLETED.equals(order.getStatus())
                && !Admission.STORE_SALE.equals(order.getAdmissionKind());
        return new ServiceLine(line, due, units.stream().sorted(Comparator.comparing(OrdFulfillmentUnit::getUnitOrdinal))
                .map(u -> new Share(u, surplus.contains(u) ? DeliveryUnitState.VOIDED
                        : finished && !state(u).settled() ? DeliveryUnitState.DONE : state(u))).toList());
    }

    private Result align(OrdSubOrder order) {
        List<OrdItem> lines = items.selectList(Wrappers.<OrdItem>lambdaQuery()
                .eq(OrdItem::getStoreOrderNo, order.getStoreOrderNo()).orderByAsc(OrdItem::getId));
        boolean counter = Admission.STORE_SALE.equals(order.getAdmissionKind());
        // 线上与渠道的实物走发货、自提那一套；一张单里只要有实物就整单不登记（步骤 8 再做）
        if (!counter && lines.stream().anyMatch(OrderLineDelivery::goods)) {
            return NOTHING;
        }
        List<OrdItem> tracked = lines.stream().filter(l -> goods(l) || service(l)).toList();
        if (tracked.isEmpty()) {
            return NOTHING;
        }
        tracked.forEach(line -> number(items, order, line));
        var existing = units(order.getTenantNo(), tracked);
        boolean pending = false;
        for (OrdItem line : tracked) {
            var left = align(order, line, due(order, line), existing.getOrDefault(line.getLineNo(), List.of()));
            pending |= service(line) && left.stream().anyMatch(u -> !state(u).settled());
        }
        return new Result(pending);
    }

    /** 表上没有按订单号的索引，按行号找，走唯一键；行业单的交付进度也在这张表，不归这里管 */
    private Map<String, List<OrdFulfillmentUnit>> units(String tenantNo, List<OrdItem> lines) {
        return units.selectList(Wrappers.<OrdFulfillmentUnit>lambdaQuery().eq(OrdFulfillmentUnit::getTenantNo, tenantNo)
                        .in(OrdFulfillmentUnit::getSourceLineNo, lines.stream().map(OrdItem::getLineNo).toList()))
                .stream().filter(u -> !IndustryLineProgress.SOURCE_KIND.equals(u.getSourceKind()))
                .collect(Collectors.groupingBy(OrdFulfillmentUnit::getSourceLineNo));
    }

    /** 这一行该做几份 */
    private static int due(OrdSubOrder order, OrdItem line) {
        return CLOSED.contains(order.getStatus()) ? 0
                : line.getQty() - Objects.requireNonNullElse(line.getRefundedQty(), 0);
    }

    private static int live(List<OrdFulfillmentUnit> units) {
        return units.stream().filter(u -> state(u) != DeliveryUnitState.VOIDED).mapToInt(OrdFulfillmentUnit::getQuantity).sum();
    }

    /** 比该做的多出来的几份：从最后一份往前数，只算没人动过的 */
    private static List<OrdFulfillmentUnit> surplus(List<OrdFulfillmentUnit> units, int due) {
        int live = live(units);
        var extra = new ArrayList<OrdFulfillmentUnit>();
        for (var unit : units.stream().sorted(Comparator.comparing(OrdFulfillmentUnit::getUnitOrdinal).reversed())
                .filter(u -> state(u) == DeliveryUnitState.PENDING).toList()) {
            if (live - unit.getQuantity() < due) {
                break;
            }
            live -= unit.getQuantity();
            extra.add(unit);
        }
        return extra;
    }

    /** 对齐一行，返回对齐以后这一行的单元 */
    private List<OrdFulfillmentUnit> align(OrdSubOrder order, OrdItem line, int due, List<OrdFulfillmentUnit> existing) {
        var now = new ArrayList<>(existing);
        int live = live(existing);
        int next = existing.stream().mapToInt(OrdFulfillmentUnit::getUnitOrdinal).max().orElse(0) + 1;
        if (goods(line)) {
            // 柜台的货当场拿走，一行一条
            if (live < due) {
                now.add(add(order, line, next, due - live, DeliveryUnitState.DONE));
            }
            return now;
        }
        for (; live < due; live++) {
            // 一份一条，才能分次核销、分给不同的工单
            now.add(add(order, line, next++, 1, DeliveryUnitState.PENDING));
        }
        surplus(existing, due).forEach(this::cancel);
        return now;
    }

    /** 老写法建的行没有行号；单元按行号找，先补上 */
    static void number(OrderItemMapper items, OrdSubOrder order, OrdItem line) {
        if (line.getLineNo() != null) {
            return;
        }
        String lineNo = DerivedNumbers.line(order.getStoreOrderNo(), String.valueOf(line.getId()));
        items.update(null, Wrappers.<OrdItem>lambdaUpdate().eq(OrdItem::getId, line.getId())
                .set(OrdItem::getLineNo, lineNo));
        line.setLineNo(lineNo);
    }

    private OrdFulfillmentUnit add(OrdSubOrder order, OrdItem line, int ordinal, int quantity, DeliveryUnitState state) {
        var unit = new OrdFulfillmentUnit();
        unit.setTenantNo(order.getTenantNo());
        unit.setUnitNo(DerivedNumbers.deliveryUnit(line.getLineNo(), ordinal));
        unit.setEntityNo(order.getEntityNo());
        unit.setStoreNo(order.getStoreNo());
        // 老订单没写来源；任务号的唯一键含来源，空着就拦不住重复
        unit.setCaller(Objects.requireNonNullElse(order.getCaller(), Caller.RETAIL));
        unit.setPayGroupNo(order.getPayGroupNo());
        unit.setStoreOrderNo(order.getStoreOrderNo());
        unit.setSourceLineNo(line.getLineNo());
        unit.setOrderItemId(line.getId());
        unit.setUnitOrdinal(ordinal);
        unit.setOrderedUnits(goods(line) ? 1 : line.getQty());
        unit.setQuantity(quantity);
        unit.setSourceKind("STORE_ORDER");
        unit.setSkuNo(line.getSkuNo());
        unit.setState(state.name());
        if (state == DeliveryUnitState.DONE) {
            unit.setDoneQty(BigDecimal.valueOf(quantity));
            unit.setFinishedAt(LocalDateTime.now());
        }
        units.insert(unit);
        return unit;
    }

    private void cancel(OrdFulfillmentUnit unit) {
        units.update(null, Wrappers.<OrdFulfillmentUnit>lambdaUpdate().eq(OrdFulfillmentUnit::getId, unit.getId())
                .set(OrdFulfillmentUnit::getState, DeliveryUnitState.VOIDED.name())
                .setSql("voided_qty = quantity").setSql("version = version + 1"));
        unit.setState(DeliveryUnitState.VOIDED.name());
    }

    private static DeliveryUnitState state(OrdFulfillmentUnit unit) {
        return DeliveryUnitState.valueOf(unit.getState());
    }

    private static boolean service(OrdItem line) {
        return GoodsTypes.SERVICE.equals(line.getCategoryType());
    }

    /** 实物，含自行录入、没有种类的行；老订单里不认得的种类也当面拿走，按实物算 */
    private static boolean goods(OrdItem line) {
        return !service(line) && !GoodsTypes.CARD.equals(line.getCategoryType())
                && !GoodsTypes.VIRTUAL.equals(line.getCategoryType());
    }
}
