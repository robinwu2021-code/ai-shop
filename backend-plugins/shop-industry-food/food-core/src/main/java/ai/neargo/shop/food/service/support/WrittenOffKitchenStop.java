package ai.neargo.shop.food.service.support;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.food.dto.BusinessReturnApprovalContracts.ApproveReq;
import ai.neargo.shop.food.service.BusinessReturnApprovalService;
import ai.neargo.shop.food.service.BusinessReturnService;
import ai.neargo.shop.food.service.support.PickupReceipts.WrittenOff;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 没收到钱的外带作废之后，厨房还没开始做的停掉，正在做、做好的留给店员。规则和做法与整单在别处退完时一样
 * （{@link BusinessReturnService#stopRefunded}）：建一张不退钱的退菜单，系统批准，厨房照退菜出单。
 *
 * <p>作废先记下，停菜在后面；没停成由恢复任务接着停，停完写一条记录，之后不再看这一批。
 */
public final class WrittenOffKitchenStop {
    private static final Logger LOG = LoggerFactory.getLogger(WrittenOffKitchenStop.class);
    private static final String REASON = "外带已作废";

    private final PickupReceipts receipts;
    private final DiningPostpayCheckout checkout;
    private final Supplier<BusinessReturnService> returns;
    private final Supplier<BusinessReturnApprovalService> approvals;

    public WrittenOffKitchenStop(PickupReceipts receipts, DiningPostpayCheckout checkout,
            Supplier<BusinessReturnService> returns, Supplier<BusinessReturnApprovalService> approvals) {
        this.receipts = receipts;
        this.checkout = checkout;
        this.returns = returns;
        this.approvals = approvals;
    }

    /** 停不成不影响作废，记一笔日志等恢复任务；回停完了没有。不能在事务里调。 */
    public boolean stop(WrittenOff done) {
        String batchNo = done.entry().batchNo();
        try {
            if (sql(() -> receipts.kitchenStopped(done))) return true;
            var batch = sql(() -> receipts.takeaway(done.entity(), done.store(), batchNo));
            // 先交餐后作废的：餐已经拿走，厨房没点完也不停
            if (!checkout.pickupDue(batch, "SYSTEM").pickedUp() && !stopAll(done)) return false;
            sql(() -> receipts.recordKitchenStopped(done));
            return true;
        } catch (RuntimeException later) {
            LOG.warn("[food] 作废的外带 {} 还没停菜，等恢复任务", batchNo, later);
            return false;
        }
    }

    private boolean stopAll(WrittenOff done) {
        while (true) {
            var next = returns.get().stopWrittenOff(done.entity(), done.store(), done.entry().batchNo(),
                    done.entry().currency());
            if (next.returnNo() == null) return !next.waiting();
            approvals.get().approve(done.entity(), done.store(), "SYSTEM", next.returnNo(),
                    new ApproveReq(next.version(), REASON, null), next.returnNo());
        }
    }

    /** 补做；回停完了几批 */
    public int recover(int limit) {
        int stopped = 0;
        for (var done : sql(() -> receipts.stillCooking(limit))) if (stop(done)) stopped++;
        return stopped;
    }

    private static <T> T sql(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action);
    }
}
