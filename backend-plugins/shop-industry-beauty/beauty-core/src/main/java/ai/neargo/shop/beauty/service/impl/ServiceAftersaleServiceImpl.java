package ai.neargo.shop.beauty.service.impl;

import static ai.neargo.shop.beauty.service.impl.AppointmentPersistence.require;
import static ai.neargo.shop.beauty.service.impl.ServiceTaskWorkflowServiceImpl.requireFound;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.DelegatedIdentityContext;
import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.dto.ApproveServiceAftersaleReq;
import ai.neargo.shop.beauty.dto.CloseServiceAftersaleReq;
import ai.neargo.shop.beauty.dto.CreateServiceAftersaleReq;
import ai.neargo.shop.beauty.dto.RejectServiceAftersaleReq;
import ai.neargo.shop.beauty.dto.ServiceAftersaleActionReq;
import ai.neargo.shop.beauty.dto.ServiceAftersaleQuoteVO;
import ai.neargo.shop.beauty.dto.ServiceAftersaleVO;
import ai.neargo.shop.beauty.entity.BtyServiceAftersale;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.policy.ServiceExecutionAccess;
import ai.neargo.shop.beauty.service.ServiceAftersaleService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.CashStepPolicy;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.media.MediaStore;
import ai.neargo.shop.spi.approval.LightApprovalPort.Approval;
import ai.neargo.shop.spi.approval.LightApprovalPort;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.IndustryTerminalRefundPort;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 做过的服务项目退款或补做。申请与进度在 {@code bty_service_aftersale}，审批在轻量审批单，钱在零售；三处各写各的，中间断掉按
 * 售后单的进度接着做（TDD-美业售后与按量退 规则 6–13）。
 */
public final class ServiceAftersaleServiceImpl implements ServiceAftersaleService {
    private static final Logger log = LoggerFactory.getLogger(ServiceAftersaleServiceImpl.class);
    /** 审批单上的流程编码与对象类型。 */
    static final String SUBJECT = "BEAUTY_SERVICE_AFTERSALE";
    private static final String KEY_PREFIX = "BTSA";
    /** 零售退款明细里在刷卡机上退的那一类。 */
    private static final String CARD = "CARD";
    private static final int LIMIT = 100;
    private static final int RECOVERY_BATCH = 50;
    private static final Duration RECHECK = Duration.ofMinutes(1);
    private static final Duration IMAGE_TTL = Duration.ofMinutes(10);
    /** 零售明确不退、一分没动的；别的错当作结果不明，按同一个请求键再问。 */
    private static final Set<ErrorCode> REFUSALS = Set.of(ErrorCode.SV_PARTIAL_REFUND, ErrorCode.PAY_REFUND_EXCEEDS,
            ErrorCode.STORE_ORDER_STATE_INVALID, ErrorCode.AFTERSALE_AMOUNT_INVALID, ErrorCode.BAD_REQUEST);

    private final AppointmentPersistence db;
    private final AppointmentAccess access;
    private final ServiceExecutionAccess execution;
    private final BeautyMappers.WorkOrderMapper orders;
    private final BeautyMappers.ServiceTaskMapper tasks;
    private final BeautyMappers.TradeBindingMapper bindings;
    private final BeautyMappers.ServiceSubmissionMapper submissions;
    private final BeautyMappers.ServiceAftersaleMapper aftersales;
    private final ObjectProvider<IndustryStoreOrderPort> storeOrders;
    private final ObjectProvider<IndustryOrderRefundPort> refunds;
    private final ObjectProvider<IndustryTerminalRefundPort> terminalRefunds;
    private final ObjectProvider<LightApprovalPort> approvals;
    private final ObjectProvider<MediaStore> media;
    /** 独立进程里没有；用到时直接取，取不到就报错，不能当成不限步长。 */
    private final ObjectProvider<CashSteps> cashSteps;
    private final RedoAppointments redos;
    private final Clock clock;

    public ServiceAftersaleServiceImpl(AppointmentPersistence db, AppointmentAccess access,
            ServiceExecutionAccess execution, BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.ServiceTaskMapper tasks, BeautyMappers.TradeBindingMapper bindings,
            BeautyMappers.ServiceSubmissionMapper submissions, BeautyMappers.ServiceAftersaleMapper aftersales,
            ObjectProvider<IndustryStoreOrderPort> storeOrders, ObjectProvider<IndustryOrderRefundPort> refunds,
            ObjectProvider<IndustryTerminalRefundPort> terminalRefunds,
            ObjectProvider<LightApprovalPort> approvals, ObjectProvider<MediaStore> media,
            ObjectProvider<CashSteps> cashSteps, RedoAppointments redos, Clock clock) {
        this.db = db;
        this.access = access;
        this.execution = execution;
        this.orders = orders;
        this.tasks = tasks;
        this.bindings = bindings;
        this.submissions = submissions;
        this.aftersales = aftersales;
        this.storeOrders = storeOrders;
        this.refunds = refunds;
        this.terminalRefunds = terminalRefunds;
        this.approvals = approvals;
        this.media = media;
        this.cashSteps = cashSteps;
        this.redos = redos;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ 申请

    @Override
    public ServiceAftersaleQuoteVO quote(String entity, String store, String actor, String workOrder, String taskNo) {
        var task = task(entity, store, workOrder, taskNo);
        requireApplicant(entity, store, actor, task);
        requireServed(task);
        var sale = sale(entity, store, task);
        var rows = db.read(() -> ofTask(task));
        long refundable = sale == null ? 0 : sale.left(rows);
        long suggested = sale == null ? 0 : Math.min(refundable, CashStepPolicy.floor(
                BigDecimal.valueOf(sale.paid()).multiply(task.getVoidedQty())
                        .divide(task.getQty(), 0, RoundingMode.DOWN).longValueExact(),
                cashSteps.getObject().of(sale.currency())));
        return new ServiceAftersaleQuoteVO(workOrder, taskNo, task.getSkuNo(), task.getQty(), task.getDoneQty(),
                sale == null ? null : sale.currency(), sale == null ? 0 : sale.paid(), refundable, suggested,
                access.can(entity, store, actor, BizPerms.AFTERSALE),
                rows.stream().filter(ServiceAftersaleServiceImpl::blocking).map(BtyServiceAftersale::getAftersaleNo)
                        .findFirst().orElse(null));
    }

    @Override
    public ServiceAftersaleVO create(String entity, String store, String actor, CreateServiceAftersaleReq request,
            String requestKey) {
        access.current(actor);
        String keyHash = IdempotencyScope.requestHash("BEAUTY_AFTERSALE_KEY_V1", entity, store, actor, requestKey);
        String payloadHash = IdempotencyScope.requestHash("BEAUTY_AFTERSALE_V1", request.workOrderNo(),
                request.taskNo(), request.handling(), String.valueOf(request.amountMinor()), request.reason(),
                String.join("\n", request.images()));
        var row = db.read(() -> byKey(entity, store, keyHash, payloadHash));
        if (row == null) row = apply(entity, store, actor, request, keyHash, payloadHash);
        if (BtyServiceAftersale.APPLIED.equals(row.getStatus())) {
            var approval = submit(row, access.can(entity, store, actor, BizPerms.AFTERSALE));
            // 只接着做自己提了就生效的；等别人批的由批的人往下走，金额以他同意的为准
            if (approval.approved() && LightApprovalPort.MODE_AUTO.equals(approval.approvalMode())) {
                row = proceed(row, row.getAppliedAmount(), actor);
            }
        }
        return detail(row, actor);
    }

    private BtyServiceAftersale apply(String entity, String store, String actor, CreateServiceAftersaleReq request,
            String keyHash, String payloadHash) {
        var task = task(entity, store, request.workOrderNo(), request.taskNo());
        requireApplicant(entity, store, actor, task);
        requireServed(task);
        boolean refund = ServiceAftersaleVO.REFUND.equals(request.handling());
        String folder = String.join("/", entity, store, "aftersale", "");
        if (refund != (request.amountMinor() != null)
                || !request.images().stream().allMatch(key -> key.startsWith(folder) && !key.contains(".."))) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        var sale = refund ? sale(entity, store, task) : null;
        if (refund) requireAmount(sale, request.amountMinor());
        var now = now();
        return db.industryTx(() -> {
            // 同一张工单的申请、批准、重试排队，额度才不会两边各算各的
            requireFound(orders.selectScopedForUpdate(entity, store, request.workOrderNo()));
            var replay = byKey(entity, store, keyHash, payloadHash);
            if (replay != null) return replay;
            var rows = ofTask(task);
            if (rows.stream().anyMatch(ServiceAftersaleServiceImpl::blocking)) throw BeautyReasons.conflict(AFTERSALE_OPEN);
            if (refund && request.amountMinor() > sale.left(rows)) throw BeautyReasons.conflict(REFUND_EXCEEDS);
            var row = new BtyServiceAftersale();
            row.setTenantNo(BeautyTenant.NO);
            row.setEntityNo(entity);
            row.setStoreNo(store);
            row.setAftersaleNo(BizKey.next(KEY_PREFIX));
            row.setWorkOrderNo(request.workOrderNo());
            row.setTaskNo(request.taskNo());
            row.setStoreOrderNo(refund ? sale.storeOrderNo() : null);
            row.setHandling(request.handling());
            row.setReason(request.reason());
            row.setImages(db.json.writeValueAsString(request.images()));
            row.setStatus(BtyServiceAftersale.APPLIED);
            row.setCurrency(refund ? sale.currency() : null);
            row.setAppliedAmount(refund ? request.amountMinor() : 0L);
            row.setRefundAmount(0L);
            row.setRefundedAmount(0L);
            row.setRefundAttempt(0);
            row.setRequestKeyHash(keyHash);
            row.setPayloadHash(payloadHash);
            row.setVersion(0L);
            row.setDeleted(0);
            row.setCreatedBy(actor);
            row.setCreatedAt(now);
            row.setUpdatedBy(actor);
            row.setUpdatedAt(now);
            require(aftersales.insert(row) == 1);
            audit(BeautyAudit.Action.AFTERSALE_APPLY, row, row.getReason());
            return row;
        });
    }

    // ------------------------------------------------------------------ 审批

    @Override
    public ServiceAftersaleVO approve(String entity, String store, String actor, ApproveServiceAftersaleReq request) {
        requireHandler(entity, store, actor);
        var row = pending(entity, store, request.aftersaleNo(), request.expectedRevision());
        boolean refund = ServiceAftersaleVO.REFUND.equals(row.getHandling());
        if (refund != (request.amountMinor() != null)) throw BizException.of(ErrorCode.BAD_REQUEST);
        long amount = refund ? request.amountMinor() : 0;
        // 先核额度再批：批下去却退不了，申请人看到的是「已批准」
        if (refund) {
            var sale = sale(row);
            requireAmount(sale, amount);
            if (amount > db.read(() -> sale.left(others(row)))) throw BeautyReasons.conflict(REFUND_EXCEEDS);
        }
        var approval = submit(row, false);
        // 上一次批完就断了的：已批准，直接往下走
        if (!approval.approved()) decide(row, approval, actor, true, null);
        return detail(proceed(row, amount, actor), actor);
    }

    @Override
    public ServiceAftersaleVO reject(String entity, String store, String actor, RejectServiceAftersaleReq request) {
        requireHandler(entity, store, actor);
        var row = pending(entity, store, request.aftersaleNo(), request.expectedRevision());
        var approval = submit(row, false);
        if (!LightApprovalPort.REJECTED.equals(approval.status())) {
            decide(row, approval, actor, false, request.comment());
        }
        row.setStatus(BtyServiceAftersale.CLOSED);
        return detail(save(row, BtyServiceAftersale.APPLIED, actor, BeautyAudit.Action.AFTERSALE_REJECT,
                request.comment()), actor);
    }

    /** 送审；已送过的回原来那张。申请人始终是提售后的人。 */
    private Approval submit(BtyServiceAftersale row, boolean autoApproved) {
        return approvalPort().submit(new LightApprovalPort.Submit(BeautyTenant.NO, row.getEntityNo(), row.getStoreNo(),
                SUBJECT, SUBJECT, row.getAftersaleNo(), 0, row.getAppliedAmount(), row.getCurrency(),
                row.getHandling(), row.getReason(), row.getCreatedBy(), autoApproved, LightApprovalPort.VIA_APP, null));
    }

    private void decide(BtyServiceAftersale row, Approval approval, String actor, boolean approve, String comment) {
        if (LightApprovalPort.PENDING.equals(approval.status()) && actor.equals(row.getCreatedBy())) {
            throw BeautyReasons.conflict(OWN_APPLICATION);
        }
        approvalPort().decide(approval.approvalNo(),
                new LightApprovalPort.Decision(actor, approve, comment, LightApprovalPort.VIA_APP));
    }

    /** 批准之后：补做记待补做；退款先记退款中再调零售。 */
    private BtyServiceAftersale proceed(BtyServiceAftersale row, long amount, String actor) {
        if (ServiceAftersaleVO.REDO.equals(row.getHandling())) {
            row.setStatus(BtyServiceAftersale.REDO_PENDING);
            return save(row, BtyServiceAftersale.APPLIED, actor, BeautyAudit.Action.AFTERSALE_APPROVE, null);
        }
        row.setRefundAmount(amount);
        return refund(begin(row, BtyServiceAftersale.APPLIED, actor), actor);
    }

    // ------------------------------------------------------------------ 退款

    @Override
    public ServiceAftersaleVO retry(String entity, String store, String actor, ServiceAftersaleActionReq request) {
        requireHandler(entity, store, actor);
        var row = expected(entity, store, request, BtyServiceAftersale.REFUND_FAILED);
        if (movedOn(row, actor)) return detail(row, actor);
        return detail(refund(begin(row, BtyServiceAftersale.REFUND_FAILED, actor), actor), actor);
    }

    @Override
    public ServiceAftersaleVO close(String entity, String store, String actor, CloseServiceAftersaleReq request) {
        requireHandler(entity, store, actor);
        var row = expected(entity, store, new ServiceAftersaleActionReq(request.aftersaleNo(),
                request.expectedRevision()), BtyServiceAftersale.REFUND_FAILED);
        if (movedOn(row, actor)) return detail(row, actor);
        row.setStatus(BtyServiceAftersale.CLOSED);
        row.setCloseReason(request.reason());
        return detail(save(row, BtyServiceAftersale.REFUND_FAILED, actor, BeautyAudit.Action.AFTERSALE_CLOSE,
                request.reason()), actor);
    }

    /** 没退成的那笔可能后来又退成了，先问零售：不是没退成的，记下真实进度，回真。没有退款号的是当场拒绝，一分没动。 */
    private boolean movedOn(BtyServiceAftersale row, String actor) {
        if (row.getRefundNo() == null) return false;
        var view = refunds.getObject().get(row.getEntityNo(), row.getStoreNo(), row.getStoreOrderNo(),
                row.getRefundNo());
        if (IndustryOrderRefundPort.FAILED.equals(view.status())) return false;
        observe(row, view, actor, true);
        return true;
    }

    /** 锁住工单重核额度，记下这一次退款要用的键与退法；提交之后才调零售。 */
    private BtyServiceAftersale begin(BtyServiceAftersale row, String from, String actor) {
        var task = task(row.getEntityNo(), row.getStoreNo(), row.getWorkOrderNo(), row.getTaskNo());
        var sale = sale(row);
        db.industryTx(() -> {
            requireFound(orders.selectScopedForUpdate(row.getEntityNo(), row.getStoreNo(), row.getWorkOrderNo()));
            boolean again = row.getRefundAttempt() > 0;
            // 重试时不看行上剩多少：按份退的没退成，零售也已经把那一份记成退了
            var others = others(row);
            long left = sale == null ? 0 : again ? sale.leftAgain(others, row.getRefundedAmount())
                    : sale.left(others);
            if (row.getRefundAmount() - row.getRefundedAmount() > left) throw BeautyReasons.conflict(REFUND_EXCEEDS);
            row.setStatus(BtyServiceAftersale.REFUNDING);
            if (!again && task.getDoneQty().signum() == 0
                    && others.stream().noneMatch(ServiceAftersaleServiceImpl::refundFailed)) {
                row.setRefundBasis(BtyServiceAftersale.BASIS_LINE);
            } else if (!again || row.getRefundNo() != null) {
                row.setRefundBasis(BtyServiceAftersale.BASIS_AMOUNT);
            }
            row.setRefundAttempt(row.getRefundAttempt() + 1);
            row.setRefundNo(null);
            row.setFailureCode(null);
            row.setCheckedAt(now());
            write(row, from, actor);
            audit(again ? BeautyAudit.Action.AFTERSALE_RETRY : BeautyAudit.Action.AFTERSALE_APPROVE, row, null);
            return null;
        });
        return row;
    }

    /** 问零售：还没得到退款号的用原键发一次（可以重复），得到了的查结果。结果不明就停在退款中，等下次再问。 */
    private BtyServiceAftersale refund(BtyServiceAftersale row, String operator) {
        try {
            return observe(row, row.getRefundNo() != null ? refunds.getObject().get(row.getEntityNo(), row.getStoreNo(),
                    row.getStoreOrderNo(), row.getRefundNo()) : request(row, operator), operator, false);
        } catch (BizException refused) {
            if (row.getRefundNo() != null || !REFUSALS.contains(refused.errorCode())) return unknown(row, refused);
            if (refused.errorCode() == ErrorCode.AFTERSALE_AMOUNT_INVALID
                    && BtyServiceAftersale.BASIS_LINE.equals(row.getRefundBasis())) {
                // 同意退的和这一份的钱不一样，零售一分没退：改按金额退
                row.setRefundBasis(BtyServiceAftersale.BASIS_AMOUNT);
                return refund(save(row, BtyServiceAftersale.REFUNDING, operator), operator);
            }
            return failed(row, refused.errorCode().name(), operator);
        } catch (RuntimeException failure) {
            return unknown(row, failure);
        }
    }

    private BtyServiceAftersale unknown(BtyServiceAftersale row, RuntimeException failure) {
        log.warn("[beauty-aftersale] 售后 {} 的退款结果不明，等下次再问：{}", row.getAftersaleNo(), failure.toString());
        return find(row.getEntityNo(), row.getStoreNo(), row.getAftersaleNo());
    }

    private IndustryOrderRefundPort.View request(BtyServiceAftersale row, String operator) {
        List<IndustryOrderRefundPort.Line> lines = null;
        if (BtyServiceAftersale.BASIS_LINE.equals(row.getRefundBasis())) {
            lines = List.of(new IndustryOrderRefundPort.Line(requireFound(sale(row)).orderItemId(), 1));
        }
        return refunds.getObject().refund(new IndustryOrderRefundPort.Command(row.getEntityNo(), row.getStoreNo(),
                operator, row.getStoreOrderNo(), lines, row.getRefundAmount() - row.getRefundedAmount(),
                row.getReason(), row.getAftersaleNo() + "-" + row.getRefundAttempt()));
    }

    /** 把零售的结果记下来。已退的按「同意的 − 没退成的」算，重复看同一个结果不会多记。 */
    private BtyServiceAftersale observe(BtyServiceAftersale row, IndustryOrderRefundPort.View view, String actor,
            boolean retrying) {
        String from = row.getStatus();
        switch (view.status()) {
            case IndustryOrderRefundPort.SUCCEEDED -> {
                row.setStatus(BtyServiceAftersale.REFUNDED);
                row.setRefundedAmount(row.getRefundAmount());
                row.setFailureCode(null);
            }
            case IndustryOrderRefundPort.PROCESSING -> {
                if (!retrying && view.refundNo().equals(row.getRefundNo())) return row;
                row.setStatus(BtyServiceAftersale.REFUNDING);
            }
            case IndustryOrderRefundPort.FAILED -> {
                row.setStatus(BtyServiceAftersale.REFUND_FAILED);
                row.setRefundedAmount(row.getRefundAmount() - view.failedMinor());
                row.setFailureCode(view.legs().stream().map(IndustryOrderRefundPort.Leg::failCode)
                        .filter(Objects::nonNull).findFirst().orElse(null));
            }
            default -> {
                return failed(row, view.failCode(), actor);
            }
        }
        row.setRefundNo(view.refundNo());
        row.setCheckedAt(now());
        return save(row, from, actor);
    }

    private BtyServiceAftersale failed(BtyServiceAftersale row, String code, String actor) {
        String from = row.getStatus();
        row.setStatus(BtyServiceAftersale.REFUND_FAILED);
        row.setFailureCode(code);
        row.setCheckedAt(now());
        return save(row, from, actor);
    }

    /** 恢复任务一轮：退款中超过一分钟没看过的再问一次零售。一张失败不影响其余。必须在事务外调用。 */
    public StoreSaleCheckout.RecoveryRound recoverDue() {
        var due = db.read(() -> aftersales.selectList(Wrappers.<BtyServiceAftersale>lambdaQuery()
                .eq(BtyServiceAftersale::getTenantNo, BeautyTenant.NO)
                .eq(BtyServiceAftersale::getStatus, BtyServiceAftersale.REFUNDING)
                .le(BtyServiceAftersale::getCheckedAt, now().minus(RECHECK))
                .orderByAsc(BtyServiceAftersale::getCheckedAt).last("LIMIT " + RECOVERY_BATCH)));
        int advanced = 0, failed = 0;
        for (var row : due) {
            try {
                // 先记下这次看过，问不出结果也隔一分钟再来
                row.setCheckedAt(now());
                save(row, BtyServiceAftersale.REFUNDING, StoreSaleCheckout.SYSTEM);
                String operator = approvalPort().latest(BeautyTenant.NO, SUBJECT, row.getAftersaleNo())
                        .map(Approval::approverNo).orElse(StoreSaleCheckout.SYSTEM);
                if (!BtyServiceAftersale.REFUNDING.equals(refund(row, operator).getStatus())) advanced++;
            } catch (RuntimeException failure) {
                failed++;
                log.warn("[beauty-aftersale] 恢复售后 {} 失败：{}", row.getAftersaleNo(), failure.toString());
            }
        }
        return new StoreSaleCheckout.RecoveryRound(due.size(), advanced, failed);
    }

    // ------------------------------------------------------------------ 补做、查看

    @Override
    public ServiceAftersaleVO complete(String entity, String store, String actor, ServiceAftersaleActionReq request) {
        if (!access.canManage(entity, store, actor)) requireHandler(entity, store, actor);
        var row = expected(entity, store, request, BtyServiceAftersale.REDO_PENDING);
        // 排了预约的，做完那一项自动了结
        redos.requireFree(row);
        row.setStatus(BtyServiceAftersale.REDO_DONE);
        row.setRedoneAt(now());
        row.setRedoneBy(actor);
        return detail(save(row, BtyServiceAftersale.REDO_PENDING, actor, BeautyAudit.Action.AFTERSALE_REDO_DONE, null),
                actor);
    }

    @Override
    public List<ServiceAftersaleVO> list(String entity, String store, String actor, boolean open, String workOrder) {
        boolean all = seesAll(entity, store, actor);
        boolean handler = access.can(entity, store, actor, BizPerms.AFTERSALE);
        boolean money = handler || access.canViewOrders(entity, store, actor);
        var rows = db.read(() -> aftersales.selectList(Wrappers.<BtyServiceAftersale>lambdaQuery()
                .eq(BtyServiceAftersale::getTenantNo, BeautyTenant.NO)
                .eq(BtyServiceAftersale::getEntityNo, entity).eq(BtyServiceAftersale::getStoreNo, store)
                .eq(!all, BtyServiceAftersale::getCreatedBy, actor)
                .eq(workOrder != null, BtyServiceAftersale::getWorkOrderNo, workOrder)
                .in(open, BtyServiceAftersale::getStatus, BtyServiceAftersale.OPEN)
                .orderByDesc(BtyServiceAftersale::getId).last("LIMIT " + LIMIT)));
        if (rows.isEmpty()) return List.of();
        Map<String, BtyServiceTask> served = db.read(() -> tasks.selectList(Wrappers.<BtyServiceTask>lambdaQuery()
                        .eq(BtyServiceTask::getTenantNo, BeautyTenant.NO).eq(BtyServiceTask::getEntityNo, entity)
                        .in(BtyServiceTask::getTaskNo, rows.stream().map(BtyServiceAftersale::getTaskNo).toList())))
                .stream().collect(Collectors.toMap(BtyServiceTask::getTaskNo, task -> task));
        var holding = redos.holding(entity, rows);
        return rows.stream().map(row -> view(row, served.get(row.getTaskNo()), actor, handler, money,
                images(row, false), null, List.of(), holding.get(row.getAftersaleNo()))).toList();
    }

    @Override
    public ServiceAftersaleVO get(String entity, String store, String actor, String aftersaleNo) {
        boolean all = seesAll(entity, store, actor);
        var row = find(entity, store, aftersaleNo);
        if (!all && !actor.equals(row.getCreatedBy())) throw BizException.of(ErrorCode.NOT_FOUND);
        // 有退款号的只查不发；没有的等恢复任务用原来的操作人补发
        if (BtyServiceAftersale.REFUNDING.equals(row.getStatus()) && row.getRefundNo() != null) {
            row = refund(row, StoreSaleCheckout.SYSTEM);
        }
        return detail(row, actor);
    }

    private ServiceAftersaleVO detail(BtyServiceAftersale row, String actor) {
        var approval = approvalPort().latest(BeautyTenant.NO, SUBJECT, row.getAftersaleNo())
                .map(a -> new ServiceAftersaleVO.Approval(a.status(), a.decidedAt(), a.comment()))
                .orElse(new ServiceAftersaleVO.Approval(LightApprovalPort.PENDING, null, null));
        boolean handler = access.can(row.getEntityNo(), row.getStoreNo(), actor, BizPerms.AFTERSALE);
        return view(row, task(row.getEntityNo(), row.getStoreNo(), row.getWorkOrderNo(), row.getTaskNo()), actor,
                handler, handler || access.canViewOrders(row.getEntityNo(), row.getStoreNo(), actor),
                images(row, true), approval, legs(row),
                redos.holding(row.getEntityNo(), List.of(row)).get(row.getAftersaleNo()));
    }

    /** 最近一次退款的各笔；零售暂时查不到时为空。 */
    private List<ServiceAftersaleVO.RefundLeg> legs(BtyServiceAftersale row) {
        if (row.getRefundNo() == null) return List.of();
        List<IndustryOrderRefundPort.Leg> legs;
        try {
            legs = refunds.getObject().get(row.getEntityNo(), row.getStoreNo(), row.getStoreOrderNo(),
                    row.getRefundNo()).legs();
        } catch (RuntimeException unavailable) {
            log.warn("[beauty-aftersale] 售后 {} 的退款明细暂时查不到：{}", row.getAftersaleNo(),
                    unavailable.toString());
            return List.of();
        }
        return legs(legs, legs.stream().anyMatch(leg -> CARD.equals(leg.kind())) ? attempts(row) : List.of());
    }

    /** 刷卡退款的申请号只为接着做，拿不到不影响看钱退到哪了。 */
    private List<IndustryTerminalRefundPort.Attempt> attempts(BtyServiceAftersale row) {
        var port = terminalRefunds.getIfAvailable();
        if (port == null) return List.of();
        try {
            return port.attempts(row.getEntityNo(), row.getStoreNo(), row.getStoreOrderNo(), row.getRefundNo());
        } catch (RuntimeException unavailable) {
            log.warn("[beauty-aftersale] 售后 {} 的刷卡退款申请暂时查不到：{}", row.getAftersaleNo(),
                    unavailable.toString());
            return List.of();
        }
    }

    /** 申请按收款单号对上那一笔；对不上的不给申请号。 */
    static List<ServiceAftersaleVO.RefundLeg> legs(List<IndustryOrderRefundPort.Leg> legs,
            List<IndustryTerminalRefundPort.Attempt> attempts) {
        return legs.stream().map(leg -> {
            var attempt = attempts.stream().filter(each -> CARD.equals(leg.kind()) && leg.payOrderNo() != null
                    && leg.payOrderNo().equals(each.payOrderNo())).findFirst();
            return new ServiceAftersaleVO.RefundLeg(leg.kind(), leg.paymentMethod(), leg.amountMinor(),
                    leg.outcome(), leg.payOrderNo(),
                    attempt.map(IndustryTerminalRefundPort.Attempt::refundAttemptNo).orElse(null),
                    attempt.map(IndustryTerminalRefundPort.Attempt::status).orElse(null));
        }).toList();
    }

    /** @param money 能看全店售后的金额；自己提的总看得到 */
    static ServiceAftersaleVO view(BtyServiceAftersale row, BtyServiceTask task, String actor, boolean handler,
            boolean money, List<ServiceAftersaleVO.Image> images, ServiceAftersaleVO.Approval approval,
            List<ServiceAftersaleVO.RefundLeg> legs, String redoAppointment) {
        boolean mine = actor.equals(row.getCreatedBy());
        boolean priced = money || mine;
        return new ServiceAftersaleVO(row.getAftersaleNo(), row.getVersion(), row.getWorkOrderNo(), row.getTaskNo(),
                task.getSkuNo(), task.getQty(), task.getDoneQty(), row.getStoreOrderNo(), row.getHandling(),
                row.getStatus(), row.getReason(), images, row.getCurrency(), priced ? row.getAppliedAmount() : null,
                priced ? row.getRefundAmount() : null, priced ? row.getRefundedAmount() : null, row.getFailureCode(),
                row.getCloseReason(), instant(row.getCreatedAt()), mine, handler, approval,
                priced ? legs : List.of(), instant(row.getRedoneAt()), redoAppointment);
    }

    private List<ServiceAftersaleVO.Image> images(BtyServiceAftersale row, boolean signed) {
        var store = signed ? media.getIfAvailable() : null;
        return List.of(db.json.readValue(row.getImages(), String[].class)).stream()
                .map(key -> new ServiceAftersaleVO.Image(key, store == null ? null : store.signedUrl(key, IMAGE_TTL)))
                .toList();
    }

    // ------------------------------------------------------------------ 这一项付了多少、还能退多少

    /**
     * 这一项所在的零售订单行，事务外读。
     *
     * @param paid     这一项实付：行实付 ÷ 份数，向下取到能退的最小单位
     * @param lineLeft 这一行实付减去按份已退的
     * @param left     整张单还能退的
     */
    record Sale(String storeOrderNo, long orderItemId, String currency, long paid, long lineLeft, long left) {
        /** @param rows 占着这一项额度的售后 */
        long left(List<BtyServiceAftersale> rows) {
            long unheld = leftAgain(rows, 0);
            // 按份退的没退成，零售也已经把那一份记成退了：这一行剩多少不能信
            return rows.stream().anyMatch(ServiceAftersaleServiceImpl::refundFailed) ? unheld
                    : Math.min(unheld, lineLeft);
        }

        /** @param own 自己这张售后已经退掉的 */
        long leftAgain(List<BtyServiceAftersale> rows, long own) {
            return Math.max(0, Math.min(left, paid - own - rows.stream().mapToLong(BtyServiceAftersale::held).sum()));
        }
    }

    private Sale sale(BtyServiceAftersale row) {
        return sale(row.getEntityNo(), row.getStoreNo(),
                task(row.getEntityNo(), row.getStoreNo(), row.getWorkOrderNo(), row.getTaskNo()));
    }

    /** 没绑过订单、订单还没付的为空。 */
    private Sale sale(String entity, String store, BtyServiceTask task) {
        var binding = db.read(() -> bindings.selectCurrentForWorkOrder(entity, store, task.getWorkOrderNo())).stream()
                .filter(bound -> task.getTaskNo().equals(bound.getTaskNo())).findFirst().orElse(null);
        if (binding == null) return null;
        var row = db.read(() -> submissions.selectScoped(entity, store, binding.getSubmissionNo()));
        if (row == null || !Set.of(TradeState.PAID, TradeState.REFUNDED).contains(row.getTradeState())) return null;
        var order = storeOrders.getObject().get(entity, store, row.getStoreOrderNo());
        boolean quoted = StoreSaleCheckout.frozen(db, row).pricing() != null;
        String line = quoted ? PricedCheckout.componentRef(task.getTaskNo()) : binding.getSourceLineRef();
        var item = refunds.getObject().items(entity, store, row.getStoreOrderNo()).stream()
                .filter(i -> line.equals(quoted ? i.sourceComponentRef() : i.sourceBatchNo())).findFirst()
                .orElseThrow(() -> new IllegalStateException("Retail order misses task " + task.getTaskNo()));
        return new Sale(row.getStoreOrderNo(), item.orderItemId(), order.currency(),
                CashStepPolicy.floor(item.paidMinor() / item.quantity(),
                        cashSteps.getObject().of(order.currency())),
                item.paidMinor() - item.refundedMinor(),
                IndustryStoreOrderPort.View.PAID.equals(order.status()) ? order.paidMinor() - order.refundedMinor() : 0);
    }

    private void requireAmount(Sale sale, long amount) {
        if (sale == null) throw BeautyReasons.conflict(REFUND_EXCEEDS);
        if (!cashSteps.getObject().onStep(amount, sale.currency())) throw BizException.of(ErrorCode.BAD_REQUEST);
    }

    // ------------------------------------------------------------------ 权限与共用

    /** 开过工、已经了结的才能提：还在做的先完工或提前结束，没开工的走撤项或只退一项。 */
    private static void requireServed(BtyServiceTask task) {
        if (task.getStartedAt() == null || BtyServiceTask.UNFINISHED.contains(task.getStatus())) {
            throw BeautyReasons.conflict(TASK_UNFINISHED);
        }
    }

    /** 能管预约的、能处理售后的可以给任何一项提；技师只能给自己做的提。 */
    private void requireApplicant(String entity, String store, String actor, BtyServiceTask task) {
        if (access.canManage(entity, store, actor) || access.can(entity, store, actor, BizPerms.AFTERSALE)) return;
        DelegatedIdentityContext.current(actor);
        var snapshot = db.json.readValue(task.getExecutionSnapshot(), WorkOrderCoordinator.TaskExecutionSnapshot.class);
        if (!ServiceTaskWorkflowServiceImpl.assigned(snapshot, task, execution.requireSelf(entity, store))) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
    }

    private void requireHandler(String entity, String store, String actor) {
        if (!access.can(entity, store, actor, BizPerms.AFTERSALE)) throw BizException.of(ErrorCode.FORBIDDEN);
    }

    /** 看不看得到全店的；看不到的要是本店技师，只给他自己提的。 */
    private boolean seesAll(String entity, String store, String actor) {
        if (access.canManage(entity, store, actor) || access.can(entity, store, actor, BizPerms.AFTERSALE)
                || access.can(entity, store, actor, BizPerms.BOOKING_VIEW)) return true;
        DelegatedIdentityContext.current(actor);
        execution.requireSelf(entity, store);
        return false;
    }

    private LightApprovalPort approvalPort() {
        var port = approvals.getIfAvailable();
        if (port == null) throw BeautyReasons.of(ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE);
        return port;
    }

    private BtyServiceTask task(String entity, String store, String workOrder, String taskNo) {
        return db.read(() -> tasks.selectForWorkOrder(entity, store, workOrder)).stream()
                .filter(t -> taskNo.equals(t.getTaskNo())).findFirst()
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
    }

    private BtyServiceAftersale find(String entity, String store, String aftersaleNo) {
        return requireFound(db.read(() -> aftersales.selectOne(Wrappers.<BtyServiceAftersale>lambdaQuery()
                .eq(BtyServiceAftersale::getTenantNo, BeautyTenant.NO).eq(BtyServiceAftersale::getEntityNo, entity)
                .eq(BtyServiceAftersale::getStoreNo, store).eq(BtyServiceAftersale::getAftersaleNo, aftersaleNo))));
    }

    private BtyServiceAftersale pending(String entity, String store, String aftersaleNo, long revision) {
        return expected(entity, store, new ServiceAftersaleActionReq(aftersaleNo, revision),
                BtyServiceAftersale.APPLIED);
    }

    private BtyServiceAftersale expected(String entity, String store, ServiceAftersaleActionReq request,
            String status) {
        var row = find(entity, store, request.aftersaleNo());
        require(status.equals(row.getStatus()) && row.getVersion() == request.expectedRevision());
        return row;
    }

    private BtyServiceAftersale byKey(String entity, String store, String keyHash, String payloadHash) {
        var row = aftersales.selectOne(Wrappers.<BtyServiceAftersale>lambdaQuery()
                .eq(BtyServiceAftersale::getTenantNo, BeautyTenant.NO).eq(BtyServiceAftersale::getEntityNo, entity)
                .eq(BtyServiceAftersale::getStoreNo, store).eq(BtyServiceAftersale::getRequestKeyHash, keyHash));
        require(row == null || payloadHash.equals(row.getPayloadHash()));
        return row;
    }

    private List<BtyServiceAftersale> ofTask(BtyServiceTask task) {
        return ofTask(task.getEntityNo(), task.getWorkOrderNo(), task.getTaskNo());
    }

    private List<BtyServiceAftersale> others(BtyServiceAftersale row) {
        return ofTask(row.getEntityNo(), row.getWorkOrderNo(), row.getTaskNo()).stream()
                .filter(other -> !other.getAftersaleNo().equals(row.getAftersaleNo())).toList();
    }

    private List<BtyServiceAftersale> ofTask(String entity, String workOrder, String taskNo) {
        return aftersales.selectList(Wrappers.<BtyServiceAftersale>lambdaQuery()
                .eq(BtyServiceAftersale::getTenantNo, BeautyTenant.NO).eq(BtyServiceAftersale::getEntityNo, entity)
                .eq(BtyServiceAftersale::getWorkOrderNo, workOrder).eq(BtyServiceAftersale::getTaskNo, taskNo));
    }

    private static boolean blocking(BtyServiceAftersale row) {
        return BtyServiceAftersale.BLOCKING.contains(row.getStatus());
    }

    /** 向零售退过、没退成的：等着处理，或已经不再处理。 */
    static boolean refundFailed(BtyServiceAftersale row) {
        return row.getRefundAttempt() > 0 && (BtyServiceAftersale.REFUND_FAILED.equals(row.getStatus())
                || BtyServiceAftersale.CLOSED.equals(row.getStatus()));
    }

    /** 问出来的结果，不是谁做的动作，不记审计。 */
    private BtyServiceAftersale save(BtyServiceAftersale row, String from, String actor) {
        return save(row, from, actor, null, null);
    }

    private BtyServiceAftersale save(BtyServiceAftersale row, String from, String actor, BeautyAudit.Action action,
            String reason) {
        db.industryTx(() -> {
            write(row, from, actor);
            if (action != null) audit(action, row, reason);
            return null;
        });
        return row;
    }

    private void audit(BeautyAudit.Action action, BtyServiceAftersale row, String reason) {
        db.audit.record(action, row.getEntityNo(), row.getStoreNo(), row.getWorkOrderNo(), reason,
                BeautyAudit.facts("workOrderNo", row.getWorkOrderNo(), "taskNo", row.getTaskNo(),
                        "aftersaleNo", row.getAftersaleNo(), "handling", row.getHandling(),
                        "currency", row.getCurrency(), "appliedMinor", row.getAppliedAmount(),
                        "refundMinor", row.getRefundAmount(), "refundedMinor", row.getRefundedAmount()));
    }

    private void write(BtyServiceAftersale row, String from, String actor) {
        require(aftersales.advance(row, from, actor, now()) == 1);
        row.setVersion(row.getVersion() + 1);
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant().truncatedTo(ChronoUnit.MILLIS), ZoneOffset.UTC);
    }

    private static Instant instant(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC);
    }
}
