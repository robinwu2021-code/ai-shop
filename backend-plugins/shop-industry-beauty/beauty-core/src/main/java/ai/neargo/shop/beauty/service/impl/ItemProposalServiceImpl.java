package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.dto.CreateItemProposalReq;
import ai.neargo.shop.beauty.dto.ItemProposalVO;
import ai.neargo.shop.beauty.dto.PublishStorePolicyVersionReq.Policy;
import ai.neargo.shop.beauty.entity.BtyItemProposal;
import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.service.ItemProposalService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.idem.IdempotencyScope;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;

/** 发起、收回、同意、拒绝待确认的加项；真正加上去走 {@link WorkOrderItemServiceImpl#confirm}。 */
public final class ItemProposalServiceImpl implements ItemProposalService {
    private final AppointmentPersistence db;
    private final AppointmentAccess access;
    private final BeautyMappers.WorkOrderMapper orders;
    private final WorkOrderVisitors visitors;
    private final WorkOrderItemServiceImpl items;
    private final ItemProposals proposals;
    private final StoreCapabilities capabilities;
    private final StorePrices prices;
    private final BeautyNotices notices;

    public ItemProposalServiceImpl(AppointmentPersistence db, AppointmentAccess access,
            BeautyMappers.WorkOrderMapper orders, WorkOrderVisitors visitors, WorkOrderItemServiceImpl items,
            ItemProposals proposals, StoreCapabilities capabilities, StorePrices prices, BeautyNotices notices) {
        this.db = db;
        this.access = access;
        this.orders = orders;
        this.visitors = visitors;
        this.items = items;
        this.proposals = proposals;
        this.capabilities = capabilities;
        this.prices = prices;
        this.notices = notices;
    }

    @Override
    public ItemProposalVO create(String entity, String store, String actor, CreateItemProposalReq request,
            String requestKey) {
        access.merchant(entity, store, actor, true);
        String keyHash = IdempotencyScope.requestHash("BEAUTY_ITEM_PROPOSAL_KEY_V1", entity, store, actor, requestKey);
        String requestHash = IdempotencyScope.requestHash("BEAUTY_ITEM_PROPOSAL_V1", request.workOrderNo(),
                String.valueOf(request.expectedRevision()), request.skuNo(),
                Objects.toString(request.personnelNo(), ""),
                request.startAt() == null ? "" : request.startAt().toInstant().toString(),
                Objects.toString(request.requestedPersonnelNo(), ""));
        var order = order(entity, store, request.workOrderNo());
        var requested = proposals.requested(keyHash);
        if (requested != null) return replay(requested, requestHash, order);
        if (!capabilities.enabled(entity, store, Policy.ITEM_CONFIRM)) {
            throw BeautyReasons.conflict(BeautyReasons.ITEM_CONFIRM_OFF);
        }
        AppointmentPersistence.require(order.getVersion().equals(request.expectedRevision()));
        var match = items.plan(order, new WorkOrderItemServiceImpl.Addition(request.skuNo(), request.personnelNo(),
                request.requestedPersonnelNo(), request.startAt()));
        var item = match.snapshot().items().getFirst();
        var row = new BtyItemProposal();
        row.setEntityNo(entity);
        row.setStoreNo(store);
        row.setProposalNo(BizKey.next("BTIP"));
        row.setWorkOrderNo(order.getWorkOrderNo());
        row.setAppointmentNo(order.getAppointmentNo());
        row.setSkuNo(item.skuNo());
        row.setGoodsNo(item.goodsNo());
        row.setPersonnelNo(request.personnelNo());
        row.setRequestedPersonnelNo(request.requestedPersonnelNo());
        row.setStartAt(request.startAt() == null ? null : utc(request.startAt()));
        row.setPriceMinor(item.priceMinor());
        row.setCurrency(prices.currency(entity));
        row.setAddedMinutes(item.durationMin());
        row.setPlannedEndAt(utc(item.serviceEndAt()));
        row.setCreatedBy(actor);
        row.setRequestKeyHash(keyHash);
        row.setRequestHash(requestHash);
        boolean created = db.industryTx(() -> {
            // 锁住服务单：同时发起的只成一条
            var locked = orders.selectScopedForUpdate(entity, store, order.getWorkOrderNo());
            if (proposals.requested(keyHash) != null) return false;
            WorkOrderItemServiceImpl.requireWorking(locked);
            proposals.open(row);
            notices.itemProposed(row);
            return true;
        });
        return created ? proposals.view(row, order) : replay(proposals.requested(keyHash), requestHash, order);
    }

    private ItemProposalVO replay(BtyItemProposal row, String requestHash, BtyWorkOrder order) {
        AppointmentPersistence.require(requestHash.equals(row.getRequestHash()));
        return proposals.view(row, order);
    }

    @Override
    public ItemProposalVO withdraw(String entity, String store, String actor, String proposalNo) {
        access.merchant(entity, store, actor, true);
        var row = found(proposals.find(proposalNo));
        var order = order(entity, store, row.getWorkOrderNo());
        db.industryTx(() -> proposals.decide(proposalNo, new ItemProposals.Decision(BtyItemProposal.WITHDRAWN,
                BtyItemProposal.STAFF, actor, null, null)));
        return proposals.view(proposals.find(proposalNo), order);
    }

    @Override
    public List<ItemProposalVO> list(String entity, String store, String actor, String workOrder) {
        access.merchant(entity, store, actor, false);
        var order = order(entity, store, workOrder);
        return proposals.views(proposals.list(order), order);
    }

    @Override
    public ItemProposalVO confirm(String user, String proposalNo) {
        var row = found(proposals.find(proposalNo));
        var order = visitors.requireConsent(user, row.getWorkOrderNo());
        if (!BtyItemProposal.CONFIRMED.equals(row.getStatus())) {
            items.confirm(order, row, ItemProposals.Decision.customer(BtyItemProposal.CONFIRMED, user),
                    IdempotencyScope.requestHash("BEAUTY_ITEM_PROPOSAL_CONFIRM_KEY_V1", proposalNo),
                    IdempotencyScope.requestHash("BEAUTY_ITEM_PROPOSAL_CONFIRM_V1", proposalNo),
                    () -> notices.itemDecided(row, true));
        }
        return proposals.view(proposals.find(proposalNo), order);
    }

    @Override
    public ItemProposalVO decline(String user, String proposalNo) {
        var row = found(proposals.find(proposalNo));
        var order = visitors.requireConsent(user, row.getWorkOrderNo());
        db.industryTx(() -> {
            if (proposals.decide(proposalNo, ItemProposals.Decision.customer(BtyItemProposal.DECLINED, user))) {
                notices.itemDecided(row, false);
            }
            return null;
        });
        return proposals.view(proposals.find(proposalNo), order);
    }

    private BtyWorkOrder order(String entity, String store, String workOrder) {
        return found(db.read(() -> orders.selectScoped(entity, store, workOrder)));
    }

    private static LocalDateTime utc(OffsetDateTime value) {
        return value.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    private static <T> T found(T row) {
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return row;
    }
}
