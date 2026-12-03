package ai.neargo.inventory.domain.service.impl;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.domain.config.ConditionalOnInventory;
import ai.neargo.inventory.domain.entity.InvInboundOrder;
import ai.neargo.inventory.domain.entity.InvItem;
import ai.neargo.inventory.domain.entity.InvOutboundLine;
import ai.neargo.inventory.domain.entity.InvOutboundOrder;
import ai.neargo.inventory.domain.mapper.InventoryMappers.InboundOrderMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.ItemMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.OutboundLineMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.OutboundOrderMapper;
import ai.neargo.inventory.domain.service.HostReferenceService;
import ai.neargo.inventory.domain.service.InboundService;
import ai.neargo.inventory.domain.service.OfflineSaleDocService;
import ai.neargo.inventory.domain.service.OutboundService;
import ai.neargo.inventory.domain.support.InvBusinessDay;
import ai.neargo.inventory.domain.support.InvEnums;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@ConditionalOnInventory
@Service
public class OfflineSaleDocServiceImpl implements OfflineSaleDocService {

    private final HostReferenceService refs;
    private final OutboundService outbound;
    private final InboundService inbound;
    private final OutboundOrderMapper orders;
    private final OutboundLineMapper lines;
    private final InboundOrderMapper inbounds;
    private final ItemMapper items;
    private final InvBusinessDay days;

    public OfflineSaleDocServiceImpl(HostReferenceService refs, OutboundService outbound, InboundService inbound,
                                     OutboundOrderMapper orders, OutboundLineMapper lines, InboundOrderMapper inbounds,
                                     ItemMapper items, InvBusinessDay days) {
        this.refs = refs;
        this.outbound = outbound;
        this.inbound = inbound;
        this.orders = orders;
        this.lines = lines;
        this.inbounds = inbounds;
        this.items = items;
        this.days = days;
    }

    @Override
    public String sell(String ownerId, String locationId, List<SaleLine> saleLines, String remark, String operator) {
        if (saleLines == null || saleLines.isEmpty()) {
            throw InventoryException.of(InventoryError.BAD_REQUEST, "lines");
        }
        List<OutboundService.Line> docLines = new ArrayList<>();
        for (SaleLine l : saleLines) {
            if (l == null || l.skuNo() == null || l.skuNo().isBlank() || l.qty() <= 0) {
                throw InventoryException.of(InventoryError.BAD_REQUEST, "lines");
            }
            String itemId = refs.itemIdOf(ownerId, l.skuNo());
            if (itemId == null) {
                throw InventoryException.of(InventoryError.NOT_FOUND, l.skuNo());
            }
            docLines.add(new OutboundService.Line(itemId, l.qty(), null));
        }
        // 没有去向、不挂预留：柜台卖出不是线上订单，挂了预留会把线上锁的那几件当成这一笔卖掉的
        return outbound.postDirectly(new OutboundService.Draft(ownerId, locationId,
                InvEnums.OutboundPurpose.OFFLINE_SALE, null, null, null, LocalDateTime.now(), remark, docLines), operator);
    }

    @Override
    public List<SaleRow> list(String ownerId, String locationId, LocalDate day) {
        if (ownerId == null || locationId == null) {
            return List.of();
        }
        // 业务日按统一业务时区算，库里按 UTC 存：查 [d 零点, d+1 零点) 换成 UTC 的半开区间
        LocalDate d = day == null ? days.today() : day;
        List<InvOutboundOrder> rows = orders.selectList(Wrappers.<InvOutboundOrder>lambdaQuery()
                .eq(InvOutboundOrder::getOwnerId, ownerId)
                .eq(InvOutboundOrder::getLocationId, locationId)
                .eq(InvOutboundOrder::getPurpose, InvEnums.OutboundPurpose.OFFLINE_SALE)
                .eq(InvOutboundOrder::getStatus, InvEnums.DocStatus.POSTED)
                .ge(InvOutboundOrder::getOccurredAt, days.start(d))
                .lt(InvOutboundOrder::getOccurredAt, days.end(d))
                .orderByDesc(InvOutboundOrder::getOccurredAt));
        if (rows.isEmpty()) {
            return List.of();
        }
        List<String> docNos = rows.stream().map(InvOutboundOrder::getOutboundNo).toList();
        Map<String, List<InvOutboundLine>> byDoc = lines.selectList(Wrappers.<InvOutboundLine>lambdaQuery()
                        .in(InvOutboundLine::getOutboundNo, docNos)).stream()
                .collect(Collectors.groupingBy(InvOutboundLine::getOutboundNo));
        Set<String> revoked = inbounds.selectList(Wrappers.<InvInboundOrder>lambdaQuery()
                        .eq(InvInboundOrder::getOwnerId, ownerId)
                        .eq(InvInboundOrder::getSourceType, InvEnums.InboundSource.OFFLINE_RETURN)
                        .in(InvInboundOrder::getSourceRef, docNos)).stream()
                .map(InvInboundOrder::getSourceRef).collect(Collectors.toSet());
        List<String> itemIds = byDoc.values().stream().flatMap(List::stream)
                .map(InvOutboundLine::getItemId).distinct().toList();
        Map<String, InvItem> byItem = new HashMap<>();
        Map<String, String> skuOf = Map.of();
        if (!itemIds.isEmpty()) {
            items.selectList(Wrappers.<InvItem>lambdaQuery().eq(InvItem::getOwnerId, ownerId)
                    .in(InvItem::getItemId, itemIds)).forEach(it -> byItem.put(it.getItemId(), it));
            // 服务投影的物料 SKU 在 external_ref 上，内嵌时期建的在引用表里：两处都认
            skuOf = refs.itemRefsOf(ownerId, itemIds);
        }
        List<SaleRow> out = new ArrayList<>();
        for (InvOutboundOrder o : rows) {
            List<ItemRow> lineRows = new ArrayList<>();
            for (InvOutboundLine l : byDoc.getOrDefault(o.getOutboundNo(), List.of())) {
                InvItem it = byItem.get(l.getItemId());
                lineRows.add(new ItemRow(skuOf.get(l.getItemId()), it == null ? "" : nz(it.getName()),
                        it == null ? "" : nz(it.getSpecText()), l.getQty()));
            }
            out.add(new SaleRow(o.getOutboundNo(), o.getOccurredAt(), o.getTotalQty() == null ? 0 : o.getTotalQty(),
                    revoked.contains(o.getOutboundNo()), lineRows));
        }
        return out;
    }

    /** 锁在原单行上：店员连点两下或两台收银机各点一下，后到的等前一个提交后再查，看到退回单已在就拒 */
    @Override
    @Transactional(transactionManager = "invTransactionManager")
    public String revoke(String ownerId, String locationId, String docNo, String operator) {
        InvOutboundOrder o = orders.selectOne(Wrappers.<InvOutboundOrder>lambdaQuery()
                .eq(InvOutboundOrder::getOwnerId, ownerId)
                .eq(InvOutboundOrder::getOutboundNo, docNo)
                .eq(InvOutboundOrder::getPurpose, InvEnums.OutboundPurpose.OFFLINE_SALE)
                .eq(InvOutboundOrder::getStatus, InvEnums.DocStatus.POSTED)
                .last("FOR UPDATE"));
        if (o == null || locationId == null || !locationId.equals(o.getLocationId())) {
            throw InventoryException.of(InventoryError.NOT_FOUND, docNo);
        }
        Long done = inbounds.selectCount(Wrappers.<InvInboundOrder>lambdaQuery()
                .eq(InvInboundOrder::getOwnerId, ownerId)
                .eq(InvInboundOrder::getSourceType, InvEnums.InboundSource.OFFLINE_RETURN)
                .eq(InvInboundOrder::getSourceRef, docNo));
        if (done != null && done > 0) {
            throw InventoryException.of(InventoryError.BAD_REQUEST, "revoked");
        }
        List<InboundService.Line> docLines = lines.selectList(Wrappers.<InvOutboundLine>lambdaQuery()
                        .eq(InvOutboundLine::getOutboundNo, docNo)).stream()
                .map(l -> new InboundService.Line(l.getItemId(), l.getQty(), l.getUom(), l.getUnitCostMinor()))
                .toList();
        if (docLines.isEmpty()) {
            throw InventoryException.of(InventoryError.BAD_REQUEST, "lines");
        }
        return inbound.postDirectly(new InboundService.Draft(ownerId, locationId,
                InvEnums.InboundSource.OFFLINE_RETURN, docNo, null, null, LocalDateTime.now(), null, docLines), operator);
    }

    private static String nz(String v) {
        return v == null ? "" : v;
    }
}
