package ai.neargo.shop.trade.order.refund.service.impl;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.trade.order.refund.model.RefundPlan;
import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import ai.neargo.shop.spi.platform.PlatformSwitchPort;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.trade.order.aftersale.AfterSaleResourceReturn;
import ai.neargo.shop.trade.order.entity.OrdRefundExecution;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.refund.service.RefundExecutionStore;
import ai.neargo.shop.trade.order.refund.service.RefundResourceService;


import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

/** Cash success remains committed while destination stock and coupon authorities recover independently. */
@Service
public class RefundResourceServiceImpl implements RefundResourceService {
    private final RefundExecutionStore executions;
    private final AfterSaleResourceReturn resources;
    private final ObjectMapper json;
    private final TransactionTemplate independent;

    public RefundResourceServiceImpl(RefundExecutionStore executions, StockPort stock, StoreOrderMapper children,
            ObjectProvider<OrderBenefitPort> benefits, ObjectProvider<PlatformSwitchPort> switches, ObjectMapper json,
            @Value("${shop.inventory.stock-authority:PLATFORM}") String authority,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager) {
        this.executions = executions;
        this.resources = new AfterSaleResourceReturn(stock, children, benefits, switches, authority);
        this.json = json;
        this.independent = new TransactionTemplate(manager);
        independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        independent.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Override
    public void recover(String no) {
        // This short source transaction commits before the owner-local restore transaction begins.
        var source = RefundExecutionStore.requireFunded(executions.currentSource(no));
        if (source == null || !OrdRefundExecution.SUCCEEDED.equals(source.getStatus())
                || OrdRefundExecution.DONE.equals(source.getResourceStatus())) {
            return;
        }
        try {
            independent.executeWithoutResult(tx -> {
                boolean restored = restore(source);
                // 归还与「已收尾」同一个事务提交；别的线程已经收尾就撤回这次归还
                if (!executions.settleResources(no, restored ? OrdRefundExecution.DONE : OrdRefundExecution.PENDING,
                        restored ? null : "STOCK_RESTORE_PENDING")) {
                    tx.setRollbackOnly();
                }
            });
        } catch (RuntimeException failure) {
            executions.resources(no, OrdRefundExecution.PENDING,
                    failure instanceof IllegalStateException ? failure.getMessage() : "RESOURCE_RECOVERY_FAILED");
        }
    }

    private boolean restore(OrdRefundExecution row) {
        boolean restored = true;
        if (Boolean.TRUE.equals(row.getRestoreStock())) {
            List<StockPort.SkuQty> needs = json.readValue(row.getStockNeedsJson(), new TypeReference<>() { });
            var plan = row.getPlanJson() == null ? null : json.readValue(row.getPlanJson(), RefundPlan.class);
            restored = resources.restoreStock(new AfterSaleResourceReturn.Goods(row.getExecutionNo(), row.getOrderNo(),
                    row.getSubOrderNo(), row.getStockAuthority(), needs,
                    plan == null ? List.of() : plan.allocationReleaseTargets()));
        }
        if (!Integer.valueOf(2).equals(row.getClosureVersion())) {
            resources.returnCouponsIfGroupClosed(row.getOrderNo());
        }
        return restored;
    }
}
