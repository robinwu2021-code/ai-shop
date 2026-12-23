package ai.neargo.shop.merchantbridge;

import ai.neargo.shop.commercebridge.PlatstoreStores;
import ai.neargo.shop.merchant.service.MerchantAccountService.Blocker;
import ai.neargo.shop.merchant.service.MerchantStaffService;
import ai.neargo.shop.spi.trade.OpenOrderPort;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * What stops an owner from deleting their account (TDD-商户App统一登录与账号 endpoint 7, D14 option B).
 *
 * <p>Stores themselves are not a blocker: deletion freezes them read-only. What must be settled first is
 * money and goods in flight — open store orders, collected money not yet settled (near-pay answers, see
 * {@link MerchantPayUnsettledChecks}), paid plan periods still running —
 * plus the buyer-side check the mini-program always had.
 */
@Component
public class MerchantDeregisterChecks {

    public static final String OPEN_ORDERS = "OPEN_ORDERS";
    public static final String PAID_PLAN_ACTIVE = "PAID_PLAN_ACTIVE";

    private final MerchantStaffService staff;
    private final OpenOrderPort openOrders;
    private final ObjectProvider<PlatstoreStores> mall;
    private final MerchantPayUnsettledChecks pay;

    public MerchantDeregisterChecks(MerchantStaffService staff, OpenOrderPort openOrders,
                                    ObjectProvider<PlatstoreStores> mall,
                                    MerchantPayUnsettledChecks pay) {
        this.staff = staff;
        this.openOrders = openOrders;
        this.mall = mall;
        this.pay = pay;
    }

    /** 老板注销商家帐号前的拦截项；{@code loginNo} 是商家登录人号。买家订单属于会员帐号，不在这里拦 */
    public List<Blocker> blockers(String loginNo) {
        List<Blocker> out = new ArrayList<>();
        List<String> stores = staff.ownedStoreNos(loginNo);
        List<String> entities = staff.ownedEntityNos(loginNo);

        List<String> busy = new ArrayList<>();
        long open = 0;
        for (String store : stores) {
            long n = openOrders.countOpenByStore(store) + openOrders.countOpenAfterSalesByStore(store);
            if (n > 0) {
                busy.add(store);
                open += n;
            }
        }
        if (open > 0) out.add(new Blocker(OPEN_ORDERS, (int) open, busy));

        out.addAll(pay.blockers(entities));

        List<String> paid = paidPlanStores(stores);
        if (!paid.isEmpty()) out.add(new Blocker(PAID_PLAN_ACTIVE, paid.size(), paid));

        return Collections.unmodifiableList(out);
    }

    /** Owned stores with a cash-paid plan period that has not ended. A mall that cannot answer fails the check. */
    private List<String> paidPlanStores(List<String> stores) {
        PlatstoreStores plans = mall.getIfAvailable();
        return stores.isEmpty() || plans == null ? List.of() : plans.paid(stores, System.currentTimeMillis());
    }
}
