package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.dto.AppointmentAssignmentReq;
import ai.neargo.shop.beauty.dto.AppointmentChangePreviewVO;
import ai.neargo.shop.beauty.dto.AppointmentDetailVO;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.dto.AppointmentPaymentLinkVO;
import ai.neargo.shop.beauty.dto.AppointmentPaymentVO;
import ai.neargo.shop.beauty.dto.AppointmentPlanItemVO;
import ai.neargo.shop.beauty.dto.AppointmentPreviewVO;
import ai.neargo.shop.beauty.dto.AppointmentQuery;
import ai.neargo.shop.beauty.dto.AppointmentSummaryVO;
import ai.neargo.shop.beauty.dto.AppointmentVO;
import ai.neargo.shop.beauty.dto.CancelAppointmentReq;
import ai.neargo.shop.beauty.dto.CancellationVO;
import ai.neargo.shop.beauty.dto.ChangeAppointmentReq;
import ai.neargo.shop.beauty.dto.CreateAppointmentReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.MyAppointmentDetailVO;
import ai.neargo.shop.beauty.dto.MyAppointmentQuery;
import ai.neargo.shop.beauty.dto.MyAppointmentVO;
import ai.neargo.shop.beauty.dto.NoShowVO;
import ai.neargo.shop.beauty.dto.OpenAppointmentWorkOrderReq;
import ai.neargo.shop.beauty.dto.PreviewAppointmentChangeReq;
import ai.neargo.shop.beauty.dto.PreviewAppointmentReq;
import ai.neargo.shop.beauty.dto.PreviewMyAppointmentChangeReq;
import ai.neargo.shop.beauty.dto.PreviewMyAppointmentReq;
import ai.neargo.shop.beauty.dto.PublishStorePolicyVersionReq.Policy;
import ai.neargo.shop.beauty.dto.RecordNoShowReq;
import ai.neargo.shop.beauty.dto.RegisterAppointmentCustomerReq;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.entity.BtyAppointmentArrangement;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.policy.ReceptionAccess;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.idem.IdempotencyScope;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;

/** Public appointment use cases derive scope from live actors and persisted previews, never a client frozen plan. */
public final class AppointmentServiceImpl implements AppointmentService {
    private static final Logger LOG = LoggerFactory.getLogger(AppointmentServiceImpl.class);
    private final AppointmentPersistence db;
    private final AppointmentAccess access;
    private final AppointmentMatching matching;
    private final AppointmentPreparation preparations;
    private final AppointmentCoordinator coordinator;
    private final ReceptionAccess receptionAccess;
    private final WorkOrderCoordinator workOrders;
    private final AppointmentBoardReader board;
    private final RedoAppointments redos;
    private final StoreCapabilities capabilities;
    public AppointmentServiceImpl(AppointmentPersistence db, AppointmentAccess access, AppointmentMatching matching,
            AppointmentPreparation preparations, AppointmentCoordinator coordinator,
                    ReceptionAccess receptionAccess,
            WorkOrderCoordinator workOrders, AppointmentBoardReader board, RedoAppointments redos,
            StoreCapabilities capabilities) {
        this.db = db; this.access = access; this.matching = matching;
        this.preparations = preparations; this.coordinator = coordinator; this.receptionAccess = receptionAccess;
        this.workOrders = workOrders; this.board = board; this.redos = redos;
        this.capabilities = capabilities;
    }
    /** 预约线上付（TDD-美业结账改走零售门店订单 S10）：零售门店订单可用时才有；没有时预约只能到店付。 */
    private StoreSaleCheckout storeSales;
    @Autowired(required = false)
    public void setStoreSales(StoreSaleCheckout storeSales) { this.storeSales = storeSales; }
    @Override
    public WorkOrderVO openWorkOrderFromAppointment(String entity, String store, String actor, String appointment,
            OpenAppointmentWorkOrderReq req, String key) {
        return workOrders.openFromAppointment(entity, store, actor, appointment, req, key, "BAPI-052");
    }
    @Override
    public AppointmentPreviewVO previewAppointment(String entity, String store, String actor, PreviewAppointmentReq
            req) {
        access.merchant(entity, store, actor, true);
        AppointmentPersistence.require(store.equals(req.storeNo()));
        var scope = matching.scope(store); AppointmentPersistence.require(entity.equals(scope.entityNo()));
        if (req.aftersaleNo() != null) {
            var redo = redos.schedulable(entity, store, req.aftersaleNo());
            redo.requireOnly(req.items().stream().map(AppointmentItemReq::skuNo).toList(),
                    req.items().stream().mapToInt(AppointmentItemReq::qty).sum());
            return preparations.save(matching.match(scope, false, req.items(), req.requestedAssignments(),
                    req.requestedPersonnelNo(), req.startAt(), null, true), redo.customer());
        }
        return preparations.save(matching.match(scope, false, req.items(), req.requestedAssignments(),
                req.requestedPersonnelNo(), req.startAt()), req.customerRef(), req.guestNo(), req.memberNo(), null, 0);
    }
    @Override
    public AppointmentPreviewVO previewMyAppointment(String user, PreviewMyAppointmentReq req) {
        access.consumer(user);
        return preparations.save(matching.match(matching.scope(req.storeNo()), true, req.items(), List.of(),
                req.requestedPersonnelNo(), req.startAt()), user, null, 0);
    }
    @Override
    public AppointmentVO createAppointment(String entity, String store, String actor, CreateAppointmentReq req,
            String key) {
        access.merchant(entity, store, actor, true);
        var p = db.preview(req.previewNo());
        AppointmentPersistence.require(entity.equals(p.getEntityNo()) && store.equals(p.getStoreNo()));
        preparations.own(p);
        if (req.guestNo() != null || req.memberNo() != null) { receptionAccess.customer(entity, store, actor); }
        financial(req.sourceRefs(), req.consentRef());
        String request = db.json.writeValueAsString(req);
        var prior = preparations.find(entity, store, "CREATE", key, IdempotencyScope.requestHash("CREATE", request));
        if (prior != null) { return outcome(coordinator.advance(prior.operationNo())); }
        // Only a new request may bind the preview to the currently observed guest/customer identity.
        if (req.aftersaleNo() == null) {
            preparations.customer(p, req.customerRef(), req.guestNo(), req.memberNo());
            return create(req.previewNo(), req.sourceRefs(), req.consentRef(), key, request, root -> { });
        }
        var redo = redos.schedulable(entity, store, req.aftersaleNo());
        var planned = db.json.readValue(p.getSnapshot(), AppointmentMatching.Snapshot.class).items();
        redo.requireOnly(planned.stream().map(AppointmentPlanItemVO::skuNo).toList(), planned.size());
        preparations.customer(p, redo.customer());
        return create(req.previewNo(), req.sourceRefs(), req.consentRef(), key, request,
                root -> redos.schedule(redo, root, actor));
    }
    @Override
    public MyAppointmentVO createMyAppointment(String user, CreateMyAppointmentReq req, String key) {
        access.consumer(user);
        if (req.online() && storeSales == null) { throw BizException.of(ErrorCode.BAD_REQUEST); }
        var created = create(req.previewNo(), req.sourceRefs(), req.consentRef(), key, db.json.writeValueAsString(req),
                root -> { });
        if (!req.online()) { return mine(created); }
        // 规则 9：建约已提交；事务外建门店订单，失败不回滚预约（送审行留着等恢复，H5「去付款」也会补建）
        var root = db.root(created.appointmentNo());
        if (BtyAppointment.CONFIRMED.equals(root.getStatus())) {
            try {
                storeSales.placeForAppointment(root.getEntityNo(), root.getStoreNo(), root.getAppointmentNo(), user);
            } catch (RuntimeException failure) {
                LOG.warn("[beauty-store-sale] 预约 {} 线上付建单失败，等恢复或去付款时补建：{}", root.getAppointmentNo(),
                        failure.toString());
            }
        }
        return mine(created).withPayment(payment(root));
    }
    @Override
    public AppointmentPaymentLinkVO payMyAppointment(String user, String number, String key) {
        access.consumer(user); var root = owned(number, true);
        if (redos.aftersaleOf(root.getEntityNo(), number) != null) {
            throw BeautyReasons.conflict(BeautyReasons.REDO_FREE);
        }
        if (storeSales == null) { throw BeautyReasons.of(ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE); }
        if (!capabilities.enabled(root.getEntityNo(), root.getStoreNo(), Policy.CUSTOMER_PAY)) {
            throw BeautyReasons.conflict(BeautyReasons.CUSTOMER_PAY_OFF);
        }
        return storeSales.link(root.getEntityNo(), root.getStoreNo(), root.getAppointmentNo(), user, key);
    }
    /** 这些预约里，顾客能自己线上付的门店：（主体，门店）。 */
    private Set<List<String>> payable(List<BtyAppointment> roots) {
        return storeSales == null ? Set.of() : capabilities.enabledAmong(roots.stream()
                .map(root -> List.of(root.getEntityNo(), root.getStoreNo())).toList(), Policy.CUSTOMER_PAY);
    }
    /** 只读：预约挂着的门店订单（最近一代线上付送审行）；没有为 null。 */
    private AppointmentPaymentVO payment(BtyAppointment root) {
        return payments(List.of(root)).get(root.getAppointmentNo());
    }
    private Map<String, AppointmentPaymentVO> payments(List<BtyAppointment> roots) {
        return storeSales == null ? Map.of() : storeSales.payments(roots);
    }
    private StoreSaleCheckout.Prepay prepay(BtyAppointment root) {
        return storeSales == null ? null
                : storeSales.activePrepay(root.getEntityNo(), root.getStoreNo(), root.getAppointmentNo());
    }
    /** 改约换没换项目：按项目（SKU 与数量）比当前生效版与新预览，与顺序、时间、技师无关。 */
    private boolean itemsChanged(BtyAppointment root, BtyAppointmentArrangement preview) {
        var current = snapshot(root);
        var next = db.json.readValue(preview.getSnapshot(), AppointmentMatching.Snapshot.class);
        return current == null || !items(current).equals(items(next));
    }
    /** 已经付过款、这次只改时间或技师：后来标成 0 元也照改。 */
    private boolean paidFor(BtyAppointment root, List<AppointmentItemReq> next) {
        var asked = next.stream().flatMap(item -> Collections.nCopies(item.qty(), item.skuNo() + ":1").stream())
                .sorted().toList();
        if (!items(snapshot(root)).equals(asked)) { return false; }
        var prepay = prepay(root);
        return prepay != null && prepay.paid();
    }
    private static List<String> items(AppointmentMatching.Snapshot snapshot) {
        return snapshot.items().stream().map(item -> item.skuNo() + ":" + item.qty()).sorted().toList();
    }
    /** 已付的预约单：H5 不能取消或改项目（规则 12），门店在 Pocket 退款；门店操作照常（退款由门店办）。 */
    private static void requireUnpaidForConsumer(StoreSaleCheckout.Prepay prepay) {
        if (prepay != null && prepay.paid() && SecurityUtils.requireUser().isConsumer()) {
            throw BeautyReasons.conflict(StoreSaleCheckout.APPOINTMENT_PAID_CONTACT_STORE);
        }
    }
    /** {@code booked}：占到时段后，在同一个事务里再做的。 */
    private AppointmentVO create(String preview, List<String> refs, String consent, String key, String request,
            Consumer<BtyAppointment> booked) {
        financial(refs, consent);
        var p = db.preview(preview); preparations.own(p);
        // 只收新约的预览（基于预约单版本 0；改约预览基于的版本至少是 1）。不看预约单号：确认后草稿升为生效版、
        // 已写上预约单号，同键重放仍要走到下面的防重（TDD §2.6 第 4–6 项，步 4-3）
        AppointmentPersistence.require(p.getBasedOnRevision() != null && p.getBasedOnRevision() == 0);
        var op = preparations.prepare(p, null, 0, "CREATE", key, IdempotencyScope.requestHash("CREATE", request),
                db.json.writeValueAsString(Map.of("previewNo", preview)), booked);
        return outcome(op);
    }
    @Override
    public AppointmentChangePreviewVO previewAppointmentChange(String entity, String store, String actor,
            String number, PreviewAppointmentChangeReq req) {
        var root = merchantRoot(entity, store, actor, number, true);
        return changePreview(root, req.expectedRevision(), req.items(), req.startAt(), req.assignments(), null, false,
                Boolean.TRUE.equals(req.designationStated()));
    }
    @Override
    public AppointmentChangePreviewVO previewMyAppointmentChange(String user, String number,
            PreviewMyAppointmentChangeReq req) {
        access.consumer(user); var root = owned(number, true);
        return changePreview(root, req.expectedRevision(), req.items(), req.startAt(), List.of(),
                req.requestedPersonnelNo(), true, false);
    }
    /** @param designationStated 顾客指定全按这次说的，没说的不沿用原来的 */
    private AppointmentChangePreviewVO changePreview(BtyAppointment root, Long expected, List<AppointmentItemReq> items,
            OffsetDateTime start, List<AppointmentAssignmentReq> assignments, String person, boolean publicOnly,
            boolean designationStated) {
        revision(root, expected);
        AppointmentPersistence.require(db.currentRevision(root) != null && BtyAppointment.CONFIRMED.equals(root.getStatus()));
        boolean redo = redos.aftersaleOf(root.getEntityNo(), root.getAppointmentNo()) != null;
        if (redo && !items(snapshot(root)).equals(
                items.stream().map(item -> item.skuNo() + ":" + item.qty()).toList())) {
            throw BeautyReasons.conflict(BeautyReasons.REDO_ITEMS_FIXED);
        }
        var match = matching.match(matching.scope(root.getStoreNo()), publicOnly, items, assignments, person, start,
                coordinator.replacement(root), redo || paidFor(root, items));
        var preview = preparations.save(designationStated ? match.designationStated() : match, root.getCustomerRef(),
                root, expected);
        return new AppointmentChangePreviewVO(preview.previewNo(), expected, preview);
    }
    @Override
    public AppointmentVO changeAppointment(String entity, String store, String actor, String number,
            ChangeAppointmentReq req, String key) {
        return change(merchantRoot(entity, store, actor, number, true), req, key);
    }
    @Override
    public MyAppointmentVO changeMyAppointment(String user, String number, ChangeAppointmentReq req, String key) {
        access.consumer(user); return mine(change(owned(number, true), req, key));
    }
    private AppointmentVO change(BtyAppointment root, ChangeAppointmentReq req, String key) {
        financial(List.of(), req.consentRef());
        String hash = IdempotencyScope.requestHash("CHANGE", root.getAppointmentNo(), db.json.writeValueAsString(req));
        var prior = preparations.find(root.getEntityNo(), root.getStoreNo(), "CHANGE", key, hash);
        if (prior != null) { return outcome(coordinator.advance(prior.operationNo())); }
        revision(root, req.expectedRevision()); AppointmentPersistence.require(BtyAppointment.CONFIRMED.equals(root.getStatus()));
        var preview = db.preview(req.previewNo()); preparations.own(preview);
        AppointmentPersistence.require(root.getAppointmentNo().equals(preview.getAppointmentNo())
                && req.expectedRevision().equals(preview.getBasedOnRevision()));
        // 规则 12：改项目时，未付的预约单先取消（收款进行中回 PAYMENT_IN_PROGRESS，什么都不改）；改时间、技师照常
        var prepay = prepay(root);
        boolean replace = prepay != null && itemsChanged(root, preview);
        if (replace) { requireUnpaidForConsumer(prepay); }
        boolean reversed = replace && !prepay.paid() && storeSales.reverseAppointment(root.getEntityNo(),
                root.getStoreNo(), root.getAppointmentNo(), StoreSaleCheckout.APPOINTMENT_CHANGED, false);
        var op = preparations.prepare(preview, root, req.expectedRevision(), "CHANGE", key, hash,
                db.json.writeValueAsString(req));
        if (reversed) {
            // 按改后的项目再建一张（新代次）；改约被拒时预约仍是原项目，照原项目建
            try {
                storeSales.placeForAppointment(root.getEntityNo(), root.getStoreNo(), root.getAppointmentNo(),
                        prepay.buyerUserNo());
            } catch (RuntimeException failure) {
                LOG.warn("[beauty-store-sale] 预约 {} 改项目后重建门店订单失败，去付款时补建：{}", root.getAppointmentNo(),
                        failure.toString());
            }
        }
        return outcome(op);
    }
    @Override
    public CancellationVO cancelAppointment(String entity, String store, String actor, String number,
            CancelAppointmentReq req, String key) {
        return cancel(merchantRoot(entity, store, actor, number, true), req, key, false, null);
    }
    @Override
    public CancellationVO cancelMyAppointment(String user, String number, CancelAppointmentReq req, String key) {
        access.consumer(user); return cancel(owned(number, true), req, key, false, null);
    }
    @Override
    public NoShowVO recordNoShow(String entity, String store, String actor, String number,
            RecordNoShowReq req, String key) {
        var root = merchantRoot(entity, store, actor, number, true);
        if (root.getStartAt().isAfter(AppointmentPersistence.now())) {
            throw BeautyReasons.conflict(BeautyReasons.APPOINTMENT_NOT_STARTED);
        }
        var result = cancel(root, new CancelAppointmentReq(req.expectedRevision(), req.reason()), key, true,
                db.json.writeValueAsString(req));
        return new NoShowVO(result.appointmentNo(), result.revision(), result.status(), result.operationNo(),
                result.operationState());
    }
    private CancellationVO cancel(BtyAppointment root, CancelAppointmentReq req, String key, boolean noShow, String
            fullRequest) {
        String action = noShow ? "NO_SHOW" : "CANCEL";
        String hash = IdempotencyScope.requestHash(action, root.getAppointmentNo(),
                fullRequest == null ? db.json.writeValueAsString(req) : fullRequest);
        var prior = preparations.find(root.getEntityNo(), root.getStoreNo(), action, key, hash);
        if (prior != null) { return cancellation(outcome(coordinator.advance(prior.operationNo()))); }
        revision(root, req.expectedRevision());
        AppointmentPersistence.require(root.getHoldNo() != null);
        var preview = db.currentArrangement(root);
        AppointmentPersistence.require(preview != null);
        // The current arrangement owns the cancellation policy, even after a rejected change preview.
        var current = db.json.readValue(preview.getSnapshot(), AppointmentMatching.Snapshot.class);
        if (SecurityUtils.requireUser().isConsumer()
                && !current.customerMayCancel(root.getStartAt(), AppointmentPersistence.now())) {
            throw BeautyReasons.conflict(BeautyReasons.SELF_CANCEL_CLOSED);
        }
        if (!noShow) {
            // 规则 12：取消前先取消未付的预约单（收款进行中回 PAYMENT_IN_PROGRESS）；已付的 H5 不能取消
            var prepay = prepay(root);
            requireUnpaidForConsumer(prepay);
            // 先看状态：做不成的取消不能动顾客还没付的那张单；落地时锁住预约再看一次
            preparations.requireChangeable(root, action);
            if (prepay != null && !prepay.paid()) {
                storeSales.reverseAppointment(root.getEntityNo(), root.getStoreNo(), root.getAppointmentNo(),
                        StoreSaleCheckout.APPOINTMENT_CANCELLED, false);
            }
        }
        var op = preparations.prepare(preview, root, req.expectedRevision(), action, key, hash,
                fullRequest == null ? db.json.writeValueAsString(req) : fullRequest);
        if (noShow && op.succeeded() && storeSales != null) {
            // 爽约照常落定；未付的预约单取消，收款进行中记取消中，恢复任务再取消（R10）
            try {
                storeSales.reverseAppointment(root.getEntityNo(), root.getStoreNo(), root.getAppointmentNo(),
                        StoreSaleCheckout.APPOINTMENT_NO_SHOW, true);
            } catch (RuntimeException failure) {
                LOG.warn("[beauty-store-sale] 预约 {} 爽约后取消门店订单失败：{}", root.getAppointmentNo(),
                        failure.toString());
            }
        }
        return cancellation(outcome(op));
    }
    @Override
    public AppointmentDetailVO getAppointment(String entity, String store, String actor, String number) {
        var root = merchantRoot(entity, store, actor, number, false);
        var detail = detail(root, board.summaries(entity, store, List.of(root),
                access.can(entity, store, actor, BizPerms.CUSTOMER)).getFirst(), workOrders.committedWorkOrderNo(root));
        return detail.payment() == null || access.canViewOrders(entity, store, actor) ? detail
                : new AppointmentDetailVO(detail.appointment(), detail.items(), detail.assignments(),
                        detail.availableActions(), detail.workOrderNo(), detail.payment().withoutAmounts());
    }
    @Override
    public AppointmentDetailVO registerCustomer(String entity, String store, String actor,
            RegisterAppointmentCustomerReq req) {
        preparations.registerCustomer(merchantRoot(entity, store, actor, req.appointmentNo(), true), req);
        return getAppointment(entity, store, actor, req.appointmentNo());
    }
    @Override
    public MyAppointmentDetailVO getMyAppointment(String user, String number) {
        access.consumer(user); var root = caughtUp(owned(number, false));
        var detail = detail(root, summary(root), null);
        var booking = board.mine(List.of(root), payable(List.of(root))).get(number);
        return new MyAppointmentDetailVO(detail.appointment(), detail.items(), detail.assignments(),
                booking.availableActions(), detail.payment(), booking);
    }
    /**
     * 线上付还待付的，先向零售查一次并收尾，顾客付完回来马上看得到；问不到就照本地进度。查到退款会取消预约，所以重读一次。
     * 必须在事务外调用。
     */
    private BtyAppointment caughtUp(BtyAppointment root) {
        var prepay = prepay(root);
        if (prepay == null || !TradeState.AWAITING_PAYMENT.equals(prepay.tradeState())) { return root; }
        DisplayNames.quietly("预约付款进度", null,
                () -> storeSales.recover(root.getEntityNo(), prepay.submissionNo()));
        return db.root(root.getAppointmentNo());
    }
    private AppointmentDetailVO detail(BtyAppointment root, AppointmentSummaryVO summary, String workOrderNo) {
        var s = snapshot(root);
        return new AppointmentDetailVO(summary, s == null ? List.of() : s.items(),
                s == null ? List.of() : s.assignments(), s == null ? List.of() : merchantActions(root), workOrderNo,
                payment(root));
    }
    /** 商家现在能做的；签到后没开服务单的只能取消。 */
    private static List<String> merchantActions(BtyAppointment root) {
        if (BtyAppointment.CONFIRMED.equals(root.getStatus())) { return List.of("CHANGE", "CANCEL"); }
        return BtyAppointment.ARRIVED.equals(root.getStatus()) && root.getWorkOrderNo() == null ? List.of("CANCEL")
                : List.of();
    }
    private AppointmentMatching.Snapshot snapshot(BtyAppointment root) {
        var arrangement = db.currentArrangement(root);
        return arrangement == null ? null : db.json.readValue(arrangement.getSnapshot(),
                AppointmentMatching.Snapshot.class);
    }
    @Override
    public PageData<AppointmentSummaryVO> listAppointments(String entity, String store, String actor,
            AppointmentQuery q) {
        access.merchant(entity, store, actor, false);
        if (q.storeNo() != null && !store.equals(q.storeNo())) { throw BizException.of(ErrorCode.FORBIDDEN); }
        var query = query(q.from(), q.to(), q.status(), AppointmentQuery.START_ASC.equals(q.sort()))
                .eq(BtyAppointment::getEntityNo, entity)
                .eq(BtyAppointment::getStoreNo, store);
        if (q.personnelNo() != null) {
            // 人员安排在当前那一版修订的快照里（TDD §2.6 第 7 项）。不用 JSON_TABLE：分页与数据范围拦截器的 SQL 解析不认它
            query.apply("EXISTS (SELECT 1 FROM bty_appointment_revision r "
                    + "WHERE r.tenant_no=bty_appointment.tenant_no AND r.entity_no=bty_appointment.entity_no "
                    + "AND r.appointment_no=bty_appointment.appointment_no "
                    + "AND r.arrangement_revision=bty_appointment.current_revision AND r.deleted=0 "
                    + "AND JSON_CONTAINS(JSON_EXTRACT(r.snapshot, '$.assignments[*].personnelNo'), JSON_QUOTE({0})))",
                    q.personnelNo());
        }
        if (q.assignmentState() != null) {
            AppointmentPersistence.require(List.of("ASSIGNED", "UNASSIGNED").contains(q.assignmentState()));
            // 已有生效版即「已安排」（当前生效版本在预约单上，§2.6 第 4–6 项 4-4b-2）
            query.apply("UNASSIGNED".equals(q.assignmentState()) ? "COALESCE(current_revision, 0) = 0"
                    : "current_revision > 0");
        }
        var page = page(query, q.page(), q.size());
        return new PageData<>(board.summaries(entity, store, page.getRecords(),
                access.can(entity, store, actor, BizPerms.CUSTOMER)), page.getTotal(), page.getCurrent(), page.getSize());
    }
    @Override
    public PageData<MyAppointmentVO> listMyAppointments(String user, MyAppointmentQuery q) {
        access.consumer(user);
        var mine = access.ownership().appointmentPredicate(user);
        var page = page(query(q.from(), q.to(), q.status(), AppointmentQuery.START_ASC.equals(q.sort())).apply(mine.sql(), mine.params()),
                q.page(),
                q.size());
        var payments = payments(page.getRecords());
        var bookings = board.mine(page.getRecords(), payable(page.getRecords()));
        return new PageData<>(page.getRecords().stream().map(root -> new MyAppointmentVO(root.getAppointmentNo(),
                root.getVersion(), root.getStatus(), null, null, payments.get(root.getAppointmentNo()),
                bookings.get(root.getAppointmentNo()), null)).toList(),
                page.getTotal(), page.getCurrent(), page.getSize());
    }
    private LambdaQueryWrapper<BtyAppointment> query(OffsetDateTime from, OffsetDateTime to, String status,
            boolean ascending) {
        var q = Wrappers.<BtyAppointment>lambdaQuery().eq(BtyAppointment::getTenantNo, BeautyTenant.NO);
        if (from != null) { q.ge(BtyAppointment::getStartAt,
                from.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime()); }
        if (to != null) { q.lt(BtyAppointment::getStartAt,
                to.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime()); }
        if (status != null) { q.eq(BtyAppointment::getStatus, status); }
        return q.orderBy(true, ascending, BtyAppointment::getStartAt, BtyAppointment::getId);
    }
    private Page<BtyAppointment> page(LambdaQueryWrapper<BtyAppointment> query, Integer page, Integer size) {
        int p = page == null ? 1 : page; int n = size == null ? 20 : size;
        AppointmentPersistence.require(p > 0 && p <= 10000 && n > 0 && n <= 100);
        return db.read(() -> db.roots.selectPage(new Page<>(p, n), query));
    }
    /** 顾客自己看的：商家那几项里只给服务单号，好从预约进账单。 */
    private AppointmentSummaryVO summary(BtyAppointment root) {
        return new AppointmentSummaryVO(root.getAppointmentNo(), root.getStoreNo(), root.getVersion(), root.getStatus(),
                root.getStartAt().atOffset(ZoneOffset.UTC), root.getEndAt().atOffset(ZoneOffset.UTC),
                db.currentRevision(root), null, null, board.workOrderNo(root), null, null, null, null, null);
    }
    private BtyAppointment merchantRoot(String entity, String store, String actor, String number, boolean write) {
        // 权限只查一次；按主体+门店取单，别的门店的预约与不存在的一样回 404
        access.merchant(entity, store, actor, write);
        var root = db.root(entity, store, number);
        if (root == null) { throw BizException.of(ErrorCode.NOT_FOUND); }
        return root;
    }
    private BtyAppointment owned(String number, boolean write) {
        var root = db.root(number); access.root(root, write); return root;
    }
    private void revision(BtyAppointment root, Long expected) {
        if (!Objects.equals(root.getVersion(), expected)) {
            throw BeautyReasons.conflict(BeautyReasons.APPOINTMENT_CHANGED);
        }
    }
    private void financial(List<String> refs, String consent) {
        if (refs != null && !refs.isEmpty() || consent != null) { throw BizException.of(ErrorCode.BAD_REQUEST); }
    }
    private AppointmentVO outcome(AppointmentChange op) {
        var root = db.root(op.appointmentNo());
        return new AppointmentVO(root.getAppointmentNo(), root.getVersion(), root.getStatus(), op.operationNo(),
                op.state(), op.rejectCode());
    }
    private MyAppointmentVO mine(AppointmentVO v) {
        return new MyAppointmentVO(v.appointmentNo(), v.revision(), v.status(), v.operationNo(), v.operationState(),
                null, null, v.failureCode());
    }
    private CancellationVO cancellation(AppointmentVO v) {
        return new CancellationVO(v.appointmentNo(), v.revision(), v.status(), v.operationNo(), v.operationState());
    }
}
