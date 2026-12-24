package ai.neargo.shop.portal.internal;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.entitlement.EntitlementCoreInternal;
import ai.neargo.shop.spi.entitlement.EntitlementSaleSourcePort;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.InternalServiceResponses;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
/**
 * Core is the sole owner of frozen sale identity and pending/cancelled order truth.
 *
 * <p>现在没有来源：次卡在会员营销库发，不向支付服务预占。支付服务来问时答「功能未开放」。
 */
@RestController
public class InternalSaleSourceEndpoint {
    private final ObjectProvider<EntitlementSaleSourcePort> sources;
    private final String token;
    public InternalSaleSourceEndpoint(ObjectProvider<EntitlementSaleSourcePort> sources,
            @Value("${shop.services.internal-token:}") String token) { this.sources=sources; this.token=token; }
    @PostMapping(EntitlementCoreInternal.SALE_SOURCE)
    public ResponseEntity<?> source(@RequestBody EntitlementCoreInternal.SaleSourceQuery r,
            @RequestHeader(value=InternalHttp.TOKEN_HEADER, required=false) String given) {
        return InternalServiceResponses.invoke(token,given, () -> {
            var owners=sources.orderedStream().filter(p -> p.supports(r.command().sourceRef())).toList();
            if (owners.size()!=1) throw BizException.of(ErrorCode.ENTITLEMENT_FEATURE_UNAVAILABLE);
            return owners.getFirst().saleSource(r.context(),r.command());
        });
    }
}
