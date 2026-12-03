package ai.neargo.shop.pay.client;

import java.util.List;
import java.util.Set;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

/**
 * near-pay v2 的 B 端内部口（{@code /internal/pay/v2/biz/stores/**}）。v1 的应用授权三口在 v2 固定 409，
 * 授权改走这里（TDD-主应用对接near-pay-v2 §1.2）。可信来源网关已认人，near-pay 按 {@code operatorNo} 复核当前成员身份。
 *
 * <p>回包是 near-pay 门户的统一壳 {@link V2Response}（{@code code=0} 成功），与 v1 内部口的 {@link PortResult} 不同。
 */
public interface PayBizV2InternalApi {

    String PREFIX = "/internal/pay/v2/biz/stores/{storeNo}";

    /**
     * 授权（或改动作）。{@code expectedVersion} = 该应用在该门店最近一行授权的版本，没有授权过为 0；
     * 同一 {@code requestNo} 重放幂等。
     */
    @PostExchange(PREFIX + "/app-grants/{appNo}")
    V2Response<Granted> grantApp(@PathVariable("storeNo") String storeNo, @PathVariable("appNo") String appNo,
                                 @RequestBody GrantCommand command);

    record GrantCommand(String operatorNo, Set<String> actions, String requestNo, Long expectedVersion, String reason) {
    }

    record Granted(String appNo, String storeNo, String merchantNo, List<String> actions, String status, long version) {
    }

    /** near-pay 门户的统一回包：{@code code=0} 成功 */
    record V2Response<T>(int code, String message, T data, String requestId) {
        public static final int OK = 0;

        public boolean ok() {
            return code == OK;
        }
    }
}
