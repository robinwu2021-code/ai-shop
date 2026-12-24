package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.food.config.FoodMaintenanceConfiguration;
import ai.neargo.shop.food.service.BusinessReturnApprovalService;
import ai.neargo.shop.food.service.FoodMaintenanceService.Report;
import ai.neargo.shop.food.service.FoodMaintenanceService.Task;
import ai.neargo.shop.food.service.ProductionConsumptionService;
import ai.neargo.shop.food.service.ScheduledDiningDispatchService;
import ai.neargo.shop.food.service.impl.FoodMaintenanceServiceImpl;
import ai.neargo.shop.food.service.impl.QueueNotificationServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.annotation.ImportCandidates;

/** C1：原 @Scheduled 方法体（runDue/recover）现在只能经平台任务 → FoodMaintenanceService 到达。 */
class FoodMaintenanceServiceImplTest {
    private final ScheduledDiningDispatchService dispatch = mock(ScheduledDiningDispatchService.class);
    private final QueueNotificationServiceImpl notices = mock(QueueNotificationServiceImpl.class);
    private final ProductionConsumptionService production = mock(ProductionConsumptionService.class);
    private final BusinessReturnApprovalService amendments = mock(BusinessReturnApprovalService.class);
    private final FoodMaintenanceServiceImpl service = new FoodMaintenanceServiceImpl(
            () -> dispatch, () -> notices, () -> production, () -> amendments);

    @Test
    void eachTaskReachesItsOriginalOwner() {
        when(dispatch.runDue(100)).thenReturn(new ScheduledDiningDispatchService.Report(4, 3, 1));
        when(notices.runDue(100)).thenReturn(5);
        when(production.recover(50)).thenReturn(new Report(2, 0));
        when(amendments.recover(50)).thenReturn(new Report(1, 2));

        assertThat(service.run(Task.SCHEDULED_DISPATCH, 100)).isEqualTo(new Report(3, 1));
        assertThat(service.run(Task.QUEUE_NOTICE, 100)).isEqualTo(new Report(5, 0));
        assertThat(service.run(Task.PRODUCTION_RECOVERY, 50)).isEqualTo(new Report(2, 0));
        assertThat(service.run(Task.RETURN_AMENDMENT_RECOVERY, 50)).isEqualTo(new Report(1, 2));
        verify(dispatch).runDue(100);
        verify(notices).runDue(100);
        verify(production).recover(50);
        verify(amendments).recover(50);
    }

    /** 预约单送厨跟定时出品同一个任务；没打开预点菜时没有这一步。 */
    @Test
    void scheduledDispatchAlsoSendsPreorderedDishesOfSeatedGuests() {
        var preorders = mock(ai.neargo.shop.food.service.support.ReservationPreorderDispatch.class);
        when(dispatch.runDue(30)).thenReturn(new ScheduledDiningDispatchService.Report(1, 1, 0));
        when(preorders.runDue(30)).thenReturn(new Report(2, 1));
        assertThat(service.withPreorders(() -> preorders).run(Task.SCHEDULED_DISPATCH, 30)).isEqualTo(new Report(3, 1));
    }

    @Test
    void productionRecoveryReportsOnlyProductionProgress() {
        when(production.recover(20)).thenReturn(new Report(2, 1));

        assertThat(service.run(Task.PRODUCTION_RECOVERY, 20)).isEqualTo(new Report(2, 1));
    }
    @Test
    void missingOwnerFailsOnlyThatTaskAndLimitsAreBounded() {
        var partial = new FoodMaintenanceServiceImpl(() -> dispatch, () -> null, () -> production, () -> amendments);
        assertThatThrownBy(() -> partial.run(Task.QUEUE_NOTICE, 10)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.run(Task.QUEUE_NOTICE, 0)).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.run(null, 10)).isInstanceOf(BizException.class);
    }

    /** 定时出品任务每轮先补绑接单后的容量，再按来源收尾久未变动的预占，再释放批次已取消、未到下达时刻的已消耗容量。 */
    @Test
    void scheduledDispatchAlsoRecoversStaleReservations() {
        var slots = mock(ai.neargo.shop.food.service.impl.ServiceSlotServiceImpl.class);
        when(slots.recoverBindings(40)).thenReturn(1);
        when(slots.recoverReservations(java.time.Duration.ofMinutes(5), 40)).thenReturn(2);
        when(slots.recoverCancelledConsumptions(java.time.Duration.ofMinutes(5), 40)).thenReturn(4);
        when(dispatch.runDue(40)).thenReturn(new ScheduledDiningDispatchService.Report(0, 0, 0));
        assertThat(service.withSlots(() -> slots).run(Task.SCHEDULED_DISPATCH, 40)).isEqualTo(new Report(7, 0));
    }

    /** 入座中卡住的排号随桌台补做任务续开台（在开台补偿之前，免得占台先被当成孤儿结束）。 */
    @Test
    void tableRecoveryResumesStuckQueueSeatingsBeforeOpenings() {
        var checks = mock(ai.neargo.shop.food.service.impl.CheckServiceImpl.class);
        var queues = mock(ai.neargo.shop.food.service.impl.QueueServiceImpl.class);
        when(queues.recoverSeatings(java.time.Duration.ofMinutes(5), 30)).thenReturn(2);
        assertThat(service.withTables(() -> checks).withQueues(() -> queues).run(Task.TABLE_RECOVERY, 30))
                .isEqualTo(new Report(2, 0));
        var order = org.mockito.Mockito.inOrder(queues, checks);
        order.verify(queues).recoverSeatings(java.time.Duration.ofMinutes(5), 30);
        order.verify(checks).recoverOpenings(java.time.Duration.ofMinutes(5), 30);
    }

    @Test
    void batchStockRecoveryReportsWhatIsStillPending() {
        var stock = mock(ai.neargo.shop.food.service.support.BatchStock.class);
        when(stock.recover(50)).thenReturn(new ai.neargo.shop.food.service.support.BatchStock.Report(2, 1));
        assertThat(service.withBatchStock(() -> stock).run(Task.BATCH_STOCK_RECOVERY, 50)).isEqualTo(new Report(2, 1));
    }

    @Test
    void localOwnerIsAutoConfiguredWithoutTheJobSwitch() {
        assertThat(ImportCandidates.load(AutoConfiguration.class, getClass().getClassLoader()).getCandidates())
                .contains(FoodMaintenanceConfiguration.class.getName())
                .doesNotContain("ai.neargo.shop.food.config.FoodProductionRecoveryConfiguration");
    }
}
