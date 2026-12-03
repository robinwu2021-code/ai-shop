package ai.neargo.shop.pay.client;

import java.util.List;
import java.util.Set;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.PostExchange;

/**
 * near-pay v2 的 B 端内部口（{@code /internal/pay/v2/biz/stores/**}）。v1 的应用授权三口在 v2 固定 409，
 * 授权、查询、撤销都走这里（TDD-主应用对接near-pay-v2 §1.2、D4）。可信来源网关已认人，near-pay 按 {@code operatorNo} 复核当前成员身份。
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

    /** 本店全部授权（含已撤销，看 status），不分页；成员要有 {@code app.grant.query}（near-pay 提交 b89aa4b5） */
    @GetExchange(PREFIX + "/app-grants")
    V2Response<List<AppGrant>> appGrants(@PathVariable("storeNo") String storeNo,
                                         @RequestParam("operatorNo") String operatorNo);

    /** 按 appNo 撤销；{@code expectedVersion} 取查询回的当前版本 */
    @PostExchange(PREFIX + "/app-grants/{appNo}/revoke")
    V2Response<AppGrant> revokeApp(@PathVariable("storeNo") String storeNo, @PathVariable("appNo") String appNo,
                                   @RequestBody RevokeCommand command);

    record RevokeCommand(String operatorNo, String requestNo, Long expectedVersion, String reason) {
    }

    /** {@code grantedAt} / {@code revokedAt} 为毫秒 */
    record AppGrant(String appNo, String appName, String storeNo, String merchantNo, List<String> actions,
                    List<String> effectiveActions, String status, String grantedBy, Long grantedAt,
                    String revokedBy, Long revokedAt, long version) {
    }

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
