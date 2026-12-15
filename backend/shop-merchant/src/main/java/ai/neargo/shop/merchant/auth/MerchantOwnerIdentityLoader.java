package ai.neargo.shop.merchant.auth;

import ai.neargo.auth.store.IdentityLoader;
import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.merchant.entity.MchLogin;
import ai.neargo.shop.merchant.service.MerchantLoginService;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * 商家端池里 {@link SubjectKind#USR} 会话的主体：商家全局登录人（老板，{@code mch_login.login_no}）。
 *
 * <p>TDD-商家端独立登录与员工帐号 W3：此前这里用的是会员加载器（{@code usr_account}），老板借会员帐号登录商家端。
 * 现在商家端与会员分开，B 端池的 USR 只认商家登录表；主体类型名沿用 USR（它在交易、支付的委托身份契约与
 * 已落库的操作人类型里都出现，改名要动契约，见 TDD §6 偏差 2）。员工登录人不会以 USR 进来（员工会话是 MCH）。
 */
@Component
public class MerchantOwnerIdentityLoader implements IdentityLoader<LoginUser> {

    private final MerchantLoginService logins;

    public MerchantOwnerIdentityLoader(MerchantLoginService logins) {
        this.logins = logins;
    }

    @Override
    public Optional<LoginUser> load(String loginNo) {
        return logins.byNo(loginNo).filter(MchLogin::global).filter(MchLogin::usable)
                .map(l -> LoginUser.merchantByUser(l.getLoginNo(), l.getDisplayName() == null ? "" : l.getDisplayName()));
    }

    @Override
    public SubjectKind kind() {
        return SubjectKind.USR;
    }
}
