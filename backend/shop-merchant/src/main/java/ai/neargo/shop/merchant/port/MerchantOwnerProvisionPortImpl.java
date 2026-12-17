package ai.neargo.shop.merchant.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.entity.MchLogin;
import ai.neargo.shop.merchant.entity.MchLoginCredential;
import ai.neargo.shop.merchant.service.MerchantLoginService;
import ai.neargo.shop.spi.user.MerchantOwnerProvisionPort;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** {@link MerchantOwnerProvisionPort} 实现：查 / 建 {@code mch_login}（scope_key='*'）。 */
@Component
public class MerchantOwnerProvisionPortImpl implements MerchantOwnerProvisionPort {

    private final MerchantLoginService logins;

    public MerchantOwnerProvisionPortImpl(MerchantLoginService logins) {
        this.logins = logins;
    }

    @Override
    public String ensureByPhone(String phone, String market) {
        var found = logins.findByCredential("*", MchLoginCredential.PHONE, phone);
        if (found.isPresent()) {
            if (!MchLogin.ACTIVE.equals(found.get().getStatus())) {
                throw BizException.of(ErrorCode.OWNER_ACCOUNT_UNAVAILABLE);
            }
            return found.get().getLoginNo();
        }
        return logins.createGlobal(null, MchLoginCredential.PHONE, phone, MchLogin.ORIGIN_SIGNUP, market)
                .getLoginNo();
    }

    @Override
    public Optional<String> registeredByEmail(String email) {
        if (email == null || email.isBlank()) return Optional.empty();
        return logins.findByCredential("*", MchLoginCredential.EMAIL, email)
                .filter(l -> MchLogin.ACTIVE.equals(l.getStatus()))
                .map(MchLogin::getLoginNo);
    }
}
