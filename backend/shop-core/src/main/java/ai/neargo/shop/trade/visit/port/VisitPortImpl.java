package ai.neargo.shop.trade.visit.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.trade.VisitPort;
import ai.neargo.shop.store.entity.OrdStoreOrder;
import ai.neargo.shop.store.entity.OrdVisit;
import ai.neargo.shop.store.entity.OrdVisitAttendee;
import ai.neargo.shop.store.entity.OrdVisitLine;
import ai.neargo.shop.store.mapper.OrderMappers;
import ai.neargo.shop.store.mapper.VisitMappers;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 到店单服务：{@code ord_visit.status} 的唯一写入口（TDD-主干挂接端口 §2.2）。只用交易句柄，单库单事务。
 * 状态改动一律 {@code UPDATE … WHERE status IN (…) AND version = ?}，影响 0 行即 {@code CONFLICT}。
 */
@Service
@ConditionalOnProperty(name = "shop.store.mappers.trade.enabled", havingValue = "true")
public class VisitPortImpl implements VisitPort {
    private static final Set<String> UNPAID = Set.of("WAIT_PAY", "TO_PAY");
    private static final ZoneId ZONE = ZoneId.systemDefault();

    private final VisitMappers.VisitMapper visits;
    private final VisitMappers.VisitLineMapper lines;
    private final VisitMappers.VisitAttendeeMapper attendees;
    private final OrderMappers.StoreOrderMapper subOrders;

    public VisitPortImpl(VisitMappers.VisitMapper visits, VisitMappers.VisitLineMapper lines,
            VisitMappers.VisitAttendeeMapper attendees, OrderMappers.StoreOrderMapper subOrders) {
        this.visits = visits;
        this.lines = lines;
        this.attendees = attendees;
        this.subOrders = subOrders;
    }

    // —— 开单 ——

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public Visit open(Open c) {
        requireScope(c.scope());
        ref(c.key(), 64, "key");
        ref(c.visitKind(), 16, "visitKind");
        String checkNo = checkNo(c.scope(), c.key());
        OrdVisit row = newVisit(c.scope(), checkNo, c.actorNo());
        row.setVisitKind(c.visitKind());
        row.setResourceNo(opt(c.resourceNo(), 32));
        row.setPartySize(Math.max(0, c.partySize()));
        row.setPayMode(opt(c.payMode(), 16));
        row.setBusinessDate(c.businessDate());
        row.setPolicyNo(opt(c.policyNo(), 32));
        row.setCustomerRef(opt(c.customerRef(), 64));
        row.setIdentityKind(opt(c.identityKind(), 16));
        row.setAppointmentNo(opt(c.appointmentNo(), 32));
        row.setQueueTicketNo(opt(c.queueTicketNo(), 32));
        row.setOrganizationNo(opt(c.organizationNo(), 32));
        row.setMenuNo(opt(c.menuNo(), 32));
        row.setMenuRevisionNo(opt(c.menuRevisionNo(), 32));
        row.setGuaranteedPersons(Math.max(0, c.guaranteedPersons()));
        row.setMaxEntriesPerPerson(c.maxEntriesPerPerson());
        row.setStartsAt(c.startsAt() == null ? null : LocalDateTime.ofInstant(c.startsAt(), ZONE));
        row.setEndsAt(c.endsAt() == null ? null : LocalDateTime.ofInstant(c.endsAt(), ZONE));
        OrdVisit existing = insertOrExisting(row);
        if (existing != null) {
            if (!sameOpen(existing, row)) throw conflict();
            return view(existing);
        }
        return view(load(c.scope(), checkNo));
    }

    // —— 读 ——

    @Override
    public Optional<Visit> get(Scope scope, String checkNo) {
        requireScope(scope);
        OrdVisit row = find(scope, checkNo);
        return row == null ? Optional.empty() : Optional.of(view(row));
    }

    @Override
    public List<Visit> list(ListQuery q) {
        requireScope(q.scope());
        LambdaQueryWrapper<OrdVisit> w = scoped(q.scope())
                .eq(q.businessDate() != null, OrdVisit::getBusinessDate, q.businessDate())
                .in(q.statuses() != null && !q.statuses().isEmpty(), OrdVisit::getStatus, q.statuses())
                .eq(q.resourceNo() != null, OrdVisit::getResourceNo, q.resourceNo())
                .orderByDesc(OrdVisit::getId)
                .last("LIMIT " + Math.max(0, q.offset()) + "," + Math.min(Math.max(1, q.limit()), 200));
        return visits.selectList(w).stream().map(v -> view(v, false)).toList();
    }

    // —— 行归属 ——

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public Visit attachLines(Ref r, String operationNo, List<LineRef> refs) {
        ref(operationNo, 32, "operationNo");
        OrdVisit visit = load(r.scope(), r.checkNo());
        if (replayed(visit.getCheckNo(), operationNo, refs)) return view(visit);
        bump(r, Set.of(OPEN), u -> {});
        for (LineRef l : refs) {
            // 新挂入的订单行不得已归属任何到店单；转移走 moveLines/merge/split
            if (lines.selectCount(Wrappers.<OrdVisitLine>lambdaQuery().eq(OrdVisitLine::getBatchNo, l.batchNo())
                    .eq(OrdVisitLine::getFoodLineNo, l.lineNo()).isNull(OrdVisitLine::getDetachedAt)) > 0) {
                throw conflict();
            }
            insertLine(visit, operationNo, l, r.actorNo());
        }
        return view(load(r.scope(), r.checkNo()));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public Moved moveLines(Ref source, Ref target, String operationNo, List<LineRef> refs) {
        ref(operationNo, 32, "operationNo");
        if (source.checkNo().equals(target.checkNo())) throw bad();
        OrdVisit to = load(target.scope(), target.checkNo());
        load(source.scope(), source.checkNo());
        if (replayed(to.getCheckNo(), operationNo, refs)) {
            return new Moved(view(load(source.scope(), source.checkNo())), view(to));
        }
        bump(source, Set.of(OPEN), u -> {});
        bump(target, Set.of(OPEN), u -> {});
        for (LineRef l : refs) {
            detach(source.checkNo(), l, operationNo, source.actorNo());
            insertLine(to, operationNo, l, target.actorNo());
        }
        return new Moved(view(load(source.scope(), source.checkNo())), view(load(target.scope(), target.checkNo())));
    }

    // —— 头与同行人 ——

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public Visit touch(Ref r) {
        bump(r, Set.of(OPEN), u -> {});
        return view(load(r.scope(), r.checkNo()));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public Visit updateHeader(Ref r, Header h) {
        bump(r, Set.of(OPEN, FROZEN), u -> u
                .set(h.partySize() != null, OrdVisit::getPartySize, h.partySize() == null ? null : Math.max(0, h.partySize()))
                .set(h.serviceEmployeeNo() != null, OrdVisit::getServiceEmployeeNo, opt(h.serviceEmployeeNo(), 32))
                .set(h.policyNo() != null, OrdVisit::getPolicyNo, opt(h.policyNo(), 32))
                .set(h.payMode() != null, OrdVisit::getPayMode, opt(h.payMode(), 16)));
        return view(load(r.scope(), r.checkNo()));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public Visit saveAttendees(Ref r, List<AttendeeInput> input) {
        bump(r, Set.of(OPEN, FROZEN), u -> {});
        Map<String, OrdVisitAttendee> byLabel = new LinkedHashMap<>();
        for (OrdVisitAttendee a : attendeesOf(r.checkNo())) byLabel.put(a.getLabel(), a);
        Set<String> kept = new java.util.HashSet<>();
        for (AttendeeInput in : input) {
            ref(in.label(), 32, "label");
            if (!kept.add(in.label())) throw bad();
            OrdVisitAttendee a = byLabel.get(in.label());
            boolean fresh = a == null;
            if (fresh) {
                a = new OrdVisitAttendee();
                a.setTenantNo(r.scope().tenantNo());
                a.setEntityNo(r.scope().entityNo());
                a.setStoreNo(r.scope().storeNo());
                a.setCheckNo(r.checkNo());
                a.setLabel(in.label());
                a.setAttendeeNo(attendeeNo(r.checkNo(), in.label()));
                a.setEntryCount(0);
            }
            a.setSeatNo(opt(in.seatNo(), 32));
            a.setGuestRef(opt(in.guestRef(), 64));
            a.setUserNo(opt(in.userNo(), 32));
            a.setPersonClass(opt(in.personClass(), 16));
            a.setMemberCardNo(opt(in.memberCardNo(), 32));
            a.setStatus(in.status() == null ? "IN" : opt(in.status(), 10));
            a.setUpdatedBy(r.actorNo());
            if (fresh) {
                a.setCreatedBy(r.actorNo());
                attendees.insert(a);
            } else if (attendees.updateById(a) != 1) {
                throw conflict();
            }
        }
        for (OrdVisitAttendee a : byLabel.values()) {
            if (!kept.contains(a.getLabel()) && !"VOID".equals(a.getStatus())) {
                a.setStatus("VOID");
                a.setUpdatedBy(r.actorNo());
                if (attendees.updateById(a) != 1) throw conflict();
            }
        }
        return view(load(r.scope(), r.checkNo()));
    }

    // —— 并台、拆台、转台 ——

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public Visit merge(Ref source, Ref target, String operationNo) {
        ref(operationNo, 32, "operationNo");
        if (source.checkNo().equals(target.checkNo())) throw bad();
        OrdVisit from = load(source.scope(), source.checkNo());
        OrdVisit to = load(target.scope(), target.checkNo());
        if (MERGED.equals(from.getStatus())) {
            if (target.checkNo().equals(from.getMergedIntoCheckNo())) return view(to);
            throw conflict();
        }
        bump(source, Set.of(OPEN), u -> u.set(OrdVisit::getStatus, MERGED)
                .set(OrdVisit::getMergedIntoCheckNo, target.checkNo()));
        bump(target, Set.of(OPEN), u -> {});
        Map<String, LineRef> whole = new LinkedHashMap<>();
        for (OrdVisitLine l : activeLines(source.checkNo())) {
            whole.merge(l.getBatchNo() + "|" + l.getFoodLineNo(),
                    new LineRef(l.getBatchNo(), l.getFoodLineNo(), l.getQty(), l.getUnit(), l.getSourceSeatNo()),
                    (x, y) -> new LineRef(x.batchNo(), x.lineNo(), x.qty().add(y.qty()), x.unit(), x.sourceSeatNo()));
        }
        for (LineRef moved : whole.values()) {
            detach(source.checkNo(), moved, operationNo, source.actorNo());
            insertLine(to, operationNo, moved, target.actorNo());
        }
        Set<String> labels = new java.util.HashSet<>();
        for (OrdVisitAttendee a : attendeesOf(target.checkNo())) labels.add(a.getLabel());
        for (OrdVisitAttendee a : attendeesOf(source.checkNo())) {
            a.setCheckNo(target.checkNo());
            if (labels.contains(a.getLabel())) a.setLabel(truncate(source.checkNo().substring(source.checkNo().length() - 4) + "-" + a.getLabel(), 32));
            labels.add(a.getLabel());
            a.setUpdatedBy(target.actorNo());
            if (attendees.updateById(a) != 1) throw conflict();
        }
        return view(load(target.scope(), target.checkNo()));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public Moved split(Ref source, String key, String resourceNo, List<LineRef> refs) {
        ref(key, 64, "key");
        OrdVisit from = load(source.scope(), source.checkNo());
        String checkNo = checkNo(source.scope(), key);
        OrdVisit existing = find(source.scope(), checkNo);
        if (existing != null) {
            if (!source.checkNo().equals(existing.getSplitFromCheckNo())) throw conflict();
            return new Moved(view(from), view(existing));
        }
        bump(source, Set.of(OPEN), u -> {});
        OrdVisit row = newVisit(source.scope(), checkNo, source.actorNo());
        row.setVisitKind(from.getVisitKind());
        row.setResourceNo(resourceNo == null ? from.getResourceNo() : opt(resourceNo, 32));
        row.setPayMode(from.getPayMode());
        row.setBusinessDate(from.getBusinessDate());
        row.setPolicyNo(from.getPolicyNo());
        row.setSplitFromCheckNo(source.checkNo());
        visits.insert(row);
        String operationNo = "SP" + hash30(checkNo);
        for (LineRef l : refs) {
            detach(source.checkNo(), l, operationNo, source.actorNo());
            insertLine(row, operationNo, l, source.actorNo());
        }
        return new Moved(view(load(source.scope(), source.checkNo())), view(load(source.scope(), checkNo)));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public Visit transferResource(Ref r, String resourceNo) {
        ref(resourceNo, 32, "resourceNo");
        bump(r, Set.of(OPEN, FROZEN), u -> u.set(OrdVisit::getResourceNo, resourceNo));
        return view(load(r.scope(), r.checkNo()));
    }

    // —— 状态机 ——

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public Visit freeze(Ref r, String reason) {
        bump(r, Set.of(OPEN), u -> u.set(OrdVisit::getStatus, FROZEN).set(OrdVisit::getFreezeReason, opt(reason, 255)));
        return view(load(r.scope(), r.checkNo()));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public Visit unfreeze(Ref r) {
        bump(r, Set.of(FROZEN), u -> u.set(OrdVisit::getStatus, OPEN).set(OrdVisit::getFreezeReason, null));
        return view(load(r.scope(), r.checkNo()));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public Visit beginSettlement(Ref r) {
        bump(r, Set.of(OPEN, FROZEN), u -> u.set(OrdVisit::getStatus, SETTLING));
        return view(load(r.scope(), r.checkNo()));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public Visit close(Ref r) {
        List<String> batches = activeLines(r.checkNo()).stream().map(OrdVisitLine::getBatchNo).distinct().toList();
        if (!batches.isEmpty()) {
            Map<String, String> status = new java.util.HashMap<>();
            for (OrdStoreOrder s : subOrders.selectList(Wrappers.<OrdStoreOrder>lambdaQuery()
                    .in(OrdStoreOrder::getStoreOrderNo, batches))) {
                status.put(s.getStoreOrderNo(), s.getStatus());
            }
            for (String b : batches) {
                String s = status.get(b);
                if (s == null || UNPAID.contains(s)) throw conflict();
            }
        }
        bump(r, Set.of(SETTLING), u -> u.set(OrdVisit::getStatus, CLOSED).set(OrdVisit::getClosedAt, LocalDateTime.now()));
        return view(load(r.scope(), r.checkNo()));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public Visit voidVisit(Ref r, String cancelReason) {
        if (!activeLines(r.checkNo()).isEmpty()) throw conflict();
        bump(r, Set.of(OPEN), u -> u.set(OrdVisit::getStatus, VOIDED).set(OrdVisit::getCancelReason, opt(cancelReason, 255))
                .set(OrdVisit::getClosedAt, LocalDateTime.now()));
        return view(load(r.scope(), r.checkNo()));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public Visit markServiceState(Ref r, String state) {
        OrdVisit v = load(r.scope(), r.checkNo());
        boolean allowed = switch (state == null ? "" : state) {
            case TO_CLEAN -> CLOSED.equals(v.getStatus()) && OPEN.equals(v.getServiceState());
            case RELEASED -> TO_CLEAN.equals(v.getServiceState())
                    || (OPEN.equals(v.getServiceState()) && Set.of(VOIDED, MERGED).contains(v.getStatus()));
            default -> throw bad();
        };
        if (!allowed) throw conflict();
        bump(r, Set.of(v.getStatus()), u -> u.set(OrdVisit::getServiceState, state));
        return view(load(r.scope(), r.checkNo()));
    }

    // —— 开单挂接（T1 在同一交易库事务里调用，不经端口；§2.5 第 3 条）——

    /** 把新开或追加的订单行挂入到店单：到店单须 OPEN，按当前版本加一。 */
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public void attachPlacedLines(Scope scope, String checkNo, String operationNo, String actorNo, List<LineRef> refs) {
        OrdVisit visit = load(scope, checkNo);
        if (replayed(checkNo, operationNo, refs)) return;
        bump(new Ref(scope, checkNo, visit.getVersion(), actorNo), Set.of(OPEN), u -> {});
        for (LineRef l : refs) insertLine(visit, operationNo, l, actorNo);
    }

    /** 作废子订单时把它的行从到店单摘出：到店单须 OPEN 或 FROZEN。 */
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public void detachPlacedBatch(Scope scope, String checkNo, String batchNo, String actorNo) {
        OrdVisit visit = load(scope, checkNo);
        List<OrdVisitLine> rows = lines.selectList(Wrappers.<OrdVisitLine>lambdaQuery()
                .eq(OrdVisitLine::getCheckNo, checkNo).eq(OrdVisitLine::getBatchNo, batchNo)
                .isNull(OrdVisitLine::getDetachedAt));
        if (rows.isEmpty()) return;
        bump(new Ref(scope, checkNo, visit.getVersion(), actorNo), Set.of(OPEN, FROZEN), u -> {});
        LocalDateTime now = LocalDateTime.now();
        for (OrdVisitLine row : rows) {
            row.setDetachedAt(now);
            row.setUpdatedBy(actorNo);
            if (lines.updateById(row) != 1) throw conflict();
        }
    }

    // —— 内部 ——

    /** 唯一的版本/状态围栏：期望版本与允许的当前状态都满足才改，并加版本。 */
    private void bump(Ref r, Set<String> from, Consumer<LambdaUpdateWrapper<OrdVisit>> change) {
        requireScope(r.scope());
        LambdaUpdateWrapper<OrdVisit> u = Wrappers.<OrdVisit>lambdaUpdate()
                .eq(OrdVisit::getTenantNo, r.scope().tenantNo())
                .eq(OrdVisit::getStoreNo, r.scope().storeNo())
                .eq(OrdVisit::getCheckNo, r.checkNo())
                .in(OrdVisit::getStatus, from)
                .eq(OrdVisit::getVersion, r.expectedVersion())
                .setSql("version = version + 1")
                .set(OrdVisit::getUpdatedBy, r.actorNo());
        change.accept(u);
        if (visits.update(null, u) != 1) {
            load(r.scope(), r.checkNo());
            throw conflict();
        }
    }

    private boolean replayed(String checkNo, String operationNo, List<LineRef> refs) {
        if (refs == null || refs.isEmpty()) throw bad();
        int found = 0;
        for (LineRef l : refs) {
            OrdVisitLine row = lines.selectOne(Wrappers.<OrdVisitLine>lambdaQuery()
                    .eq(OrdVisitLine::getMembershipNo, membershipNo(checkNo, operationNo, l)));
            if (row == null) continue;
            if (row.getQty().compareTo(l.qty()) != 0 || !Objects.equals(row.getSourceSeatNo(), l.sourceSeatNo())) {
                throw conflict();
            }
            found++;
        }
        if (found == 0) return false;
        if (found != refs.size()) throw conflict();
        return true;
    }

    private void insertLine(OrdVisit visit, String operationNo, LineRef l, String actor) {
        ref(l.batchNo(), 32, "batchNo");
        ref(l.lineNo(), 32, "lineNo");
        if (l.qty() == null || l.qty().signum() <= 0) throw bad();
        OrdVisitLine row = new OrdVisitLine();
        row.setTenantNo(visit.getTenantNo());
        row.setEntityNo(visit.getEntityNo());
        row.setStoreNo(visit.getStoreNo());
        row.setCheckNo(visit.getCheckNo());
        row.setMembershipNo(membershipNo(visit.getCheckNo(), operationNo, l));
        row.setBatchNo(l.batchNo());
        row.setFoodLineNo(l.lineNo());
        row.setQty(l.qty());
        row.setUnit(opt(l.unit(), 16));
        row.setSourceSeatNo(opt(l.sourceSeatNo(), 32));
        row.setOperationNo(operationNo);
        row.setAttachedAt(LocalDateTime.now());
        row.setCreatedBy(actor);
        row.setUpdatedBy(actor);
        try {
            lines.insert(row);
        } catch (DuplicateKeyException e) {
            throw conflict();
        }
    }

    /** 从源单摘出指定数量：整行摘走，部分数量则摘整行、把余量以新归属挂回源单。 */
    private void detach(String checkNo, LineRef l, String operationNo, String actor) {
        List<OrdVisitLine> rows = lines.selectList(Wrappers.<OrdVisitLine>lambdaQuery()
                .eq(OrdVisitLine::getCheckNo, checkNo)
                .eq(OrdVisitLine::getBatchNo, l.batchNo())
                .eq(OrdVisitLine::getFoodLineNo, l.lineNo())
                .isNull(OrdVisitLine::getDetachedAt));
        BigDecimal held = rows.stream().map(OrdVisitLine::getQty).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (l.qty() == null || l.qty().signum() <= 0 || held.compareTo(l.qty()) < 0) throw conflict();
        LocalDateTime now = LocalDateTime.now();
        for (OrdVisitLine row : rows) {
            row.setDetachedAt(now);
            row.setUpdatedBy(actor);
            if (lines.updateById(row) != 1) throw conflict();
        }
        BigDecimal rest = held.subtract(l.qty());
        if (rest.signum() > 0) {
            OrdVisitLine first = rows.get(0);
            OrdVisitLine back = new OrdVisitLine();
            back.setTenantNo(first.getTenantNo());
            back.setEntityNo(first.getEntityNo());
            back.setStoreNo(first.getStoreNo());
            back.setCheckNo(checkNo);
            back.setMembershipNo("VR" + hash30(checkNo + "|" + operationNo + "|" + l.batchNo() + "|" + l.lineNo()));
            back.setBatchNo(l.batchNo());
            back.setFoodLineNo(l.lineNo());
            back.setQty(rest);
            back.setUnit(first.getUnit());
            back.setSourceSeatNo(first.getSourceSeatNo());
            back.setOperationNo(operationNo);
            back.setAttachedAt(now);
            back.setCreatedBy(actor);
            back.setUpdatedBy(actor);
            lines.insert(back);
        }
    }

    private List<OrdVisitLine> activeLines(String checkNo) {
        return lines.selectList(Wrappers.<OrdVisitLine>lambdaQuery()
                .eq(OrdVisitLine::getCheckNo, checkNo).isNull(OrdVisitLine::getDetachedAt)
                .orderByAsc(OrdVisitLine::getId));
    }

    private List<OrdVisitAttendee> attendeesOf(String checkNo) {
        return attendees.selectList(Wrappers.<OrdVisitAttendee>lambdaQuery()
                .eq(OrdVisitAttendee::getCheckNo, checkNo).orderByAsc(OrdVisitAttendee::getId));
    }

    private OrdVisit newVisit(Scope scope, String checkNo, String actor) {
        OrdVisit row = new OrdVisit();
        row.setTenantNo(scope.tenantNo());
        row.setEntityNo(scope.entityNo());
        row.setStoreNo(scope.storeNo());
        row.setCheckNo(checkNo);
        row.setStatus(OPEN);
        row.setServiceState(OPEN);
        row.setOpenedAt(LocalDateTime.now());
        row.setPartySize(0);
        row.setGuaranteedPersons(0);
        row.setActualPersons(0);
        row.setCreatedBy(actor);
        row.setUpdatedBy(actor);
        return row;
    }

    private OrdVisit insertOrExisting(OrdVisit row) {
        try {
            visits.insert(row);
            return null;
        } catch (DuplicateKeyException e) {
            return visits.selectOne(Wrappers.<OrdVisit>lambdaQuery().eq(OrdVisit::getCheckNo, row.getCheckNo()));
        }
    }

    private static boolean sameOpen(OrdVisit a, OrdVisit b) {
        return Objects.equals(a.getTenantNo(), b.getTenantNo()) && Objects.equals(a.getStoreNo(), b.getStoreNo())
                && Objects.equals(a.getEntityNo(), b.getEntityNo()) && Objects.equals(a.getVisitKind(), b.getVisitKind())
                && Objects.equals(a.getResourceNo(), b.getResourceNo()) && Objects.equals(a.getPartySize(), b.getPartySize())
                && Objects.equals(a.getAppointmentNo(), b.getAppointmentNo())
                && Objects.equals(a.getQueueTicketNo(), b.getQueueTicketNo())
                && Objects.equals(a.getBusinessDate(), b.getBusinessDate());
    }

    private LambdaQueryWrapper<OrdVisit> scoped(Scope s) {
        return Wrappers.<OrdVisit>lambdaQuery().eq(OrdVisit::getTenantNo, s.tenantNo())
                .eq(OrdVisit::getEntityNo, s.entityNo()).eq(OrdVisit::getStoreNo, s.storeNo());
    }

    private OrdVisit find(Scope s, String checkNo) {
        return checkNo == null ? null : visits.selectOne(scoped(s).eq(OrdVisit::getCheckNo, checkNo));
    }

    private OrdVisit load(Scope s, String checkNo) {
        OrdVisit row = find(s, checkNo);
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return row;
    }

    private Visit view(OrdVisit v) {
        return view(v, true);
    }

    private Visit view(OrdVisit v, boolean expand) {
        List<Line> ls = new ArrayList<>();
        List<Attendee> as = new ArrayList<>();
        if (expand) {
            for (OrdVisitLine l : activeLines(v.getCheckNo())) {
                ls.add(new Line(l.getMembershipNo(), l.getBatchNo(), l.getFoodLineNo(), l.getQty(), l.getUnit(),
                        l.getSourceSeatNo(), l.getOperationNo(), instant(l.getAttachedAt())));
            }
            for (OrdVisitAttendee a : attendeesOf(v.getCheckNo())) {
                as.add(new Attendee(a.getAttendeeNo(), a.getLabel(), a.getSeatNo(), a.getGuestRef(), a.getUserNo(),
                        a.getPersonClass(), a.getMemberCardNo(), a.getStatus()));
            }
        }
        return new Visit(v.getCheckNo(), v.getTenantNo(), v.getEntityNo(), v.getStoreNo(), v.getStatus(),
                v.getServiceState(), v.getVisitKind(), v.getResourceNo(),
                v.getPartySize() == null ? 0 : v.getPartySize(), v.getPayMode(), v.getBusinessDate(), v.getPolicyNo(),
                v.getAppointmentNo(), v.getQueueTicketNo(), v.getServiceEmployeeNo(), v.getFreezeReason(),
                v.getMergedIntoCheckNo(), v.getSplitFromCheckNo(), v.getCancelReason(), instant(v.getOpenedAt()),
                instant(v.getClosedAt()), v.getVersion() == null ? 0 : v.getVersion(), List.copyOf(ls), List.copyOf(as));
    }

    private static java.time.Instant instant(LocalDateTime t) {
        return t == null ? null : t.atZone(ZONE).toInstant();
    }

    static String checkNo(Scope s, String key) {
        return "CK" + hash30(s.tenantNo() + "|" + s.storeNo() + "|" + key);
    }

    static String membershipNo(String checkNo, String operationNo, LineRef l) {
        return "VM" + hash30(checkNo + "|" + operationNo + "|" + l.batchNo() + "|" + l.lineNo());
    }

    static String attendeeNo(String checkNo, String label) {
        return "VA" + hash30(checkNo + "|" + label);
    }

    private static String hash30(String text) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d).substring(0, 30);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void requireScope(Scope s) {
        if (s == null) throw bad();
        ref(s.tenantNo(), 32, "tenantNo");
        ref(s.entityNo(), 32, "entityNo");
        ref(s.storeNo(), 32, "storeNo");
    }

    private static void ref(String v, int max, String name) {
        if (v == null || v.isBlank() || v.length() > max) throw bad();
    }

    private static String opt(String v, int max) {
        if (v != null && v.length() > max) throw bad();
        return v;
    }

    private static String truncate(String v, int max) {
        return v.length() <= max ? v : v.substring(0, max);
    }

    private static BizException bad() {
        return BizException.of(ErrorCode.BAD_REQUEST);
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }
}
