package ai.neargo.shop.invbridge;

import ai.neargo.inventory.domain.dto.InventoryVOs;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryConsole;
import ai.neargo.shop.inventory.route.InventoryConsoleRoute;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;

import java.time.LocalDate;
import java.util.List;

import static ai.neargo.inventory.client.InventoryConsole.params;

/**
 * 线下卖出的远程分支（TDD-进销存独立服务与多业态 §2.26）：商家已在库存服务上（远程形态全部商家）时，
 * 卖出 / 当天列表 / 撤销转给服务 {@code /console/docs/offline-sales}，返回结构与内嵌 {@link OfflineSaleService} 相同。
 *
 * <p>卖出两层去重：商城回执（端点名、请求摘要与内嵌相同，换形态后同一个键仍认得）+ 服务命令表（同一个键透传过去，
 * 商城记回执前崩溃、App 重投也只扣一次）。
 */
@Component
@ConditionalOnInventoryConsole
public class OfflineSaleRemote {

    private static final TypeReference<List<OfflineSaleService.SaleRow>> ROWS = new TypeReference<>() {
    };

    private final InventoryConsoleRoute route;
    private final RequestIdempotencyPort idempotency;

    public OfflineSaleRemote(InventoryConsoleRoute route, RequestIdempotencyPort idempotency) {
        this.route = route;
        this.idempotency = idempotency;
    }

    /** 当前商家走不走服务（每次现查：翻转是在线做的） */
    public boolean active() {
        return route.remote();
    }

    public String sell(String storeNo, List<OfflineSaleService.SaleLine> lines, String remark, String operator,
                       String idempotencyKey) {
        String hash = OfflineSaleService.sha256(storeNo + "\n" + remark + "\n" + lines);
        try {
            return idempotency.execute(idempotencyKey, OfflineSaleService.SELL_ENDPOINT, operator, hash, String.class,
                    () -> route.via(c -> c.postKeyed("/docs/offline-sales", params("storeRef", storeNo), idempotencyKey,
                            new SellBody(lines, remark), InventoryVOs.DocNoVO.class)).no());
        } catch (RequestIdempotencyPort.ConcurrentRequestException inFlight) {
            throw BizException.of(ErrorCode.REQUEST_IN_PROGRESS);
        }
    }

    public List<OfflineSaleService.SaleRow> list(String storeNo, LocalDate date) {
        return route.via(c -> c.get("/docs/offline-sales", params("storeRef", storeNo, "date", date), ROWS));
    }

    public String revoke(String storeNo, String docNo) {
        return route.via(c -> c.post("/docs/offline-sales/" + docNo + "/revoke", params("storeRef", storeNo), null,
                InventoryVOs.DocNoVO.class)).no();
    }

    /** 与服务 {@code ConsoleDocController.OfflineSaleReq} 同形 */
    record SellBody(List<OfflineSaleService.SaleLine> lines, String remark) {
    }
}
