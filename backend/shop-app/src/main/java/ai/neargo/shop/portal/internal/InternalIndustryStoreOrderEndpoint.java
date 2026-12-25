package ai.neargo.shop.portal.internal;

import ai.neargo.shop.spi.trade.IndustryStoreOrderInternalApi;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.InternalServiceResponses;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** 订单改造 V2：独立部署的行业服务经这里建门店订单、查付清没有、查谁收谁取消、取消未付的单（内部令牌） */
@RestController
public class InternalIndustryStoreOrderEndpoint {
    private final IndustryStoreOrderPort orders;
    private final String token;

    public InternalIndustryStoreOrderEndpoint(IndustryStoreOrderPort orders,
            @Value("${shop.services.internal-token:}") String token) {
        this.orders = orders;
        this.token = token;
    }

    @PostMapping(IndustryStoreOrderInternalApi.ROOT)
    public ResponseEntity<?> create(@RequestBody IndustryStoreOrderPort.CreateCommand command,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invokeCoded(token, given, () -> orders.create(command));
    }

    @PostMapping(IndustryStoreOrderInternalApi.ROOT + "/quote")
    public ResponseEntity<?> quote(@RequestBody IndustryStoreOrderPort.CreateCommand command,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invokeCoded(token, given, () -> orders.quote(command));
    }

    @PostMapping(IndustryStoreOrderInternalApi.ROOT + "/get")
    public ResponseEntity<?> get(@RequestBody IndustryStoreOrderInternalApi.Reference request,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given,
                () -> orders.get(request.entityNo(), request.storeNo(), request.storeOrderNo()));
    }

    @PostMapping(IndustryStoreOrderInternalApi.ROOT + "/closings")
    public ResponseEntity<?> closings(@RequestBody IndustryStoreOrderInternalApi.Closings request,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given,
                () -> orders.closings(request.entityNo(), request.storeNo(), request.storeOrderNos()));
    }

    @PostMapping(IndustryStoreOrderInternalApi.ROOT + "/cancel")
    public ResponseEntity<?> cancel(@RequestBody IndustryStoreOrderInternalApi.Cancel request,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given, () -> orders.cancel(request.entityNo(), request.storeNo(),
                request.operatorNo(), request.storeOrderNo(), request.reason()));
    }
}
