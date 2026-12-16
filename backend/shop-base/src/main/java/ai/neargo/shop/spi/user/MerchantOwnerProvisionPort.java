package ai.neargo.shop.spi.user;

import java.util.Optional;

/**
 * platform → merchant：替商家建店时<b>确定老板是哪个商家全局登录人</b>（TDD-商家端独立登录与员工帐号 AC17）。
 *
 * <p>运营代商家进件、建自营店都要先有老板。老板是商家登录人（{@code mch_login}，与会员帐号分开），
 * 返回的号就是老板会话的主体号，写进申请单 / 主体的 owner 列；不建、不碰会员帐号。
 */
public interface MerchantOwnerProvisionPort {

    /**
     * 按手机找全局登录人；没有就建一个（{@code origin=SIGNUP}、不设密码，老板首次用验证码登录）。
     *
     * @param market 新建时写入的经营市场；已有登录人时不改
     * @throws ai.neargo.shop.common.BizException {@code OWNER_ACCOUNT_UNAVAILABLE}：已有登录人但已停用
     */
    String ensureByPhone(String phone, String market);

    /** 只认已有的、可用的 Email 全局登录人；不建、不发验证码。 */
    Optional<String> registeredByEmail(String email);
}
