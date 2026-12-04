package ai.neargo.inventory.svc.api;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.api.profile.Capability;
import ai.neargo.inventory.domain.service.BusinessProfileService;
import ai.neargo.inventory.domain.service.Caller;
import ai.neargo.inventory.domain.service.CommandService;
import ai.neargo.inventory.domain.service.HostReferenceService;
import ai.neargo.inventory.domain.service.OriginalDispositionService;
import ai.neargo.inventory.domain.service.OriginalDispositionService.Original;
import ai.neargo.inventory.domain.service.OriginalDispositionService.Verdict;
import ai.neargo.inventory.domain.service.ReservationService;
import ai.neargo.inventory.domain.service.ReturnReceiptService;
import ai.neargo.inventory.guard.InventoryRequestContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 原单的处置与退货收货（TDD-进销存独立服务与多业态 §2.30，{@code RESERVATION} 能力包）：
 * 商城远程形态下柜台单 / 服务执行的处置确认、预留观测、补偿释放，以及 v2 订单的退货收货，语义与内嵌相同。
 *
 * <p>原单号 = 预留单号（商城订单号），业主取自凭证；本业主名下没有这张原单一律 404（宿主按「原单缺失」处理），
 * 不泄露别人的单。
 * 观测是读（不经命令表）；释放、确认、收货是写，按幂等键去重，领域动作本身也按原单 / 收货单号幂等。
 */
@RestController
public class OriginalReservationController {

    private static final String BASE = "/api/inventory/v1/reservations/originals/{orderNo}";

    private final OriginalDispositionService dispositions;
    private final ReturnReceiptService returnReceipts;
    private final ReservationService reservations;
    private final BusinessProfileService profiles;
    private final CommandService commands;
    private final HostReferenceService refs;

    public OriginalReservationController(OriginalDispositionService dispositions, ReturnReceiptService returnReceipts,
                                         ReservationService reservations, BusinessProfileService profiles,
                                         CommandService commands, HostReferenceService refs) {
        this.dispositions = dispositions;
        this.returnReceipts = returnReceipts;
        this.reservations = reservations;
        this.profiles = profiles;
        this.commands = commands;
        this.refs = refs;
    }

    /** 预留观测：全部占着（没过期、没确认、余额护得住）才回 RESERVED */
    @PostMapping(BASE + "/hold-check")
    public Verdict observeReservation(@PathVariable String orderNo, @RequestBody Manifest req) {
        Caller caller = enabled();
        return dispositions.observeReservation(caller.ownerId(), original(orderNo, req));
    }

    /** 补偿释放：占着且没确认过就取消；回 RELEASED / REJECTED / UNKNOWN */
    @PostMapping(BASE + "/release")
    public Verdict release(@PathVariable String orderNo, @RequestBody Manifest req) {
        Caller caller = enabled();
        return commands.execute(caller, "reservation.original.release", new InboundController.Keyed(orderNo, req),
                Verdict.class, () -> dispositions.releaseOriginal(caller.ownerId(), original(orderNo, req)));
    }

    /** 处置确认：认领确认号，v1 随即转实扣出库；回确认后的处置 */
    @PostMapping(BASE + "/confirm")
    public Verdict confirm(@PathVariable String orderNo, @RequestBody Operation req) {
        Caller caller = enabled();
        return commands.execute(caller, "reservation.original.confirm", new InboundController.Keyed(orderNo, req),
                Verdict.class, () -> dispositions.confirmOriginal(caller.ownerId(), original(orderNo, req.manifest()),
                        req.operationNo()));
    }

    /** 处置观测（只读） */
    @PostMapping(BASE + "/disposition")
    public Verdict observe(@PathVariable String orderNo, @RequestBody Operation req) {
        Caller caller = enabled();
        return dispositions.observeOriginal(caller.ownerId(), original(orderNo, req.manifest()), req.operationNo());
    }

    /**
     * 退货收货（v2 订单）：按原单、履约单把收回的货按品质入库 —— 可售回原库位，不可售进隔离库位。
     * 同一收货单号同内容幂等，换内容冲突（领域规则）。
     */
    @PostMapping("/api/inventory/v1/return-receipts")
    public Receipt receive(@RequestBody Receive req) {
        Caller caller = enabled();
        String owner = caller.ownerId();
        if (req.lines() == null || req.lines().isEmpty()) {
            throw InventoryException.of(InventoryError.BAD_REQUEST, "return_receipt");
        }
        mine(owner, req.originalRef());
        List<ReturnReceiptService.Line> lines = req.lines().stream().map(l -> {
            String itemId = refs.itemIdOf(owner, l.itemRef());
            if (itemId == null) {
                throw InventoryException.of(InventoryError.NOT_FOUND, "item:" + l.itemRef());
            }
            return new ReturnReceiptService.Line(itemId, l.qty(), ReturnReceiptService.Quality.valueOf(l.quality()));
        }).toList();
        return commands.execute(caller, "return_receipt.receive", req, Receipt.class, () -> {
            returnReceipts.receive(req.receiptNo(), req.afterSaleNo(), req.originalRef(), req.fulfillmentRef(), lines,
                    caller.actor() == null ? caller.systemCode() : caller.actor());
            return new Receipt(req.receiptNo(), returnReceipts.status(req.receiptNo()));
        });
    }

    /** 收货单状态：COMPLETED（收货行已落账）/ PENDING */
    @GetMapping("/api/inventory/v1/return-receipts/{receiptNo}")
    public Receipt receipt(@PathVariable String receiptNo) {
        enabled();
        return new Receipt(receiptNo, returnReceipts.status(receiptNo));
    }

    private Original original(String orderNo, Manifest req) {
        mine(InventoryRequestContext.caller().ownerId(), orderNo);
        if (req == null || req.manifestHash() == null) {
            throw InventoryException.of(InventoryError.BAD_REQUEST, "manifest");
        }
        return new Original(orderNo, req.lifecycleVersion(), req.manifestHash());
    }

    /** 原单必须是本业主的（同一订单号在别的商家名下的预留不认） */
    private void mine(String owner, String orderNo) {
        if (orderNo == null || reservations.query(owner, orderNo).isEmpty()) {
            throw InventoryException.of(InventoryError.NOT_FOUND, "original");
        }
    }

    private Caller enabled() {
        Caller caller = InventoryRequestContext.caller();
        profiles.requireCapability(caller.ownerId(), Capability.RESERVATION);
        return caller;
    }

    /** 宿主冻结的原单清单：生命周期版本 + 清单哈希（{@code STOCK_MANIFEST_V1}） */
    public record Manifest(int lifecycleVersion, String manifestHash) {
    }

    public record Operation(Manifest manifest, String operationNo) {
    }

    /**
     * @param originalRef 原订单号（预留单号）
     * @param lines       物料给宿主编号（商城：SKU 号）；品质 SALEABLE / UNSALEABLE
     */
    public record Receive(String receiptNo, String afterSaleNo, String originalRef, String fulfillmentRef,
                          List<ReceiveLine> lines) {
    }

    public record ReceiveLine(String itemRef, int qty, String quality) {
    }

    public record Receipt(String receiptNo, String status) {
    }
}
