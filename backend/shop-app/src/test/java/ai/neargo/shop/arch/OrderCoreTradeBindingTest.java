package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.config.TradeSqlMapper;
import ai.neargo.shop.common.config.TradeTableMapper;
import ai.neargo.shop.trade.mapper.HistoricalManualReceiptMapper;
import ai.neargo.shop.trade.mapper.TradeMappers;
import ai.neargo.shop.trade.order.mapper.AfterSaleMapper;
import ai.neargo.shop.trade.order.mapper.AfterSaleSlotMapper;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.OrderPointsRefundBindingMapper;
import ai.neargo.shop.trade.order.mapper.OrderStatusLogMapper;
import ai.neargo.shop.trade.order.mapper.PaymentResolutionMapper;
import ai.neargo.shop.trade.order.mapper.RefundExecutionMapper;
import ai.neargo.shop.trade.order.mapper.RefundLedgerMapper;
import ai.neargo.shop.trade.order.mapper.RefundObligationMapper;
import ai.neargo.shop.trade.order.mapper.StatusCasMapper;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.junit.jupiter.api.Test;

/**
 * 订单核心（订单、子单、订单行、售后、退款义务）的 Mapper 落在交易句柄上（TDD-零售域对齐门店交易库 §2.12 R1）。
 *
 * <p>它们读写的设计表在门店交易库；落在主库时，.81 这类主库为新设计平台库的部署上订单流转、售后、退款全部缺表，
 * 拆库部署上还会和交易事务各自提交。旧表部分（退款执行、积分退款、手工受理等）随 R2–R4 并入设计表。
 */
class OrderCoreTradeBindingTest {

    private static final List<Class<?>> ENTITY_MAPPERS = List.of(AfterSaleMapper.class, OrderItemMapper.class,
            RefundExecutionMapper.class, HistoricalManualReceiptMapper.class, PaymentResolutionMapper.class,
            OrderStatusLogMapper.class, TradeMappers.StatusLogMapper.class);
    private static final List<Class<?>> SQL_MAPPERS = List.of(StatusCasMapper.class, RefundLedgerMapper.class,
            RefundObligationMapper.class, AfterSaleSlotMapper.class, OrderPointsRefundBindingMapper.class);

    @Test
    void order_core_mappers_are_bound_to_the_trade_handle() {
        assertThat(ENTITY_MAPPERS).allSatisfy(m -> assertThat(TradeTableMapper.class).isAssignableFrom(m));
        assertThat(SQL_MAPPERS).allSatisfy(m -> assertThat(TradeSqlMapper.class).isAssignableFrom(m));
    }

    /** 带 {@code @Mapper} 的会被主库的注解扫描收走；实体 Mapper 只靠交易标记扫描，不能再带这个注解 */
    @Test
    void entity_mappers_are_not_also_picked_up_by_the_primary_annotation_scan() {
        assertThat(ENTITY_MAPPERS).allSatisfy(m -> assertThat(m.isAnnotationPresent(Mapper.class)).isFalse());
    }
}
