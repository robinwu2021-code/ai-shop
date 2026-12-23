package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.CancelWorkOrderReq;
import ai.neargo.shop.beauty.dto.CloseWorkOrderReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.UpdateWorkOrderGoodsReq;
import ai.neargo.shop.beauty.dto.WorkOrderDetailVO;
import ai.neargo.shop.beauty.dto.WorkOrderGoodsVO;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.service.ServiceTaskWorkflowService;
import ai.neargo.shop.beauty.service.TradeExceptionService;
import ai.neargo.shop.beauty.service.WorkOrderBillService;
import ai.neargo.shop.beauty.service.WorkOrderItemService;
import ai.neargo.shop.beauty.service.WorkOrderService;
import ai.neargo.shop.beauty.service.impl.ServiceTaskWorkflowServiceImpl;
import ai.neargo.shop.beauty.service.impl.StoreSaleCheckout;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Line;

import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

import java.util.List;

/** 随服务单买商品（TDD-美业随单买商品 AC1–AC9 的美业一侧；真实 MySQL，零售是受控假端口）。 */
class WorkOrderGoodsIT extends StoreSaleFixture {

    /** AC1、AC2：服务与商品在同一张门店订单里；商品不建绑定，付清后都算付了。 */
    @Test
    void goodsAreBilledTogetherWithServices() {
        withTechnician().run(context -> {
            var opened = arrived(context, 1);
            goods(context, opened, "CREAM", 2, "G1");
            var detail = goods(context, opened, "MASK", 1, "G2");
            assertThat(detail.goods()).containsExactly(new WorkOrderGoodsVO("CREAM", 2, WorkOrderGoodsVO.UNBILLED),
                    new WorkOrderGoodsVO("MASK", 1, WorkOrderGoodsVO.UNBILLED));

            var order = resubmit(context, opened.workOrderNo(), "SALE", opened.taskNos()).storeOrder();
            assertThat(creates.getLast().lines()).extracting(Line::skuNo).containsExactly("SKU", "CREAM", "MASK");
            assertThat(creates.getLast().lines()).extracting(Line::amountMinor).containsExactly(1000L, 600L, 50L);
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding WHERE source_kind='STORE_ORDER'")).isOne();
            assertThat(states(context, opened)).containsOnly(WorkOrderGoodsVO.UNPAID);
            paid(context, order.storeOrderNo(), 1650);
            assertThat(states(context, opened)).containsOnly(WorkOrderGoodsVO.PAID);
        });
    }

    /** AC3：出了账没付就改件数：先取消那张单，商品与服务都回到未出账；同键重放不再改。 */
    @Test
    void changingUnpaidGoodsCancelsTheOrderFirst() {
        withTechnician().run(context -> {
            var opened = arrived(context, 1);
            goods(context, opened, "CREAM", 2, "G1");
            resubmit(context, opened.workOrderNo(), "SALE", opened.taskNos());
            long revision = workOrderRevision(opened);
            var request = new UpdateWorkOrderGoodsReq(revision, "CREAM", 1);
            var changed = update(context, opened, request, "G2");
            assertThat(cancels).hasSize(1);
            assertThat(changed.goods()).containsExactly(new WorkOrderGoodsVO("CREAM", 1, WorkOrderGoodsVO.UNBILLED));
            assertThat(update(context, opened, request, "G2").workOrder().revision())
                    .isEqualTo(changed.workOrder().revision());

            resubmit(context, opened.workOrderNo(), "SALE-2", opened.taskNos());
            refuseCancel = true;
            conflict(() -> goods(context, opened, "CREAM", 0, "G3"), StoreSaleCheckout.PAYMENT_IN_PROGRESS);
            refuseCancel = false;
            assertThat(goods(context, opened, "CREAM", 0, "G4").goods()).isEmpty();
            // 改成的三次各记一条，重放与被拒的不记
            assertThat(audits).filteredOn(entry -> entry.startsWith("BEAUTY_WORK_ORDER_GOODS")).hasSize(3);
        });
    }

    /** AC4、AC7：服务都做完了还能加商品，单独出账；没付不能关单，付清就能关，不用等交付。 */
    @Test
    void goodsAddedAfterServiceAreBilledAloneAndMustBePaidBeforeClosing() {
        withTechnician().run(context -> {
            var opened = finished(context);
            goods(context, opened, "CREAM", 1, "G1");
            var bill = context.getBean(WorkOrderBillService.class).getBill("E", "S", "A", opened.workOrderNo());
            assertThat(bill.blockingReasons()).contains("UNBILLED_GOODS");
            assertThat(bill.complete()).isFalse();
            conflict(() -> close(context, opened, "C1"), ServiceTaskWorkflowServiceImpl.GOODS_UNPAID);

            var order = resubmit(context, opened.workOrderNo(), "SALE-G", List.of()).storeOrder();
            assertThat(creates.getLast().lines()).extracting(Line::skuNo).containsExactly("CREAM");
            conflict(() -> close(context, opened, "C2"), ServiceTaskWorkflowServiceImpl.GOODS_UNPAID);
            paid(context, order.storeOrderNo(), 300);
            // 只有商品的单本来就不绑服务，不是「付了没挂上」
            assertThat(context.getBean(TradeExceptionService.class).list("E", "S", "A")).isEmpty();
            close(context, opened, "C3");
            assertThat(workOrderStatus(opened)).isEqualTo("CLOSED");
            assertThatThrownBy(() -> goods(context, opened, "CREAM", 1, "G2")).isInstanceOf(BizException.class);
        });
    }

    /** 什么都没选也没有商品：不收。 */
    @Test
    void nothingToBillIsRefused() {
        withTechnician().run(context -> {
            var opened = arrived(context, 1);
            assertThatThrownBy(() -> resubmit(context, opened.workOrderNo(), "SALE", List.of()))
                    .isInstanceOf(BizException.class);
            assertThat(creates).isEmpty();
        });
    }

    /** AC8：只退商品，服务不作废；只退服务，商品照旧是付过的。 */
    @Test
    void refundingGoodsAndServicesDoNotAffectEachOther() {
        withTechnician().run(context -> {
            var opened = arrived(context, 1);
            goods(context, opened, "CREAM", 1, "G1");
            String order = resubmit(context, opened.workOrderNo(), "SALE", opened.taskNos()).storeOrder().storeOrderNo();
            paid(context, order, 1300);
            String goodsLine = creates.getLast().lines().getLast().sourceBatchNo();
            refundedPieces.put(order + "|" + goodsLine, 1);
            partRefundNotice(context, order, 1300);
            assertThat(taskStatus(taskAt(1))).isEqualTo("PENDING");
            retailRefundsPieceOf(order, taskAt(1));
            partRefundNotice(context, order, 1300);
            assertThat(taskStatus(taskAt(1))).isEqualTo("VOIDED");
            assertThat(states(context, opened)).containsExactly(WorkOrderGoodsVO.PAID);
        });
    }

    /** AC5：整单撤掉时，只有商品的未付单一起取消。 */
    @Test
    void cancellingTheWholeVisitCancelsTheGoodsOrderToo() {
        withTechnician().run(context -> {
            var opened = arrived(context, 1);
            goods(context, opened, "CREAM", 1, "G1");
            resubmit(context, opened.workOrderNo(), "SALE-G", List.of());
            login(LoginUser.merchant("A", "operator"));
            context.getBean(WorkOrderItemService.class).cancel("E", "S", "A", opened.workOrderNo(),
                    new CancelWorkOrderReq(workOrderRevision(opened), List.of(), "不做了"), "CANCEL");
            assertThat(cancels).hasSize(1);
            assertThat(taskStatus(taskAt(1))).isEqualTo("VOIDED");
        });
    }

    /** AC6：零售说缺货：送审被拒，商品留在单上，改了件数再结。不在售的加不上。 */
    @Test
    void outOfStockLeavesTheGoodsOnTheWorkOrder() {
        withTechnician().run(context -> {
            var opened = arrived(context, 1);
            goods(context, opened, "CREAM", 9, "G1");
            rejectWith = BizException.of(ErrorCode.STOCK_SHORT_ITEMS);
            resubmit(context, opened.workOrderNo(), "SALE", opened.taskNos());
            rejectWith = null;
            assertThat(states(context, opened)).containsExactly(WorkOrderGoodsVO.UNBILLED);
            goods(context, opened, "CREAM", 1, "G2");
            assertThat(resubmit(context, opened.workOrderNo(), "SALE-2", opened.taskNos()).storeOrder()).isNotNull();
            assertThatThrownBy(() -> goods(context, opened, "GONE", 1, "G3")).isInstanceOf(BizException.class);
        });
    }

    /** AC3：停售的加不上，单上没付的那张不受影响；结账时才停售、卖满的，送审被拒，撤掉商品后服务照常结。 */
    @Test
    void pausedOrSoldUpGoodsAreRefusedWithoutBlockingTheServices() {
        withTechnician().run(context -> {
            var opened = arrived(context, 1);
            goods(context, opened, "CREAM", 2, "G1");
            for (ErrorCode code : List.of(ErrorCode.GOODS_SALE_PAUSED, ErrorCode.GOODS_SALE_LIMIT_SHORT)) {
                rejectWith = BizException.of(code);
                var refused = resubmit(context, opened.workOrderNo(), "SALE-" + code, opened.taskNos());
                assertThat(refused.blockingReasons()).containsExactly(code.name());
                assertThat(states(context, opened)).containsExactly(WorkOrderGoodsVO.UNBILLED);
            }
            rejectWith = null;
            resubmit(context, opened.workOrderNo(), "SALE-OK", opened.taskNos());

            pausedGoods.add("CREAM");
            assertThatThrownBy(() -> goods(context, opened, "CREAM", 1, "G2")).isInstanceOfSatisfying(BizException.class,
                    e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.GOODS_SALE_PAUSED));
            assertThat(cancels).as("没付的那张还能收").isEmpty();
            assertThat(states(context, opened)).containsExactly(WorkOrderGoodsVO.UNPAID);
            goods(context, opened, "CREAM", 0, "G3");
            assertThat(cancels).hasSize(1);
            assertThat(resubmit(context, opened.workOrderNo(), "SALE-LAST", opened.taskNos()).storeOrder()).isNotNull();
        });
    }

    private WorkOrderVO arrived(ApplicationContext context, int items) {
        return arrive(context, book(context, items, CreateMyAppointmentReq.AT_STORE, "BOOK").appointmentNo());
    }

    private WorkOrderVO finished(ApplicationContext context) {
        var opened = arrived(context, 1);
        paid(context, resubmit(context, opened.workOrderNo(), "SALE", opened.taskNos()).storeOrder().storeOrderNo(),
                1000);
        startAt(context, opened.workOrderNo(), taskAt(1), 1);
        finishAt(context, opened.workOrderNo(), taskAt(1), 18);
        return opened;
    }

    private WorkOrderDetailVO goods(ApplicationContext context, WorkOrderVO opened, String sku, int quantity,
            String key) {
        return update(context, opened, new UpdateWorkOrderGoodsReq(workOrderRevision(opened), sku, quantity), key);
    }

    private WorkOrderDetailVO update(ApplicationContext context, WorkOrderVO opened, UpdateWorkOrderGoodsReq request,
            String key) {
        login(LoginUser.merchant("A", "operator"));
        return context.getBean(WorkOrderItemService.class).updateGoods("E", "S", "A", opened.workOrderNo(), request,
                key);
    }

    private List<String> states(ApplicationContext context, WorkOrderVO opened) {
        login(LoginUser.merchant("A", "operator"));
        return context.getBean(WorkOrderService.class)
                .getWorkOrder("E", "S", "A", opened.workOrderNo()).goods().stream().map(WorkOrderGoodsVO::state).toList();
    }

    private void close(ApplicationContext context, WorkOrderVO opened, String key) {
        login(LoginUser.merchant("A", "operator"));
        context.getBean(ServiceTaskWorkflowService.class).closeWorkOrder("E", "S", "A", opened.workOrderNo(),
                new CloseWorkOrderReq(workOrderRevision(opened)), key);
    }
}
