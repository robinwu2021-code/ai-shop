package ai.neargo.shop.portal.biz.pay;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.pay.client.PayBizFunds.Accounts;
import ai.neargo.shop.pay.client.PayBizFunds.Daily;
import ai.neargo.shop.pay.client.PayBizFunds.Overview;
import ai.neargo.shop.pay.client.PayBizFunds.PayoutPage;
import ai.neargo.shop.pay.client.PayBizFunds.Rates;
import ai.neargo.shop.pay.client.PayBizFunds.Reconcile;
import ai.neargo.shop.pay.client.PayBizInternalApi;
import ai.neargo.shop.pay.client.PortResult;
import ai.neargo.shop.payclient.FundsDailyMerge;
import ai.neargo.shop.payclient.impl.RemoteBizPaymentAppService;
import ai.neargo.svc.client.ServiceCallException;
import java.util.List;
import java.util.TreeSet;
import java.util.function.Supplier;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 商户资金页（TDD-商户App资金）：只看，不动钱。数字都来自 near-pay，这里只认人、判权、定门店、转发。
 *
 * <p>费用等字段可能是 null，意思是<b>不知道</b>，照样回 null，不换成 0；端上显示「待确认」。
 */
@Profile("api")
@RestController
public class BizFundsController {

    /** 合并范围逐店查，门店太多会拖很久 */
    static final int MAX_ENTITY_STORES = 50;

    private final PayBizInternalApi pay;

    public BizFundsController(PayBizInternalApi pay) {
        this.pay = pay;
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.FINANCE + "')")
    @GetMapping("/biz/fund/overview")
    public Overview overview(@RequestParam(required = false) String from, @RequestParam(required = false) String to) {
        String store = BizContext.requireStoreNo();
        return call(() -> pay.fundsOverview(store, operator(), from, to));
    }

    /** @param scope STORE 当前门店（默认）/ ENTITY 主体名下全部门店，只有店主能看 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.FINANCE + "')")
    @GetMapping("/biz/fund/daily")
    public Daily daily(@RequestParam(required = false) String month, @RequestParam(required = false) String from,
                       @RequestParam(required = false) String to, @RequestParam(defaultValue = "STORE") String scope) {
        String store = BizContext.requireStoreNo();
        if ("STORE".equals(scope)) return call(() -> pay.fundsDaily(store, operator(), month, from, to));
        if (!"ENTITY".equals(scope)) throw BizException.of(ErrorCode.BAD_REQUEST);
        BizContext me = BizContext.current();
        if (!me.owner()) throw BizException.of(ErrorCode.FORBIDDEN);
        if (me.storeNos().size() > MAX_ENTITY_STORES) throw BizException.of(ErrorCode.FUNDS_ENTITY_TOO_MANY_STORES);
        return FundsDailyMerge.entity(new TreeSet<>(me.storeNos()).stream()
                .map(s -> call(() -> pay.fundsDaily(s, operator(), month, from, to))).toList());
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.FINANCE + "')")
    @GetMapping("/biz/fund/payout/list")
    public PayoutPage payouts(@RequestParam(required = false) List<String> status,
                              @RequestParam(required = false) String channel, @RequestParam(required = false) String from,
                              @RequestParam(required = false) String to, @RequestParam(required = false) String cursor,
                              @RequestParam(required = false) Integer size) {
        String store = BizContext.requireStoreNo();
        return call(() -> pay.fundsPayouts(store, operator(), status, channel, from, to, cursor, size));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.FINANCE + "')")
    @GetMapping("/biz/fund/reconcile")
    public Reconcile reconcile(@RequestParam(required = false) String from, @RequestParam(required = false) String to) {
        String store = BizContext.requireStoreNo();
        return call(() -> pay.fundsReconcile(store, operator(), from, to));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.FINANCE + "')")
    @GetMapping("/biz/fund/rate/list")
    public Rates rates() {
        String store = BizContext.requireStoreNo();
        return call(() -> pay.fundsRates(store, operator()));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.FINANCE + "')")
    @GetMapping("/biz/fund/account/list")
    public Accounts accounts() {
        String store = BizContext.requireStoreNo();
        return call(() -> pay.fundsAccounts(store, operator()));
    }

    private static String operator() {
        return SecurityUtils.currentUserNo();
    }

    /** 支付服务查不到一律回 10505，不拿 0 或空列表顶替 */
    private static <T> T call(Supplier<PortResult<T>> query) {
        try {
            return RemoteBizPaymentAppService.unwrap(query);
        } catch (ServiceCallException e) {
            throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
        }
    }
}
