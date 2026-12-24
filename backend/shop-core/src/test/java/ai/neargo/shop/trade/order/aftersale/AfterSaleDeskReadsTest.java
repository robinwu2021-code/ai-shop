package ai.neargo.shop.trade.order.aftersale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.numbering.CoreMarketingDocumentNumbers;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.spi.marketing.TimesCardSalePort;
import ai.neargo.shop.spi.platform.PlatformSwitchPort;
import ai.neargo.shop.trade.dto.AfterSaleVO;
import ai.neargo.shop.trade.dto.AfterSaleVO.StaffRefund;
import ai.neargo.shop.trade.entity.OrdAfterSale;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.entity.OrdRefundExecution;
import ai.neargo.shop.trade.order.mapper.AfterSaleMapper;
import ai.neargo.shop.trade.order.mapper.AfterSaleRefundMapper;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.OrderPointsBindingMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.refund.model.RefundLine;
import ai.neargo.shop.trade.order.refund.port.AfterSaleLineStore;
import ai.neargo.shop.trade.order.refund.service.BasicRefundExecutionService;
import ai.neargo.shop.trade.order.refund.service.RefundObligationService;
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
import org.junit.jupiter.params.provider.CsvSource;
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
    private final AfterSaleStoreRefunds storeRefunds = mock(AfterSaleStoreRefunds.class,
            call -> call.getMethod().getReturnType() == boolean.class ? false : null);
    private final BasicRefundExecutionService former = mock(BasicRefundExecutionService.class);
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
        when(part(OrderPointsBindingMapper.class).binding("SO1")).thenReturn(null);
        service = build();
        service.setCouponPort(part(CouponPort.class));
        service.setAfterSaleLines(lines);
        service.setDocumentNumbers(mock(CoreMarketingDocumentNumbers.class, call -> switch (call.getMethod().getName()) {
            case "load", "loadOne" -> call.getArgument(3);
            default -> null;
        }));
        service.setBasicRefundExecution(former, mock(RefundableQuery.class));
        service.setStoreRefunds(storeRefunds, null);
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

    /** 开关关着：新的退不了；关之前已经由统一退款单退着的，失败了店员仍能接着退 */
    @Test
    void switchedOffOnlyTheOnesAlreadyBeingPaidCanGoOn() {
        assertThat(staffRefund()).isEqualTo(new StaffRefund(false, StaffRefundBlock.REFUND_OFF));

        afterSale.setStatus(OrdAfterSale.REFUNDING);
        assertThat(staffRefund().reason()).isEqualTo(StaffRefundBlock.REFUND_OFF);

        when(storeRefunds.takes("AS1")).thenReturn(true);
        progress(OrdRefundExecution.FAILED);
        assertThat(staffRefund()).isEqualTo(new StaffRefund(true, null));
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {"APPLIED,-", "RETURNING,-", "WAIT_RECEIPT,-", "WAIT_RETURN,WAITING_RETURN",
            "ARBITRATING,PLATFORM_DECIDING", "NEGOTIATING,NOT_STAFF_STEP", "WAIT_OFFLINE_REFUND,NOT_STAFF_STEP",
            "REFUNDED,ENDED", "REJECTED,ENDED", "CLOSED,ENDED"})
    void onlyTheStepsStaffTakeAreOpen(String status, StaffRefundBlock reason) {
        when(storeRefunds.takes("AS1")).thenReturn(true);
        afterSale.setStatus(status);
        assertThat(staffRefund()).isEqualTo(StaffRefund.of(reason));
    }

    @Test
    void aRefundOnItsWayNeedsNoOneToClick() {
        when(storeRefunds.takes("AS1")).thenReturn(true);
        afterSale.setStatus(OrdAfterSale.REFUNDING);
        progress(OrdRefundExecution.PROCESSING);
        assertThat(staffRefund().reason()).isEqualTo(StaffRefundBlock.REFUND_IN_PROGRESS);
    }

    /** 旧执行退失败的不会自己转到统一退款单，开关开着也一样 */
    @Test
    void theFormerExecutionThatFailedCannotBeTakenOver() {
        when(storeRefunds.takes("AS1")).thenReturn(true);
        afterSale.setStatus(OrdAfterSale.REFUNDING);
        var execution = new OrdRefundExecution();
        execution.setExecutionNo("RF-AS1");
        execution.setStatus(OrdRefundExecution.FAILED);
        when(former.find("AS1")).thenReturn(execution);
        when(part(RefundObligationService.class).progress("RF-AS1")).thenReturn(
                new RefundObligationService.Progress(1, null, null, null, null, null, null, null));
        assertThat(staffRefund().reason()).isEqualTo(StaffRefundBlock.FORMER_REFUND_FAILED);
    }

    @Test
    void anExchangeAndAUsedCardAreSaidUpFront() {
        when(storeRefunds.takes("AS1")).thenReturn(true);
        var cards = mock(TimesCardSalePort.class);
        doThrow(BizException.of(ErrorCode.TIMES_CARD_USED)).when(cards).requireRefundable(any(), any());
        service.setTimesCards(cards);
        assertThat(staffRefund().reason()).isEqualTo(StaffRefundBlock.TIMES_CARD_USED);

        afterSale.setType(OrdAfterSale.EXCHANGE);
        assertThat(staffRefund().reason()).isEqualTo(StaffRefundBlock.EXCHANGE);
    }

    /** 每行退多少取申请时存下的，运费单独一项 */
    @Test
    void eachLineSaysHowMuchGoesBackAndTheFreightStandsApart() {
        when(part(OrderItemMapper.class).selectById(7L)).thenReturn(tea);
        when(lines.lines("AS1")).thenReturn(List.of(new RefundLine(7, 1, 90)));
        when(storeRefunds.freightMinor(afterSale, order)).thenReturn(60L);

        var view = service.merchantActiveForOrder("E1", "S1", "SO1");

        assertThat(view.refundFreightMinor()).isEqualTo(60);
        assertThat(view.returnItems()).singleElement().satisfies(line -> {
            assertThat(line.itemId()).isEqualTo(7);
            assertThat(line.amountMinor()).isEqualTo(90);
        });
    }

    private void progress(String status) {
        when(storeRefunds.progress("AS1")).thenReturn(new AfterSaleVO.RefundExecutionProgress("SRX1", null, status,
                OrdRefundExecution.CASH, null, OrdRefundExecution.PENDING, null, null, null));
    }

    private StaffRefund staffRefund() {
        return service.merchantActiveForOrder("E1", "S1", "SO1").staffRefund();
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
