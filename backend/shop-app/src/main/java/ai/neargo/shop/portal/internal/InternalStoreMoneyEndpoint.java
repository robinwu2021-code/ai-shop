package ai.neargo.shop.portal.internal;

import ai.neargo.shop.spi.trade.StoreMoneyInternalApi;
import ai.neargo.shop.spi.trade.StoreMoneyPort;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.InternalServiceResponses;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** 独立部署的行业服务经这里查门店收款合计（内部令牌）；只读 */
@RestController
public class InternalStoreMoneyEndpoint {
    private final StoreMoneyPort money;
    private final String token;

    public InternalStoreMoneyEndpoint(StoreMoneyPort money,
            @Value("${shop.services.internal-token:}") String token) {
        this.money = money;
        this.token = token;
    }

    @PostMapping(StoreMoneyInternalApi.SUMMARY)
    public ResponseEntity<?> summary(@RequestBody StoreMoneyPort.Query query,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invokeCoded(token, given, () -> money.summary(query));
    }
}
