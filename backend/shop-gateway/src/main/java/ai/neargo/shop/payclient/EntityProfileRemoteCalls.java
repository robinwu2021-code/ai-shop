package ai.neargo.shop.payclient;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.ServiceCallException;
import ai.neargo.svc.client.ServiceCalls;
import java.util.LinkedHashMap;
import java.util.function.Supplier;

/**
 * Preserve expected public errors without exposing internal bodies or creating a second retry
 * executor.
 */
public final class EntityProfileRemoteCalls {
  private EntityProfileRemoteCalls() {}

  public static <T> T call(Supplier<T> action) {
    try {
      return ServiceCalls.call(ServiceName.PAY, action);
    } catch (ServiceCallException failure) {
      if (failure.statusCode() == 400
          && (failure.remoteErrorField() != null || failure.remoteErrorReason() != null)) {
        // PAY names the rejected key and why (never the value) so the App can point at the field.
        // near-pay 内部口错误不带体、原因码只在 X-Internal-Error-Reason（A3 接口清单 §0），没字段时也带上原因。
        var details = new LinkedHashMap<String, Object>();
        if (failure.remoteErrorField() != null) details.put("field", failure.remoteErrorField());
        if (failure.remoteErrorReason() != null) details.put("reason", failure.remoteErrorReason());
        throw new BizDetailedException(ErrorCode.BAD_REQUEST, details);
      }
      throw BizException.of(
          switch (failure.statusCode()) {
            case 400 -> ErrorCode.BAD_REQUEST;
            case 403 -> ErrorCode.FORBIDDEN;
            case 404 -> ErrorCode.NOT_FOUND;
            case 409 -> ErrorCode.CONFLICT;
            default -> ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE;
          });
    }
  }
}
