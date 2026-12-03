package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryConsole;
import ai.neargo.shop.invbridge.OfflineSaleRemote;
import ai.neargo.shop.invbridge.OfflineSaleService;
import ai.neargo.shop.common.time.BusinessCalendar;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

/**
 * 商家端 · 线下卖出（TDD-商品纳入进销存开关 §5.2，第三期）。
 *
 * <p>记一笔、看当天、撤一笔。权限用 {@code biz:stock} —— 柜台卖出是店员每天在做的事，
 * 要店主权限的话，店里就没人记得上账。
 *
 * <p>内嵌或远程都装（TDD-进销存独立服务与多业态 §2.26）：商家在库存服务上时转给服务（{@link OfflineSaleRemote}），
 * 否则走内嵌 {@link OfflineSaleService}（远程形态下没有这个 bean）。
 */
@Profile("api")
@ConditionalOnInventoryConsole
@RestController
@Validated
public class BizOfflineSaleController {

    private final ObjectProvider<OfflineSaleService> embedded;
    private final OfflineSaleRemote remote;
    private final MerchantQueryPort merchants;
    private final BusinessCalendar calendar;

    public BizOfflineSaleController(ObjectProvider<OfflineSaleService> embedded, @Lazy OfflineSaleRemote remote,
                                    MerchantQueryPort merchants, BusinessCalendar calendar) {
        this.embedded = embedded;
        this.remote = remote;
        this.merchants = merchants;
        this.calendar = calendar;
    }

    /** 门店属于本主体（不是就 404），且这个人被授权到了这家店（不是就 403）—— 只管 A 店的店员记不了 B 店的账 */
    private String entity(String storeNo) {
        String entityNo = BizContext.requireMerchantNo();
        // 权限码按 X-Store-No 那家店判；路径里的门店必须就是它，否则 A 店的 biz:stock 能记 B 店的账
        if (!storeNo.equals(BizContext.requireStoreNo())) throw BizException.of(ErrorCode.FORBIDDEN);
        if (!merchants.storeNos(entityNo).contains(storeNo)) throw BizException.of(ErrorCode.NOT_FOUND);
        BizContext.requireStoreAccess(storeNo);
        return entityNo;
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @GetMapping("/biz/store/{storeNo}/offline-sale")
    public List<OfflineSaleService.SaleRow> list(@PathVariable String storeNo,
                                                 @RequestParam(required = false)
                                                 @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        String entityNo = entity(storeNo);
        // 「今天」按统一业务时区（shop.business-zone）算好显式传下去，不依赖进程时区（§2.26 AC-61）
        LocalDate day = date != null ? date : calendar.today();
        return remote.active() ? remote.list(storeNo, day) : embedded.getObject().list(entityNo, storeNo, day);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @PostMapping("/biz/store/{storeNo}/offline-sale")
    public SaleResult sell(@PathVariable String storeNo,
                           @RequestHeader(value = "Idempotency-Key", required = false)
                           @jakarta.validation.constraints.Size(max = 64) String idempotencyKey,
                           @RequestBody @jakarta.validation.Valid SaleReq req) {
        String entityNo = entity(storeNo);
        String operator = SecurityUtils.currentUserNo();
        return new SaleResult(remote.active()
                ? remote.sell(storeNo, req.lines(), req.remark(), operator, idempotencyKey)
                : embedded.getObject().sell(entityNo, storeNo, req.lines(), req.remark(), operator, idempotencyKey));
    }

    /** 撤销：开一张退回入库单，原单留着 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @PostMapping("/biz/store/{storeNo}/offline-sale/{docNo}/revoke")
    public SaleResult revoke(@PathVariable String storeNo, @PathVariable String docNo) {
        String entityNo = entity(storeNo);
        return new SaleResult(remote.active() ? remote.revoke(storeNo, docNo)
                : embedded.getObject().revoke(entityNo, storeNo, docNo, SecurityUtils.currentUserNo()));
    }

    /** 有一行不合法就整单拒收（缺 SKU、件数 ≤ 0）：以前静默丢掉那一行照样过账，账上少扣了也看不出来 */
    public record SaleReq(@jakarta.validation.constraints.NotEmpty @jakarta.validation.Valid List<OfflineSaleService.SaleLine> lines,
                          String remark) {
    }

    /** @param docNo 新开的那张单：卖出是出库单号，撤销是退回入库单号 */
    public record SaleResult(String docNo) {
    }
}
