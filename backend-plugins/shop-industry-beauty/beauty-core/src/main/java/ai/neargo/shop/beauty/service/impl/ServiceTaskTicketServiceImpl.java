package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.auth.DelegatedIdentityContext;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.dto.PrintServiceTaskTicketReq;
import ai.neargo.shop.beauty.dto.ReprintServiceTaskTicketReq;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.ServiceExecutionAccess;
import ai.neargo.shop.beauty.port.BeautyPrintSourceFactsPortImpl;
import ai.neargo.shop.beauty.service.ServiceTaskTicketService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.print.api.PrintActor;
import ai.neargo.shop.print.api.PrintSourceDataScopes;
import ai.neargo.shop.print.api.PrintTicketService;
import ai.neargo.shop.print.api.dto.PrintTicketDtos.PrintTicketReq;
import ai.neargo.shop.print.api.dto.PrintTicketDtos.ReprintTicketReq;
import ai.neargo.shop.print.api.dto.PrintTicketDtos.TicketVO;
import java.util.List;
import java.util.stream.Collectors;

/** 见 {@link ServiceTaskTicketService}：先认出哪几项是本人的，印还是打印中心印。 */
public class ServiceTaskTicketServiceImpl implements ServiceTaskTicketService {
    private static final String SCENE = BeautyPrintSourceFactsPortImpl.SERVICE_START;

    private final AppointmentPersistence db;
    private final ServiceExecutionAccess execution;
    private final BeautyMappers.ServiceTaskMapper tasks;
    private final PrintTicketService tickets;

    public ServiceTaskTicketServiceImpl(AppointmentPersistence db, ServiceExecutionAccess execution,
            BeautyMappers.ServiceTaskMapper tasks, PrintTicketService tickets) {
        this.db = db;
        this.execution = execution;
        this.tasks = tasks;
        this.tickets = tickets;
    }

    @Override
    public List<TicketVO> list(String entityNo, String storeNo, String actorNo, String workOrderNo) {
        return mine(entityNo, storeNo, workOrderNo, printing(entityNo, storeNo, actorNo, null));
    }

    @Override
    public TicketVO print(String entityNo, String storeNo, String actorNo, PrintServiceTaskTicketReq request) {
        var actor = printing(entityNo, storeNo, actorNo, null);
        var ticket = one(mine(entityNo, storeNo, request.workOrderNo(), actor), request.taskNo());
        return tickets.print(new PrintTicketReq(request.workOrderNo(), SCENE, ticket.factNo()), actor);
    }

    @Override
    public TicketVO reprint(String entityNo, String storeNo, String actorNo, ReprintServiceTaskTicketReq request,
            String requestKey) {
        var actor = printing(entityNo, storeNo, actorNo, requestKey);
        var ticket = one(mine(entityNo, storeNo, request.workOrderNo(), actor), request.taskNo());
        return tickets.reprint(new ReprintTicketReq(request.workOrderNo(), SCENE, ticket.factNo(), request.reason(),
                null), actor);
    }

    private List<TicketVO> mine(String entityNo, String storeNo, String workOrderNo, PrintActor actor) {
        var current = execution.requireSelf(entityNo, storeNo);
        var own = db.read(() -> tasks.selectForWorkOrder(entityNo, storeNo, workOrderNo)).stream()
                .filter(task -> task.getExecutionSnapshot() != null)
                .filter(task -> ServiceTaskWorkflowServiceImpl.assigned(db.json.readValue(task.getExecutionSnapshot(),
                        WorkOrderCoordinator.TaskExecutionSnapshot.class), task, current))
                .map(BtyServiceTask::getTaskNo).collect(Collectors.toSet());
        if (own.isEmpty()) return List.of();
        return tickets.list(workOrderNo, SCENE, actor).stream()
                .filter(ticket -> own.contains(ticket.serviceTaskNo())).toList();
    }

    private static TicketVO one(List<TicketVO> mine, String taskNo) {
        return mine.stream().filter(ticket -> taskNo.equals(ticket.serviceTaskNo())).findFirst()
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
    }

    /** 打印中心按来源要「能看这张单」：只有本人的单会交过去，所以在这里给。 */
    private static PrintActor printing(String entityNo, String storeNo, String actorNo, String requestKey) {
        DelegatedIdentityContext.current(actorNo);
        return new PrintActor(BeautyTenant.NO, entityNo, storeNo, Realm.MERCHANT.name(), actorNo, requestKey,
                PrintSourceDataScopes.required(BeautyPrintSourceFactsPortImpl.TASK_SOURCE));
    }
}
