package ai.neargo.shop.common;

import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.InternalServiceResponses;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;

/**
 * 内部接口的父类：请求体读不懂给 400、未预料的异常给 500，但**都先验令牌**，没有令牌一律 401，不泄漏接口是否存在。
 * 响应体为空，不带出异常内容。
 *
 * <p>做成父类而不是公共 advice：控制器自己的处理器总在任何 advice 之前。宿主里还有几个同为最高优先级、
 * 不限范围的 advice，改成 advice 后先后就不确定了；漏登记时还会落到「HTTP 200 加错误码」的全局处理上。
 */
public abstract class TokenFirstInternalEndpoint {
    protected final String token;

    protected TokenFirstInternalEndpoint(String token) {
        this.token = token;
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<?> malformed(HttpMessageNotReadableException failure, HttpServletRequest request) {
        return reject(request, ErrorCode.BAD_REQUEST);
    }

    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<?> unavailable(RuntimeException failure, HttpServletRequest request) {
        return reject(request, ErrorCode.INTERNAL_ERROR);
    }

    private ResponseEntity<?> reject(HttpServletRequest request, ErrorCode code) {
        return InternalServiceResponses.invoke(token, request.getHeader(InternalHttp.TOKEN_HEADER), () -> {
            throw BizException.of(code);
        });
    }
}
