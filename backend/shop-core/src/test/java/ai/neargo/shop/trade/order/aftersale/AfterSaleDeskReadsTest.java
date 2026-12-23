package ai.neargo.shop.trade.order.aftersale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.numbering.CoreMarketingDocumentNumbers;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.spi.platform.PlatformSwitchPort;
import ai.neargo.shop.trade.dto.AfterSaleVO;
import ai.neargo.shop.trade.entity.OrdAfterSale;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.mapper.AfterSaleMapper;
import ai.neargo.shop.trade.order.mapper.AfterSaleRefundMapper;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.refund.model.RefundLine;
import ai.neargo.shop.trade.order.refund.port.AfterSaleLineStore;
import ai.neargo.shop.trade.order.refund.service.BasicRefundExecutionService;
import ai.neargo.shop.trade.order.refund.service.RefundableQuery;
import ai.neargo.shop.trade.service.AfterSaleRuleService;
import ai.neargo.shop.trade.service.AfterSaleRuleService.AfterSaleRuleVO;
import ai.neargo.shop.trade.service.impl.AfterSaleServiceImpl;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

/** 店员从订单看售后、看待办（TDD-Pocket只读数据补充 AC2、AC3） */
class AfterSaleDeskReadsTest {

    private final Map<Class<?>, Object> parts = new HashMap<>();
    private final OrdSubOrder order = new OrdSubOrder();
    private final OrdAfterSale afterSale = new OrdAfterSale();
    private final OrdItem tea = item(7, 2);
    private final OrdItem cup = item(8, 1);
    private final AfterSaleLineStore lines = mock(AfterSaleLineStore.class);
    private AfterSaleServiceImpl service;

    @BeforeEach
    void setUp() {
        order.setStoreOrderNo("SO1");
        order.setPayGroupNo("PG1");
        order.setEntityNo("E1");
        order.setStoreNo("S1");
        order.setStatus(OrdSubOrder.WAIT_FULFILL);
        afterSale.setAfterSaleNo("AS1");
        afterSale.setStoreOrderNo("SO1");
        afterSale.setType(OrdAfterSale.REFUND_ONLY);
        afterSale.setStatus(OrdAfterSale.APPLIED);
        parts.put(ObjectMapper.class, new ObjectMapper());
        when(part(StoreOrderMapper.class).selectOne(any())).thenReturn(order);
        when(part(StoreOrderMapper.class).selectList(any())).thenReturn(List.of(order));
        when(part(AfterSaleMapper.class).selectOne(any())).thenReturn(afterSale);
        when(part(OrderItemMapper.class).selectList(any())).thenReturn(List.of(tea, cup));
        when(part(CouponPort.class).usedTitleOf("PG1")).thenReturn("满百减十");
        when(part(AfterSaleRuleService.class).get()).thenReturn(
                new AfterSaleRuleVO(true, 0, 0, List.of(), 24, 7, 48, 3, null, null));
        when(part(PlatformSwitchPort.class).bool(eq("refund.return-coupon"), anyBoolean())).thenReturn(true);
        service = build();
        service.setCouponPort(part(CouponPort.class));
        service.setAfterSaleLines(lines);
        service.setDocumentNumbers(mock(CoreMarketingDocumentNumbers.class, call -> switch (call.getMethod().getName()) {
            case "load", "loadOne" -> call.getArgument(3);
            default -> null;
        }));
        service.setBasicRefundExecution(mock(BasicRefundExecutionService.class), mock(RefundableQuery.class));
        service.setStoreRefunds(mock(AfterSaleStoreRefunds.class, call -> null), null);
    }

    @ParameterizedTest
    @ValueSource(strings = {OrdAfterSale.APPLIED, OrdAfterSale.WAIT_RETURN, OrdAfterSale.RETURNING,
            OrdAfterSale.WAIT_RECEIPT, OrdAfterSale.REFUNDING})
    void theOrdersAfterSaleSaysWhichCouponComesBack(String status) {
        afterSale.setStatus(status);
        assertThat(impact().couponTitle()).isEqualTo("满百减十");
    }

    /** 按商品退一部分，订单不会变成已退款，券不退 */
    @Test
    void refundingSomeOfTheGoodsKeepsTheCoupon() {
        when(lines.lines("AS1")).thenReturn(List.of(new RefundLine(7, 2, 200)));
        assertThat(impact()).isNull();
    }

    /** 前面退过一部分，这次把剩下的都退掉 */
    @Test
    void refundingTheLastOfTheGoodsReturnsIt() {
        tea.setRefundedQty(1);
        when(lines.lines("AS1")).thenReturn(List.of(new RefundLine(7, 1, 100), new RefundLine(8, 1, 100)));
        assertThat(impact().couponTitle()).isEqualTo("满百减十");
    }

    @Test
    void anExchangeRefundsNothing() {
        afterSale.setType(OrdAfterSale.EXCHANGE);
        assertThat(impact()).isNull();
    }

    /** 失败的退款要人处理；条件与状态那一组是「或」，不能把商家与门店的限制也或掉 */
    @Test
    void failedRefundsJoinThePendingList() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), OrdAfterSale.class);
        when(part(AfterSaleMapper.class).selectPage(any(), any())).thenReturn(Page.of(1, 20));

        service.merchantPage("E1", "S1", true, 1, 20);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaQueryWrapper<OrdAfterSale>> query = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(part(AfterSaleMapper.class)).selectPage(any(), query.capture());
        assertThat(query.getValue().getSqlSegment()).containsPattern("AND \\(+status IN \\([^)]*\\) OR \\(status = [^)]*AND")
                .contains(AfterSaleRefundMapper.REFUND_FAILED);
    }

    private AfterSaleVO.RefundImpact impact() {
        return service.merchantActiveForOrder("E1", "S1", "SO1").impact();
    }

    private static OrdItem item(long id, int qty) {
        var item = new OrdItem();
        item.setId(id);
        item.setQty(qty);
        return item;
    }

    private <T> T part(Class<T> type) {
        return type.cast(parts.computeIfAbsent(type, key -> mock(type)));
    }

    private AfterSaleServiceImpl build() {
        var constructor = AfterSaleServiceImpl.class.getConstructors()[0];
        try {
            return (AfterSaleServiceImpl) constructor.newInstance(Arrays.stream(constructor.getParameterTypes())
                    .map(this::part).toArray());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
