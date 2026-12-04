package ai.neargo.shop.invbridge;

import ai.neargo.inventory.api.console.InventoryVOs;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import ai.neargo.shop.inventory.integration.InventoryGateway;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;

import static ai.neargo.inventory.client.InventoryConsole.params;

/**
 * 线下卖出（TDD-进销存独立服务与多业态 §2.26、§2.36）：卖出 / 当天列表 / 撤销转给服务 {@code /console/docs/offline-sales}。
 *
 * <p>卖出两层去重：商城回执（端点名与请求摘要沿用内嵌时期，旧键仍认得）+ 服务命令表（同一个键透传过去，
 * 商城记回执前崩溃、App 重投也只扣一次）。
 */
@Component
@ConditionalOnInventoryService
public class OfflineSaleRemote {

    /** 商城回执的端点名：沿用内嵌时期的值，已记下的回执照样认得 */
    static final String SELL_ENDPOINT = "POST /biz/store/offline-sale";

    private static final TypeReference<List<SaleRow>> ROWS = new TypeReference<>() {
    };

    private final InventoryGateway route;
    private final RequestIdempotencyPort idempotency;

    public OfflineSaleRemote(InventoryGateway route, RequestIdempotencyPort idempotency) {
        this.route = route;
        this.idempotency = idempotency;
    }

    public String sell(String storeNo, List<SaleLine> lines, String remark, String operator,
                       String idempotencyKey) {
        String hash = sha256(storeNo + "\n" + remark + "\n" + lines);
        try {
            return idempotency.execute(idempotencyKey, SELL_ENDPOINT, operator, hash, String.class,
                    () -> route.console(c -> c.postKeyed("/docs/offline-sales", params("storeRef", storeNo), idempotencyKey,
                            new SellBody(lines, remark), InventoryVOs.DocNoVO.class)).no());
        } catch (RequestIdempotencyPort.ConcurrentRequestException inFlight) {
            throw BizException.of(ErrorCode.REQUEST_IN_PROGRESS);
        }
    }

    public List<SaleRow> list(String storeNo, LocalDate date) {
        return route.console(c -> c.get("/docs/offline-sales", params("storeRef", storeNo, "date", date), ROWS));
    }

    public String revoke(String storeNo, String docNo) {
        return route.console(c -> c.post("/docs/offline-sales/" + docNo + "/revoke", params("storeRef", storeNo), null,
                InventoryVOs.DocNoVO.class)).no();
    }

    /** 卖出的一行。记录名参与请求摘要（{@code toString}），改名会让旧的幂等键对不上 */
    public record SaleLine(@jakarta.validation.constraints.NotBlank String skuNo,
                           @jakarta.validation.constraints.Positive int qty) {
    }

    /** 一行卖出记录（当天列表用）。{@code revoked} 为真时这一单已被撤销 */
    public record SaleRow(String docNo, LocalDateTime occurredAt, int totalQty, boolean revoked,
                          List<ItemRow> items) {
    }

    public record ItemRow(String skuNo, String title, String spec, int qty) {
    }

    static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 与服务 {@code ConsoleDocController.OfflineSaleReq} 同形 */
    record SellBody(List<SaleLine> lines, String remark) {
    }
}
