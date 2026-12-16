package ai.neargo.shop.merchantbridge.port;

import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.merchant.service.MerchantStaffService;
import ai.neargo.shop.spi.merchant.StaffOperatorPort;
import java.util.List;
import org.springframework.stereotype.Component;

/** {@link StaffOperatorPort} 转给 {@link MerchantStaffService#operatorOf}，与 {@code /biz/context.staffNo} 同一个来源。 */
@Component
public class StaffOperatorPortImpl implements StaffOperatorPort {

    private final MerchantStaffService staff;

    public StaffOperatorPortImpl(MerchantStaffService staff) {
        this.staff = staff;
    }

    @Override
    public String staffNo(String merchantNo, String principal, boolean staffSession) {
        var user = new LoginUser(Realm.MERCHANT, staffSession ? SubjectKind.MCH : SubjectKind.USR, principal, null,
                List.of(), List.of(), null, null);
        return staff.operatorOf(merchantNo, user).staffNo();
    }
}
