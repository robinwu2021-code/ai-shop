package ai.neargo.shop.portal.internal;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.user.MerchantOperatorAccessInternalApi;
import ai.neargo.shop.spi.user.MerchantOperatorAccessPort;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.InternalServiceResponses;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Machine credentials guard the owner read; a false result is an explicit denial, an unavailable owner is 503. */
@RestController
public class InternalMerchantOperatorAccessController {
    private final MerchantOperatorAccessPort access;
    private final String token;

    public InternalMerchantOperatorAccessController(MerchantOperatorAccessPort access,
            @Value("${shop.services.internal-token:}") String token) {
        this.access = access;
        this.token = token;
    }

    @PostMapping(MerchantOperatorAccessInternalApi.ACCESS_PATH)
    public ResponseEntity<?> operatorAccess(@RequestBody MerchantOperatorAccessPort.Query query,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        try {
            return InternalServiceResponses.invoke(token, given, () -> {
                try { return access.allowed(query); }
                catch (IllegalStateException conflict) { throw BizException.of(ErrorCode.CONFLICT); }
            });
        } catch (RuntimeException unavailable) {
            // 全局异常处理返回 200 错误信封，不能让它冒充「无权限」
            return ResponseEntity.status(503).build();
        }
    }
}
