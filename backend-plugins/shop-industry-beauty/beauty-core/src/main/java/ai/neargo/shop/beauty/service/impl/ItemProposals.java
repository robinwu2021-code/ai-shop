package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.dto.ItemProposalVO;
import ai.neargo.shop.beauty.entity.BtyItemProposal;
import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.beauty.mapper.BeautyMappers;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * 待确认加项的唯一读写处。只有等确认的能变，变了就不再变；过期不靠定时任务，读和处理时判断。
 * 锁序：预约 → 工单 → 任务，这一行最后锁。
 */
public final class ItemProposals {
    /** 发起后多久没确认就失效。 */
    private static final Duration VALID = Duration.ofMinutes(10);

    private final AppointmentPersistence db;
    private final BeautyMappers.ItemProposalMapper rows;
    private final DisplayNames names;
    private final Clock clock;

    public ItemProposals(AppointmentPersistence db, BeautyMappers.ItemProposalMapper rows, DisplayNames names,
            Clock clock) {
        this.db = db;
        this.rows = rows;
        this.names = names;
        this.clock = clock;
    }

    /**
     * 怎么处理的。
     *
     * @param status 处理成哪一种
     * @param kind 顾客还是店员
     * @param reason 店员代确认的原因，其余为空
     */
    record Decision(String status, String kind, String by, String reason, String note) {
        static Decision customer(String status, String user) {
            return new Decision(status, BtyItemProposal.CUSTOMER, user, null, null);
        }
    }

    /** 没有为空。 */
    BtyItemProposal find(String proposalNo) {
        return db.read(() -> rows.selectOne(query().eq(BtyItemProposal::getProposalNo, proposalNo)));
    }

    /** 同一个发起请求建过的；没有为空。 */
    BtyItemProposal requested(String keyHash) {
        return db.read(() -> rows.selectOne(query().eq(BtyItemProposal::getRequestKeyHash, keyHash)));
    }

    /** 这张服务单的，从新到旧。 */
    List<BtyItemProposal> list(BtyWorkOrder order) {
        return db.read(() -> rows.selectList(query().eq(BtyItemProposal::getEntityNo, order.getEntityNo())
                .eq(BtyItemProposal::getStoreNo, order.getStoreNo())
                .eq(BtyItemProposal::getWorkOrderNo, order.getWorkOrderNo()).orderByDesc(BtyItemProposal::getId)));
    }

    /** 正在等确认的那条；没有为空。 */
    ItemProposalVO waiting(BtyWorkOrder order) {
        var row = db.read(() -> rows.selectOne(query().eq(BtyItemProposal::getOpenKey, order.getWorkOrderNo())));
        return row != null && open(row, order) ? view(row, order) : null;
    }

    /** 还等着、没过期，服务单也还能加项。做完、撤掉、关掉的单，等着的那条跟着失效。 */
    boolean open(BtyItemProposal row, BtyWorkOrder order) {
        return waiting(row) && !order.getScopeFrozen() && BtyWorkOrder.WORKING.contains(order.getStatus());
    }

    private boolean waiting(BtyItemProposal row) {
        return BtyItemProposal.PENDING.equals(row.getStatus()) && row.getExpiresAt().isAfter(now());
    }

    /** 新建一条；上一条已经过期的先标成过期。必须在锁住服务单的事务里调。 */
    void open(BtyItemProposal row) {
        var previous = rows.selectOne(query().eq(BtyItemProposal::getOpenKey, row.getWorkOrderNo()));
        if (previous != null) {
            if (waiting(previous)) throw BeautyReasons.conflict(BeautyReasons.PROPOSAL_PENDING);
            close(rows.lock(previous.getProposalNo()), new Decision(BtyItemProposal.EXPIRED, null, null, null, null));
        }
        row.setTenantNo(BeautyTenant.NO);
        row.setStatus(BtyItemProposal.PENDING);
        row.setOpenKey(row.getWorkOrderNo());
        row.setExpiresAt(now().plus(VALID));
        rows.insert(row);
    }

    /** 处理一条，必须在事务里调。已经是这个结果的回 {@code false}，什么都不改；已有别的结果或过期的冲突。 */
    boolean decide(String proposalNo, Decision decision) {
        var row = rows.lock(proposalNo);
        if (decision.status().equals(row.getStatus())) return false;
        if (!waiting(row)) throw BeautyReasons.conflict(BeautyReasons.PROPOSAL_CLOSED);
        close(row, decision);
        return true;
    }

    private void close(BtyItemProposal row, Decision decision) {
        if (!BtyItemProposal.PENDING.equals(row.getStatus())) return;
        AppointmentPersistence.require(rows.update(null, Wrappers.<BtyItemProposal>lambdaUpdate()
                .set(BtyItemProposal::getStatus, decision.status()).set(BtyItemProposal::getOpenKey, null)
                .set(BtyItemProposal::getDecidedKind, decision.kind())
                .set(BtyItemProposal::getDecidedBy, decision.by())
                .set(BtyItemProposal::getDecidedAt, decision.by() == null ? null : now())
                .set(BtyItemProposal::getConfirmReason, decision.reason())
                .set(BtyItemProposal::getConfirmNote, decision.note())
                .set(BtyItemProposal::getUpdatedBy, decision.by())
                .set(BtyItemProposal::getVersion, row.getVersion() + 1)
                .eq(BtyItemProposal::getId, row.getId()).eq(BtyItemProposal::getVersion, row.getVersion())) == 1);
    }

    ItemProposalVO view(BtyItemProposal row, BtyWorkOrder order) {
        return views(List.of(row), order).getFirst();
    }

    /** 名称要问平台，必须在事务外调。 */
    List<ItemProposalVO> views(List<BtyItemProposal> list, BtyWorkOrder order) {
        if (list.isEmpty()) return List.of();
        String entity = order.getEntityNo(), store = order.getStoreNo();
        var services = names.services(entity, store, list.stream().map(BtyItemProposal::getGoodsNo).toList());
        var people = names.people(entity, store, list.stream().map(ItemProposals::person).toList());
        return list.stream().map(row -> new ItemProposalVO(row.getProposalNo(), row.getWorkOrderNo(),
                BtyItemProposal.PENDING.equals(row.getStatus()) && !open(row, order) ? BtyItemProposal.EXPIRED
                        : row.getStatus(), row.getSkuNo(), services.get(row.getGoodsNo()),
                person(row) == null ? null : people.get(person(row)), utc(row.getStartAt()), row.getPriceMinor(),
                row.getCurrency(), row.getAddedMinutes(), utc(row.getPlannedEndAt()), utc(row.getExpiresAt())))
                .toList();
    }

    private static String person(BtyItemProposal row) {
        return row.getPersonnelNo() == null ? row.getRequestedPersonnelNo() : row.getPersonnelNo();
    }

    static OffsetDateTime utc(LocalDateTime value) {
        return value == null ? null : value.atOffset(ZoneOffset.UTC);
    }

    private static LambdaQueryWrapper<BtyItemProposal> query() {
        return Wrappers.<BtyItemProposal>lambdaQuery().eq(BtyItemProposal::getTenantNo, BeautyTenant.NO);
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant().truncatedTo(ChronoUnit.MILLIS), ZoneOffset.UTC);
    }
}
