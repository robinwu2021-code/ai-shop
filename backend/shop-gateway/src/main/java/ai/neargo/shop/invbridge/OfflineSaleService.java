package ai.neargo.shop.invbridge;

import ai.neargo.shop.common.time.BusinessCalendar;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.inventory.config.ConditionalOnInventory;
import ai.neargo.inventory.domain.entity.InvInboundOrder;
import ai.neargo.inventory.domain.entity.InvItem;
import ai.neargo.inventory.domain.entity.InvItemRef;
import ai.neargo.inventory.domain.entity.InvOutboundLine;
import ai.neargo.inventory.domain.entity.InvOutboundOrder;
import ai.neargo.inventory.domain.mapper.InventoryMappers.InboundOrderMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.ItemMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.ItemRefMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.OutboundLineMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.OutboundOrderMapper;
import ai.neargo.inventory.domain.service.InboundService;
import ai.neargo.inventory.domain.service.InventoryAclService;
import ai.neargo.inventory.domain.service.LocationService;
import ai.neargo.inventory.domain.service.OutboundService;
import ai.neargo.inventory.domain.support.InvEnums;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 线下卖出（TDD-商品纳入进销存开关 §5.2 / §9，第三期）。
 *
 * <p>柜台把货卖掉了，账上要减 —— 否则线上还按原来的实存放货，同一袋米会被再卖一次。
 * 一次卖出 = 一张 {@code OFFLINE_SALE} 出库单，直接过账；撤销 = 一张 {@code OFFLINE_RETURN}
 * 入库单指回原单号。<b>两张单都留着</b>：删单等于账上从没发生过，对不上账时无从查起。
 *
 * <p><b>不记售价、不收款</b>：线下收银是另一件事，这里只回答「货少了几件」。
 * 出库单本来就不带售价（见 {@code OutboundService}），线下卖出也就不进销售额。
 *
 * <p>过账后的写回由 {@link InventoryWritebackConsumer} 那条链接手（{@code DocumentPosted}），
 * 与进货、盘点同一条路 —— 这里不自己调写回。
 */
@Service
@ConditionalOnInventory
public class OfflineSaleService {

    private final InventoryAclService acl;
    private final LocationService locations;
    private final OutboundService outbound;
    private final InboundService inbound;
    private final OutboundOrderMapper orders;
    private final OutboundLineMapper lines;
    private final InboundOrderMapper inbounds;
    private final ItemMapper items;
    private final ItemRefMapper refs;
    private final RequestIdempotencyPort idempotency;

    /** 防重回执的端点名：新旧两条路径是同一个接口，回执只认这一个名字 */
    static final String SELL_ENDPOINT = "POST /biz/store/offline-sale";

    public OfflineSaleService(InventoryAclService acl, LocationService locations, OutboundService outbound,
                              InboundService inbound, OutboundOrderMapper orders, OutboundLineMapper lines,
                              InboundOrderMapper inbounds, ItemMapper items, ItemRefMapper refs,
                              RequestIdempotencyPort idempotency) {
        this.acl = acl;
        this.locations = locations;
        this.outbound = outbound;
        this.inbound = inbound;
        this.orders = orders;
        this.lines = lines;
        this.inbounds = inbounds;
        this.items = items;
        this.refs = refs;
        this.idempotency = idempotency;
    }

    /** @param qty 卖出件数，必须为正 —— 负数「卖出」是撤销，走 {@link #revoke} */
    public record SaleLine(@jakarta.validation.constraints.NotBlank String skuNo,
                           @jakarta.validation.constraints.Positive int qty) {
    }

    /** 一行卖出记录（当天列表用）。{@code revoked} 为真时这一单已被撤销 */
    public record SaleRow(String docNo, LocalDateTime occurredAt, int totalQty, boolean revoked,
                          List<ItemRow> items) {
    }

    public record ItemRow(String skuNo, String title, String spec, int qty) {
    }

    /**
     * 记一笔线下卖出并当场过账。行已由请求体校验（至少一行、SKU 必填、件数 ≥ 1），这里不再筛。
     *
     * <p>带 {@code idempotencyKey} 时同键只扣一次库存（TDD-库存过账并发与线下销售防重 AC2）：
     * 重放回首次的单号；同键换了内容 → {@code CONFLICT}（不要重试）；首次还在执行 → {@code REQUEST_IN_PROGRESS}
     * （稍后用同一个键重试）。不带键照旧直接执行。
     *
     * @return 出库单号
     * @throws BizException {@code NOT_FOUND} 这件货在进销存里没有账
     */
    @Transactional
    public String sell(String entityNo, String storeNo, List<SaleLine> saleLines, String remark, String operator,
                       String idempotencyKey) {
        String hash = sha256(storeNo + "\n" + remark + "\n" + saleLines);
        try {
            return idempotency.execute(idempotencyKey, SELL_ENDPOINT, operator, hash, String.class,
                    () -> post(entityNo, storeNo, saleLines, remark, operator));
        } catch (RequestIdempotencyPort.ConcurrentRequestException inFlight) {
            throw BizException.of(ErrorCode.REQUEST_IN_PROGRESS);   // 首次还没完成：端上稍后用同一个键重试，拿到首次结果
        }
    }

    /** 远程分支（{@link OfflineSaleRemote}）用同一份摘要：换形态后同一个键仍认得 */
    static String sha256(String value) {
        try {
            return java.util.HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private String post(String entityNo, String storeNo, List<SaleLine> valid, String remark, String operator) {
        String ownerId = acl.ownerIdOf(entityNo);
        // 写路径：按需建库位，与进货、盘点同一套解析（只读的 stockLocationOf 在新店上是空）
        String locationId = locations.resolveStockLocation(ownerId, acl.locationIdOf(entityNo, storeNo));
        List<OutboundService.Line> docLines = new ArrayList<>();
        for (SaleLine l : valid) {
            String itemId = acl.itemIdOf(entityNo, l.skuNo());
            if (itemId == null) {
                throw BizException.of(ErrorCode.NOT_FOUND);
            }
            docLines.add(new OutboundService.Line(itemId, l.qty(), null));
        }
        /*
         * **没有去向，也不挂预留**（§5.2）：柜台卖出不是线上订单，没有占用可对，
         * 挂了预留反而会把线上锁的那几件当成这一笔卖掉的。
         */
        return outbound.postDirectly(new OutboundService.Draft(ownerId, locationId,
                InvEnums.OutboundPurpose.OFFLINE_SALE, null, null, null, LocalDateTime.now(), remark, docLines),
                operator);
    }

    /** 这家店某一天记的线下卖出，新的在前 */
    public List<SaleRow> list(String entityNo, String storeNo, LocalDate date) {
        String ownerId = acl.ownerIdOf(entityNo);
        String locationId = acl.stockLocationOf(entityNo, storeNo);
        if (ownerId == null || locationId == null) {
            return List.of();
        }
        LocalDate day = date == null ? BusinessCalendar.current().today() : date;
        List<InvOutboundOrder> rows = orders.selectList(Wrappers.<InvOutboundOrder>lambdaQuery()
                .eq(InvOutboundOrder::getOwnerId, ownerId)
                .eq(InvOutboundOrder::getLocationId, locationId)
                .eq(InvOutboundOrder::getPurpose, InvEnums.OutboundPurpose.OFFLINE_SALE)
                .eq(InvOutboundOrder::getStatus, InvEnums.DocStatus.POSTED)
                .ge(InvOutboundOrder::getOccurredAt, BusinessCalendar.current().dayStartLocal(day))
                .lt(InvOutboundOrder::getOccurredAt, BusinessCalendar.current().dayStartLocal(day.plusDays(1)))
                .orderByDesc(InvOutboundOrder::getOccurredAt));
        if (rows.isEmpty()) {
            return List.of();
        }
        List<String> docNos = rows.stream().map(InvOutboundOrder::getOutboundNo).toList();
        Map<String, List<InvOutboundLine>> byDoc = lines.selectList(Wrappers.<InvOutboundLine>lambdaQuery()
                        .in(InvOutboundLine::getOutboundNo, docNos)).stream()
                .collect(Collectors.groupingBy(InvOutboundLine::getOutboundNo));
        List<String> revoked = inbounds.selectList(Wrappers.<InvInboundOrder>lambdaQuery()
                        .eq(InvInboundOrder::getOwnerId, ownerId)
                        .eq(InvInboundOrder::getSourceType, InvEnums.InboundSource.OFFLINE_RETURN)
                        .in(InvInboundOrder::getSourceRef, docNos)).stream()
                .map(InvInboundOrder::getSourceRef).toList();

        /*
         * **名字从 inv_item 取，不回头查商品表。**
         * 第一版走 `invManaged.managedGoods` + `skusOf`，在真机上列出来每一行都是空名字 ——
         * 那两张表带数据域，B 端请求里查不出东西（读不报错，只是空），而这一页恰恰是在请求里跑的。
         * 物料名本来就是投影过来的同一份，同库、无域、一次查完。
         */
        Map<String, InvItem> byItem = new LinkedHashMap<>();
        List<String> itemIds = byDoc.values().stream().flatMap(List::stream)
                .map(InvOutboundLine::getItemId).distinct().toList();
        Map<String, String> skuOfItem = new LinkedHashMap<>();
        if (!itemIds.isEmpty()) {
            // 按 item_id 查，不用 selectBatchIds —— 那条按**主键**走，而这张表的主键是自增 id
            items.selectList(Wrappers.<InvItem>lambdaQuery().in(InvItem::getItemId, itemIds))
                    .forEach(it -> byItem.put(it.getItemId(), it));
            // skuNo 不在 inv_item 上，它在引用表里（一件物料可以有多套外部编号，只认 AISHOP 那套）
            refs.selectList(Wrappers.<InvItemRef>lambdaQuery()
                            .eq(InvItemRef::getOwnerId, ownerId)
                            .eq(InvItemRef::getRefSystem, InvEnums.RefSystem.AISHOP)
                            .in(InvItemRef::getItemId, itemIds))
                    .forEach(r -> skuOfItem.put(r.getItemId(), r.getRef()));
        }
        List<SaleRow> out = new ArrayList<>();
        for (InvOutboundOrder o : rows) {
            List<ItemRow> lineRows = new ArrayList<>();
            for (InvOutboundLine l : byDoc.getOrDefault(o.getOutboundNo(), List.of())) {
                InvItem it = byItem.get(l.getItemId());
                lineRows.add(new ItemRow(skuOfItem.get(l.getItemId()),
                        it == null ? "" : nz(it.getName()), it == null ? "" : nz(it.getSpecText()), l.getQty()));
            }
            out.add(new SaleRow(o.getOutboundNo(), o.getOccurredAt(),
                    o.getTotalQty() == null ? 0 : o.getTotalQty(),
                    revoked.contains(o.getOutboundNo()), lineRows));
        }
        return out;
    }

    /**
     * 撤销一笔：按原单的行开一张 {@code OFFLINE_RETURN} 入库单把货加回去。
     *
     * <p><b>不改原单</b>，也<b>不允许撤两次</b>（同一原单已有退回单就拒）—— 撤两次等于凭空多出一批货。
     *
     * <p><b>先锁原单再查退回单</b>，且整段跑在<b>进销存</b>的事务管理器上。此前是平台的
     * {@code @Transactional}：进销存的读写各自自动提交，「查有没有退回单 → 开一张」之间没有任何串行点，
     * 店员连点两下（或两台收银机各点一下）两个请求都查到「还没撤过」，3 件卖出被加回 6 件。
     * 锁在原单行上而不是加唯一键：原单就是「这一笔」的天然串行点，不需要动表结构；
     * 后到的那个等前一个提交后再查，看到退回单已在，照常拒绝。
     */
    @Transactional(transactionManager = "invTransactionManager")
    public String revoke(String entityNo, String storeNo, String docNo, String operator) {
        String ownerId = acl.ownerIdOf(entityNo);
        String locationId = acl.stockLocationOf(entityNo, storeNo);
        InvOutboundOrder o = orders.selectOne(Wrappers.<InvOutboundOrder>lambdaQuery()
                .eq(InvOutboundOrder::getOwnerId, ownerId)
                .eq(InvOutboundOrder::getOutboundNo, docNo)
                .eq(InvOutboundOrder::getPurpose, InvEnums.OutboundPurpose.OFFLINE_SALE)
                .eq(InvOutboundOrder::getStatus, InvEnums.DocStatus.POSTED)
                .last("FOR UPDATE"));
        if (o == null || locationId == null || !locationId.equals(o.getLocationId())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        Long done = inbounds.selectCount(Wrappers.<InvInboundOrder>lambdaQuery()
                .eq(InvInboundOrder::getOwnerId, ownerId)
                .eq(InvInboundOrder::getSourceType, InvEnums.InboundSource.OFFLINE_RETURN)
                .eq(InvInboundOrder::getSourceRef, docNo));
        if (done != null && done > 0) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        List<InboundService.Line> docLines = lines.selectList(Wrappers.<InvOutboundLine>lambdaQuery()
                        .eq(InvOutboundLine::getOutboundNo, docNo)).stream()
                .map(l -> new InboundService.Line(l.getItemId(), l.getQty(), l.getUom(), l.getUnitCostMinor()))
                .toList();
        if (docLines.isEmpty()) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        return inbound.postDirectly(new InboundService.Draft(ownerId, locationId,
                InvEnums.InboundSource.OFFLINE_RETURN, docNo, null, null, LocalDateTime.now(),
                null, docLines), operator);
    }

    private static String nz(String v) {
        return v == null ? "" : v;
    }
}
