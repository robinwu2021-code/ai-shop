package ai.neargo.shop.payclient.port;

import ai.neargo.shop.pay.client.port.RemotePaymentPort;
import java.util.Locale;
import java.util.Map;

/** near-pay 收单接口的调用方码与凭据：调用方码按业务类型定（MALL / FOOD），凭据取 shop.pay.internal-caller-credentials。 */
final class AcquiringCallers {

    private AcquiringCallers() {
    }

    static String appOf(String bizType) {
        return RemotePaymentPort.appOf(bizType);
    }

    /**
     * 键比对不区分大小写与分隔符（环境变量经 relaxed binding 后键会变形，同 {@code PayCallerHeaders}）。
     * 没配凭据直接报错：near-pay 关闭开放模式后会按凭据拒绝，早报比第一次付款才 401 好查。
     */
    static String credential(Map<String, String> credentials, String app) {
        String want = norm(app);
        return credentials.entrySet().stream()
                .filter(e -> norm(e.getKey()).equals(want) && e.getValue() != null && !e.getValue().isBlank())
                .map(Map.Entry::getValue).findFirst()
                .orElseThrow(() -> new IllegalStateException("PAY_INTERNAL_CALLER_NOT_CONFIGURED: " + app));
    }

    private static String norm(String k) {
        return k == null ? "" : k.toLowerCase(Locale.ROOT).replaceAll("[-_.]", "");
    }
}
