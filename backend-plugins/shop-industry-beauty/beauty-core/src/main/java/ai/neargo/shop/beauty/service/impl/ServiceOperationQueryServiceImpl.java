package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.dto.OperationVO;
import ai.neargo.shop.beauty.entity.BtyReceptionOperation;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.service.ServiceOperationQueryService;

/** Pure original-number progress read. GET never creates or executes a new command. */
public final class ServiceOperationQueryServiceImpl implements ServiceOperationQueryService {
    private final AppointmentPersistence db;
    private final AppointmentAccess access;
    private final BeautyMappers.ReceptionOperationMapper receptions;

    public ServiceOperationQueryServiceImpl(
            AppointmentPersistence db,
            AppointmentAccess access,
            BeautyMappers.ReceptionOperationMapper receptions) {
        this.db = db;
        this.access = access;
        this.receptions = receptions;
    }

    @Override
    public OperationVO getOperation(String entity, String store, String actor, String number) {
        access.merchant(entity, store, actor, false);
        var reception = db.read(() -> receptions.selectScoped(entity, store, number));
        if (reception != null) { return receptionView(reception); }
        var op = db.operation(number);
        AppointmentPersistence.require(entity.equals(op.entityNo()) && store.equals(op.storeNo()));
        // 变更与占用同一事务落定：只有成功或被拒，没有待恢复
        return new OperationVO(number, op.appointmentNo(), op.state(), op.action(), null);
    }

    static OperationVO receptionView(BtyReceptionOperation op) {
        boolean endpoint =
                switch (op.getAction()) {
                    case "RECEIVE_WALK_IN" -> "BAPI-048".equals(op.getEndpoint());
                    case "OPEN_WORK_ORDER" ->
                            "BAPI-052".equals(op.getEndpoint())
                                    || "BAPI-054".equals(op.getEndpoint());
                    case BtyReceptionOperation.REGISTER_GUEST ->
                            ReceptionPreparation.REGISTER_ENDPOINT.equals(op.getEndpoint());
                    case "CLAIM_GUEST" -> "BAPI-032".equals(op.getEndpoint());
                    case "CHECK_IN" ->
                            "BAPI-047".equals(op.getEndpoint())
                                    || "CAPI-154".equals(op.getEndpoint());
                    case "RECEPTION_EXCEPTION" -> "BAPI-053".equals(op.getEndpoint());
                    default -> false;
                };
        AppointmentPersistence.require(endpoint);
        String state = BtyReceptionOperation.SUCCEEDED.equals(op.getPhase()) || BtyReceptionOperation.REJECTED.equals(op.getPhase())
                ? op.getPhase() : "PENDING";
        String recovery = !"PENDING".equals(state) ? null
                : BeautyReasons.RESOURCE_RELEASE_REQUIRED.equals(op.getFailureCode()) ? "AUTHENTICATED_CANCEL"
                : BeautyReasons.ARRIVAL_REQUIRES_RESCHEDULE.equals(op.getFailureCode()) ? "REQUEST_RESCHEDULE"
                : "CLAIM_GUEST".equals(op.getAction()) ? "AUTHENTICATED_CLAIM_RECOVERY"
                : "CHECK_IN".equals(op.getAction()) || "RECEPTION_EXCEPTION".equals(op.getAction())
                        ? "REQUIRES_FRESH_IDENTITY_PROOF" : "AUTHENTICATED_OPERATION_RECOVERY";
        return new OperationVO(op.getOperationNo(), op.getAppointmentNo(), state, op.getAction(), recovery,
                op.getWorkOrderNo(), op.getFailureCode());
    }
}
