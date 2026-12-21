package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.auth.DelegatedIdentityContext;
import ai.neargo.shop.beauty.dto.PrepareServiceTaskReq;
import ai.neargo.shop.beauty.dto.ServiceTaskPreparationVO;
import ai.neargo.shop.beauty.service.ServiceTaskExecutionService;
import ai.neargo.shop.beauty.service.ServiceTaskPreparationService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.ServiceExecutionPort.ExecutionScope;
import ai.neargo.shop.spi.trade.ServiceExecutionSourcePort.FreezeStart;

/**
 * The public application path composes real quantity preparation followed by real stock retention.
 */
public final class ServiceTaskPreparationServiceImpl implements ServiceTaskPreparationService {
    private final ServiceTaskExecutionService quantity;
    private final ServiceTaskStockPreparationCoordinator stock;
    private final TaskTradeAdmission admission;

    public ServiceTaskPreparationServiceImpl(ServiceTaskExecutionService quantity,
            ServiceTaskStockPreparationCoordinator stock, TaskTradeAdmission admission) {
        this.quantity = quantity;
        this.stock = stock;
        this.admission = admission;
    }

    @Override
    public ServiceTaskPreparationVO prepareTask(
            String entity,
            String store,
            String actor,
            String workOrder,
            String task,
            PrepareServiceTaskReq request,
            String requestKey) {
        var identity = DelegatedIdentityContext.current(actor);
        if (!"MERCHANT".equals(identity.realm()) || !BeautyTenant.NO.equals(identity.tenantNo())) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        // 零售门店订单送审的任务开工只看是否已付，不建执行授权（TDD-美业结账改走零售门店订单 规则 5）
        if (admission.storeSale(entity, store, workOrder, task)) {
            throw BizException.of(ErrorCode.CONFLICT, "NOT_REQUIRED");
        }
        var prepared =
                quantity.prepareTask(
                        new FreezeStart(
                                new ExecutionScope(identity.tenantNo(), entity, store),
                                workOrder,
                                task,
                                request.expectedTaskRevision(),
                                request.expectedBindingRevision(),
                                request.expectedScopeRevision(),
                                requestKey));
        return stock.prepareAcceptedOriginal(prepared.binding(), prepared.grant());
    }
}
