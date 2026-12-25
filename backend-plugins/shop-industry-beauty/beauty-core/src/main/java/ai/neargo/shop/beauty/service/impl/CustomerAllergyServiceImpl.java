package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.beauty.dto.CustomerAllergyVO;
import ai.neargo.shop.beauty.dto.DeleteCustomerAllergyReq;
import ai.neargo.shop.beauty.dto.SaveCustomerAllergyReq;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.policy.CustomerAllergyStore;
import ai.neargo.shop.beauty.policy.CustomerAllergyStore.Entry;
import ai.neargo.shop.beauty.policy.ReceptionIdentity;
import ai.neargo.shop.beauty.policy.ReceptionIdentity.VerifiedIdentity;
import ai.neargo.shop.beauty.policy.ServiceExecutionAccess;
import ai.neargo.shop.beauty.service.CustomerAllergyService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.user.MerchantQueryPort;

import org.springframework.beans.factory.ObjectProvider;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/** 过敏提醒：判谁能看、谁能改，认出是哪位顾客，审计只记谁在何时改了，不记内容。 */
public final class CustomerAllergyServiceImpl implements CustomerAllergyService {
    /** 只看得到预约的人，到关单为止。 */
    private static final Set<String> CURRENT = Set.of(BtyAppointment.CONFIRMED, BtyAppointment.ARRIVED,
            BtyAppointment.IN_SERVICE);

    private final AppointmentPersistence db;
    private final AppointmentAccess access;
    private final ReceptionIdentity identities;
    private final ServiceExecutionAccess execution;
    private final CustomerAllergyStore allergies;
    private final BeautyMappers.WorkOrderMapper orders;
    private final BeautyMappers.ServiceTaskMapper tasks;
    private final ObjectProvider<MerchantQueryPort> merchants;

    public CustomerAllergyServiceImpl(AppointmentPersistence db, AppointmentAccess access,
            ReceptionIdentity identities, ServiceExecutionAccess execution, CustomerAllergyStore allergies,
            BeautyMappers.WorkOrderMapper orders, BeautyMappers.ServiceTaskMapper tasks,
            ObjectProvider<MerchantQueryPort> merchants) {
        this.db = db;
        this.access = access;
        this.identities = identities;
        this.execution = execution;
        this.allergies = allergies;
        this.orders = orders;
        this.tasks = tasks;
        this.merchants = merchants;
    }

    @Override
    public CustomerAllergyVO get(String entity, String store, String actor, String appointmentNo, String memberNo) {
        if ((appointmentNo == null) == (memberNo == null)) throw BizException.of(ErrorCode.BAD_REQUEST);
        if (memberNo != null) return read(entity, store, member(entity, store, memberNo), true);
        access.merchant(entity, store, actor, false);
        var root = appointment(entity, store, appointmentNo);
        boolean full = access.can(entity, store, actor, BizPerms.CUSTOMER);
        if (!full && !CURRENT.contains(root.getStatus())) throw BizException.of(ErrorCode.FORBIDDEN);
        return read(entity, store, customer(root), full);
    }

    private CustomerAllergyVO read(String entity, String store, VerifiedIdentity who, boolean full) {
        if (who == null) return CustomerAllergyVO.empty(CustomerAllergyVO.UNREGISTERED, false);
        var entry = allergies.find(entity, store, List.of(who)).get(who);
        if (entry != null && entry.text() == null) throw BizException.of(ErrorCode.MEMBER_GUEST_UNAVAILABLE);
        return view(entry, names(entity, entry), full, full);
    }

    @Override
    public CustomerAllergyVO save(String entity, String store, String actor, SaveCustomerAllergyReq req) {
        boolean technician = req.workOrderNo() != null;
        var target = technician ? task(entity, store, req.workOrderNo(), req.taskNo())
                : target(entity, store, actor, req.appointmentNo(), req.memberNo());
        var entry = db.tx(() -> {
            target.stillMine().run();
            var who = allergies.settle(entity, store, target.customer());
            var saved = allergies.save(entity, who, req.text(), req.expectedRevision());
            audit(BeautyAudit.Action.ALLERGY_SAVE, entity, store, target, saved.revision());
            return saved;
        });
        return view(entry, names(entity, entry), true, !technician);
    }

    @Override
    public CustomerAllergyVO delete(String entity, String store, String actor, DeleteCustomerAllergyReq req) {
        var target = target(entity, store, actor, req.appointmentNo(), req.memberNo());
        db.tx(() -> {
            allergies.erase(entity, allergies.settle(entity, store, target.customer()), req.expectedRevision());
            audit(BeautyAudit.Action.ALLERGY_DELETE, entity, store, target, req.expectedRevision());
            return null;
        });
        return CustomerAllergyVO.empty(CustomerAllergyVO.NONE, true);
    }

    /**
     * 服务单号 → 技师该看到的提醒（{@link ServiceTaskWorkflowServiceImpl#myTasks} 用）。读不到不让清单打不开，但要说读不到。
     */
    Map<String, CustomerAllergyVO> forTasks(String entity, String store, Map<String, VerifiedIdentity> customers) {
        var registered = customers.values().stream().filter(CustomerAllergyServiceImpl::known).distinct().toList();
        Map<VerifiedIdentity, Entry> found = DisplayNames.quietly("过敏提醒", null,
                () -> allergies.find(entity, store, registered));
        var names = found == null ? Map.<String, String>of() : names(entity, found.values());
        var result = new HashMap<String, CustomerAllergyVO>();
        customers.forEach((order, who) -> result.put(order, !known(who)
                ? CustomerAllergyVO.empty(CustomerAllergyVO.UNREGISTERED, false)
                : found == null ? CustomerAllergyVO.empty(CustomerAllergyVO.UNAVAILABLE, false)
                        : view(found.get(who), names, true, false)));
        return result;
    }

    /** 要改的是谁的；{@code stillMine} 在事务里再核一次。 */
    private record Target(VerifiedIdentity customer, String no, Map<String, Object> facts, Runnable stillMine) { }

    /** 有顾客资料权限的人：按会员，或按看得到的预约。 */
    private Target target(String entity, String store, String actor, String appointmentNo, String memberNo) {
        if (memberNo != null) {
            return new Target(required(member(entity, store, memberNo)), memberNo,
                    BeautyAudit.facts("memberNo", memberNo), () -> { });
        }
        access.merchant(entity, store, actor, false);
        identities.authorize(entity, store, actor);
        return new Target(required(customer(appointment(entity, store, appointmentNo))), appointmentNo,
                BeautyAudit.facts("appointmentNo", appointmentNo), () -> { });
    }

    /** 技师：任务现在派给本人，而且还没做完。 */
    private Target task(String entity, String store, String workOrderNo, String taskNo) {
        var current = execution.requireSelf(entity, store);
        Supplier<BtyWorkOrder> mine = () -> {
            var task = tasks.selectForWorkOrder(entity, store, workOrderNo).stream()
                    .filter(row -> taskNo.equals(row.getTaskNo())).findFirst()
                    .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
            if (!BtyServiceTask.UNFINISHED.contains(task.getStatus()) || task.getExecutionSnapshot() == null
                    || !ServiceTaskWorkflowServiceImpl.assigned(db.json.readValue(task.getExecutionSnapshot(),
                            WorkOrderCoordinator.TaskExecutionSnapshot.class), task, current)) {
                throw BizException.of(ErrorCode.FORBIDDEN);
            }
            return orders.selectScoped(entity, store, workOrderNo);
        };
        var order = db.read(mine);
        var who = order.getIdentityKind() == null ? null
                : new VerifiedIdentity(order.getIdentityKind(), order.getIdentityRef());
        return new Target(required(known(who) ? who : null), workOrderNo, BeautyAudit.facts("workOrderNo", workOrderNo,
                "appointmentNo", order.getAppointmentNo(), "taskNo", taskNo), mine::get);
    }

    private BtyAppointment appointment(String entity, String store, String appointmentNo) {
        var root = db.root(entity, store, appointmentNo);
        if (root == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return root;
    }

    /** 预约上的顾客；没登记为空。 */
    private static VerifiedIdentity customer(BtyAppointment root) {
        if (root.getCustomerRef() != null) return new VerifiedIdentity("USER", root.getCustomerRef());
        var guest = new VerifiedIdentity("GUEST", root.getGuestRef());
        return known(guest) ? guest : null;
    }

    /** 会员的账号；会员没有顾客账号为空。 */
    private VerifiedIdentity member(String entity, String store, String memberNo) {
        try {
            return new VerifiedIdentity("USER", identities.customerMember(entity, store, memberNo));
        } catch (BizException failure) {
            if (failure.errorCode() != ErrorCode.NOT_FOUND) throw failure;
            return null;
        }
    }

    private static boolean known(VerifiedIdentity who) {
        return who != null && !("GUEST".equals(who.kind()) && ReceptionIdentity.anonymous(who.reference()));
    }

    /** 没登记的顾客没有地方可存。 */
    private static VerifiedIdentity required(VerifiedIdentity who) {
        if (who == null) throw BizException.of(ErrorCode.CONFLICT);
        return who;
    }

    private void audit(BeautyAudit.Action action, String entity, String store, Target target, long revision) {
        var facts = new HashMap<>(target.facts());
        facts.put("revision", revision);
        db.audit.record(action, entity, store, target.no(), null, facts);
    }

    private static CustomerAllergyVO view(Entry entry, Map<String, String> names, boolean canEdit,
            boolean canDelete) {
        if (entry == null) return CustomerAllergyVO.empty(CustomerAllergyVO.NONE, canEdit);
        if (entry.text() == null) return CustomerAllergyVO.empty(CustomerAllergyVO.UNAVAILABLE, false);
        return new CustomerAllergyVO(CustomerAllergyVO.RECORDED, entry.text(), entry.revision(), entry.updatedAt(),
                names.get(entry.updatedBy()), canEdit, canDelete);
    }

    private Map<String, String> names(String entity, Entry entry) {
        return entry == null ? Map.of() : names(entity, List.of(entry));
    }

    private Map<String, String> names(String entity, Collection<Entry> entries) {
        var actors = entries.stream().map(Entry::updatedBy).filter(Objects::nonNull).distinct().toList();
        return actors.isEmpty() ? Map.of() : DisplayNames.quietly("改提醒的人", Map.<String, String>of(),
                () -> merchants.getObject().staffDisplayNames(entity, actors));
    }
}
