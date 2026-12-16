package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.api.access.*;
import ai.neargo.commerce.api.mall.MallException;
import ai.neargo.shop.common.ApiResult;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class CommerceAccessErrors {
    private static final Logger log = LoggerFactory.getLogger(CommerceAccessErrors.class);

    @ExceptionHandler(MallException.class)
    ResponseEntity<Object> mall(MallException failure) {
        var reply = new ShopMallEnvelope().failure(failure.code());
        return ResponseEntity.status(reply.status()).body(reply.body());
    }

    @ExceptionHandler(AccessDenied.class)
    ResponseEntity<ApiResult<Map<String, String>>> denied(AccessDenied failure) {
        var status = failure.status();
        // 检查本身出了系统故障（读授权、订阅失败等）：这里是它唯一的记录点，此前被转成 503 后无从定位
        if (status == AccessStatus.CHECK_UNAVAILABLE && failure.getCause() != null) {
            log.error("commerce.end_access_unavailable cause={}", failure.getCause().getClass().getName(), failure.getCause());
        }
        return ResponseEntity.status(ShopCommerceEndContextAdapter.http(status))
                .body(
                        new ApiResult<>(
                                ShopCommerceEndContextAdapter.errorCode(status),
                                status.name(),
                                Map.of("nextAction", failure.nextAction())));
    }
}
