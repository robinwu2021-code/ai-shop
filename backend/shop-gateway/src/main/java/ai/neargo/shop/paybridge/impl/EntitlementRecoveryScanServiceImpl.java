package ai.neargo.shop.paybridge.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.paybridge.StoredValueRefundRecoveryOwner;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.promotion.service.RechargeIntentService;
import ai.neargo.shop.trade.entitlement.entity.OrdEntServiceOrder;
import ai.neargo.shop.trade.entitlement.entity.OrdEntOrderUse;
import ai.neargo.shop.trade.mapper.EntitlementServiceOrderMapper;
import ai.neargo.shop.trade.mapper.EntitlementOrderUseMapper;
import ai.neargo.shop.trade.service.EntitlementRecoveryScanService;
import ai.neargo.shop.trade.dto.EntitlementRecoveryWork.Kind;
import ai.neargo.shop.trade.dto.EntitlementRecoveryWork.Row;
import ai.neargo.shop.trade.dto.EntitlementRecoveryWork.ScanPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import org.springframework.stereotype.Service;

/** Reads only core coordination rows, without row locks or any pay/source invocation. */
@Service
public class EntitlementRecoveryScanServiceImpl implements EntitlementRecoveryScanService {
    private final StoredValueRefundRecoveryOwner refunds;
    private final RechargeIntentService recharges;
    private final EntitlementServiceOrderMapper services;
    private final EntitlementOrderUseMapper orders;
    public EntitlementRecoveryScanServiceImpl(RechargeIntentService recharges,
            EntitlementServiceOrderMapper services,EntitlementOrderUseMapper orders,
            StoredValueRefundRecoveryOwner refunds) {
        this.refunds = refunds;
        this.recharges=recharges; this.services=services; this.orders=orders;
    }
    @Override public ScanPage scan(String tenant,Kind kind,long afterId,int limit) {
        if(!"MAIN".equals(tenant)) throw BizException.of(ErrorCode.ENTITLEMENT_FEATURE_UNAVAILABLE);
        if(kind==null || afterId<0 || limit<1 || limit>100) throw BizException.of(ErrorCode.BAD_REQUEST);
        if (kind == Kind.SERVICE_REFUND && !refunds.owns(tenant)) return new ScanPage(List.of(), 0);
        List<Row> rows=DataScopeContext.executeWithoutScope(() -> switch(kind) {
            case RECHARGE -> recharges.pendingAfter(tenant,afterId,limit+1).stream().map(r ->
                    new Row(r.cursorId(),r.entityNo(),r.operatorNo(),r.rechargeNo())).toList();
            case SERVICE_REFUND -> services.selectList(Wrappers.<OrdEntServiceOrder>lambdaQuery()
                    .eq(OrdEntServiceOrder::getTenantNo, tenant)
                    .eq(OrdEntServiceOrder::getRefundStatus, "REFUND_PENDING")
                    .gt(OrdEntServiceOrder::getId, afterId).orderByAsc(OrdEntServiceOrder::getId)
                    .last("LIMIT " + (limit + 1))).stream().map(r ->
                            new Row(r.getId(), r.getEntityNo(), r.getOperatorNo(), r.getOperationNo())).toList();
            case SERVICE_USE -> services.selectList(Wrappers.<OrdEntServiceOrder>lambdaQuery()
                    .eq(OrdEntServiceOrder::getTenantNo,tenant)
                    .in(OrdEntServiceOrder::getStatus,"PENDING","COMMIT_DECIDED","CANCEL_DECIDED")
                    .gt(OrdEntServiceOrder::getId,afterId).orderByAsc(OrdEntServiceOrder::getId)
                    .last("LIMIT "+(limit+1))).stream().map(r ->
                            new Row(r.getId(),r.getEntityNo(),r.getOperatorNo(),r.getOperationNo())).toList();
            case ORDER_USE -> orders.selectList(Wrappers.<OrdEntOrderUse>lambdaQuery()
                    .eq(OrdEntOrderUse::getTenantNo,tenant)
                    .in(OrdEntOrderUse::getStatus,"PENDING","APPLIED","COMMIT_DECIDED","CANCEL_DECIDED")
                    .gt(OrdEntOrderUse::getId,afterId).orderByAsc(OrdEntOrderUse::getId)
                    .last("LIMIT "+(limit+1))).stream().map(r ->
                            new Row(r.getId(),r.getEntityNo(),r.getUserNo(),r.getOperationNo())).toList();
        });
        boolean more=rows.size()>limit;
        if(more) rows=rows.subList(0,limit);
        return new ScanPage(rows,more?rows.getLast().cursorId():0);
    }
}
