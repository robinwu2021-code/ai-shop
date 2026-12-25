package ai.neargo.shop.portal.internal;

import ai.neargo.shop.spi.trade.IndustryTableFeeInternalApi;
import ai.neargo.shop.spi.trade.IndustryTableFeePort;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.InternalServiceResponses;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** 独立部署的行业服务经这里算整桌附加费（内部令牌）；只读 */
@RestController
public class InternalIndustryTableFeeEndpoint {
    private final IndustryTableFeePort fees;
    private final String token;

    public InternalIndustryTableFeeEndpoint(IndustryTableFeePort fees,
            @Value("${shop.services.internal-token:}") String token) {
        this.fees = fees;
        this.token = token;
    }

    @PostMapping(IndustryTableFeeInternalApi.QUOTE)
    public ResponseEntity<?> quote(@RequestBody IndustryTableFeePort.Query query,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invokeCoded(token, given, () -> fees.quote(query));
    }
}
