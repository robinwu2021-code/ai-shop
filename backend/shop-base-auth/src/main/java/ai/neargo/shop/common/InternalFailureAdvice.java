package ai.neargo.shop.common;

import ai.neargo.shop.svc.InternalServiceResponses;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.HandlerMethod;

/**
 * 只管标了 {@link InternalFailureStatus} 的 Controller，排在全局异常处理之前。响应体为空：不把对方的业务内容带进错误输出。
 *
 * <p>不扫描 {@code ai.neargo.shop.common} 的独立服务要自己 {@code @Import} 它。
 */
@RestControllerAdvice(annotations = InternalFailureStatus.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class InternalFailureAdvice {

    @ExceptionHandler(BizException.class)
    public ResponseEntity<Void> businessFailure(BizException failure, HandlerMethod handler) {
        var rule = AnnotatedElementUtils.findMergedAnnotation(handler.getBeanType(), InternalFailureStatus.class);
        var response = ResponseEntity.status(status(rule, failure.errorCode()));
        if (rule.coded()) {
            response.header(InternalServiceResponses.ERROR_CODE_HEADER, failure.errorCode().name());
        }
        return response.build();
    }

    /** 某个 Controller 的对照结果，供对照测试逐码核对。 */
    public static int status(InternalFailureStatus rule, ErrorCode code) {
        for (var special : rule.on()) {
            for (var named : special.codes()) {
                if (named == code) {
                    return special.status();
                }
            }
        }
        if (rule.base() == InternalFailureStatus.Base.SHARED) {
            return InternalServiceResponses.statusOf(code);
        }
        return switch (code) {
            case BAD_REQUEST -> 400;
            case FORBIDDEN -> 403;
            case NOT_FOUND -> 404;
            case CONFLICT -> 409;
            default -> rule.fallback();
        };
    }
}
