package ai.neargo.shop.portal.internal;

import ai.neargo.shop.spi.trade.IndustryOrderRefundInternalApi;
import ai.neargo.shop.spi.trade.IndustryOrderRefundInternalApi.Reference;
import ai.neargo.shop.spi.trade.IndustryOrderRefundInternalApi.StockRelease;
import ai.neargo.shop.spi.trade.IndustryOrderRefundInternalApi.Waiver;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort.Command;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.InternalServiceResponses;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** 独立部署的行业服务经这里按行退款、放回没做的库存（内部令牌） */
@RestController
public class InternalIndustryOrderRefundEndpoint {
    private final IndustryOrderRefundPort refunds;
    private final String token;

    public InternalIndustryOrderRefundEndpoint(IndustryOrderRefundPort refunds,
            @Value("${shop.services.internal-token:}") String token) {
        this.refunds = refunds;
        this.token = token;
    }

    @PostMapping(IndustryOrderRefundInternalApi.ROOT + "/items")
    public ResponseEntity<?> items(@RequestBody Reference request,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given,
                () -> refunds.items(request.entityNo(), request.storeNo(), request.storeOrderNo()));
    }

    @PostMapping(IndustryOrderRefundInternalApi.ROOT + "/preview")
    public ResponseEntity<?> preview(@RequestBody Command command,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given, () -> refunds.preview(command));
    }

    @PostMapping(IndustryOrderRefundInternalApi.ROOT + "/refund")
    public ResponseEntity<?> refund(@RequestBody Command command,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given, () -> refunds.refund(command));
    }

    @PostMapping(IndustryOrderRefundInternalApi.ROOT + "/get")
    public ResponseEntity<?> get(@RequestBody Reference request,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given, () -> refunds.get(request.entityNo(), request.storeNo(),
                request.storeOrderNo(), request.refundNo()));
    }

    @PostMapping(IndustryOrderRefundInternalApi.ROOT + "/release-stock")
    public ResponseEntity<?> releaseStock(@RequestBody StockRelease request,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given, () -> {
            refunds.releaseStock(request.entityNo(), request.storeNo(), request.orderNo(), request.operationNo(),
                    request.releases());
            return true;
        });
    }

    @PostMapping(IndustryOrderRefundInternalApi.ROOT + "/waive")
    public ResponseEntity<?> waive(@RequestBody Waiver request,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given, () -> {
            refunds.waive(request.entityNo(), request.storeNo(), request.orderNo(), request.operatorNo(),
                    request.waived());
            return true;
        });
    }
}
