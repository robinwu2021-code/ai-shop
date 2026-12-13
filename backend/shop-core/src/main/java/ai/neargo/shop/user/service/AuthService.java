package ai.neargo.shop.user.service;

import ai.neargo.shop.user.dto.UserVO;

/**
 * C 端登录建户（[API 清单 §2.1]）。
 *
 * <p>三种授权方式共用一条建户主干，差别只在「如何拿到一个稳定标识」：
 * 微信给 openid/unionid、短信给手机号、Apple 给 sub。
 * 主干只有一条，是因为「同一个人从小程序和 App 进来必须是同一个账号」——
 * 每种方式各建一套用户表，这个保证立刻消失。
 */
public interface AuthService {

    String GRANT_WECHAT_MP = "WECHAT_MP";
    /**
     * 端上对小程序静默登录的叫法（`shared:GrantType`）。<b>与 {@link #GRANT_WECHAT_MP}
     * 走同一分支</b>，两个名字同一件事。
     *
     * <p>为什么不统一成一个名字：端上把微信拆成三种场景（小程序静默 / 小程序取手机号 /
     * App 开放平台），而后端此刻只需要区分「拿到的是不是 jscode2session 能换的 code」。
     * 抹平成一个名字会把场景信息丢掉，而 {@code WX_OPEN} 换 openid 走的是
     * {@code sns/oauth2/access_token}，不是同一个端点 —— 迟早要分。
     * 保留 {@code WECHAT_MP} 不动是为了不动既有用例。
     */
    String GRANT_WX_MINI = "WX_MINI";
    String GRANT_PHONE_OTP = "PHONE_OTP";
    String GRANT_APPLE = "APPLE";
    /**
     * 手机号 + 密码。<b>与其它几种最本质的差别：它不建户</b>。
     *
     * <p>其余授权方式都是「登录即注册」——拿到一个稳定标识就给他开账号。
     * 密码不行：能用密码登录的前提是他<b>已经</b>设过密码，而设密码本身要先登录。
     * 所以这条路上「查无此人」与「没设过密码」都必须明确报错，
     * 不能悄悄建一个空账号——那会把「密码打错」变成「你的店不见了」。
     */
    String GRANT_PASSWORD = "PASSWORD";

    /**
     * 邮箱 + 验证码（TDD-B端邮箱验证码注册登录）。与 {@link #GRANT_PHONE_OTP} 一样「登录即注册」，
     * 但凭证是 {@code EMAIL}，<b>不与手机号账号合并</b>（ADR-051），也不参与员工匹配。
     */
    String GRANT_EMAIL_OTP = "EMAIL_OTP";

    /**
     * @param req 授权凭据 + 归因参数
     * @return token + 用户
     */
    LoginResult login(LoginCommand req);

    record VerifiedPrincipal(String type, String value, String userNo) {}

    /** Verify only: no account, credential or session writes. */
    VerifiedPrincipal verify(LoginCommand req);

    /**
     * 按人连错计数的键前缀（19 号方案 §5.1）：手机号 / Email 密码登录与门店代码登录共用一个人的额度，
     * 键是 {@code pwd:login:user:{userNo}}，规则 {@link #USER_PASSWORD_RULE}。只计失败，成功清零。
     */
    String USER_PASSWORD_KEY = "pwd:login:user:";
    ai.neargo.shop.common.ratelimit.RateRule USER_PASSWORD_RULE =
            new ai.neargo.shop.common.ratelimit.RateRule("pwd-login-user", java.time.Duration.ofMinutes(15), 10);

    /**
     * 直接按人核对密码（门店代码登录、店长用员工编号授权）：取这个人的 PASSWORD 凭证比对，不经手机号或邮箱找人。
     * 只比对、不签发会话、不计数（限流由调用方按 {@link #USER_PASSWORD_KEY} 做）；哈希需要升级时就地重写。
     *
     * @throws ai.neargo.shop.common.BizException 10457 没设过密码；10456 密码不对；账号停用 RISK_BLOCKED
     */
    default void verifyPasswordOf(String userNo, String rawPassword) {
        throw new UnsupportedOperationException();
    }

    /**
     * 给门店型员工建一个只用于 B 端的帐号（19 号方案 §15.1）：{@code account_origin = STAFF}，
     * {@code usr_identity} 只有一条 PASSWORD，不加任何标识类凭证；不进邀请台账。调用方负责事务。
     *
     * @return 新帐号的 user_no
     */
    default String createStaffAccount(String nickname, String rawPassword) {
        throw new UnsupportedOperationException();
    }

    /**
     * 门店型员工补手机号或 Email（19 号方案 §15.1、A13）：在他的 STAFF 帐号上登记这条凭证，之后可以用它登录 B 端。
     * 这条凭证已属于别的帐号时 70105 CONTACT_IN_USE，不合并。调用方负责先验过验证码、负责事务。
     */
    default void bindStaffContact(String userNo, String phone, String email) {
        throw new UnsupportedOperationException();
    }

    /** 这个手机号或 Email 是否已登记在任何帐号上（A13 发码前先挡）。 */
    default boolean contactTaken(String phone, String email) {
        throw new UnsupportedOperationException();
    }

    /** Trusted verified credential entry; never verifies a consumed OTP twice. */
    ai.neargo.shop.user.entity.UsrAccount enterVerified(VerifiedPrincipal principal, Boolean agreed, String marketCode);


    /** Verified phone chooses the canonical account; requires a valid mini session, never moves credentials/assets. */
    WxPhoneLoginResult loginByWxPhone(String currentToken, WxPhoneLoginCommand req);

    record WxPhoneLoginCommand(String phoneCode, String inviterNo, String merchantNo, Boolean agreed) {
    }

    record WxPhoneLoginResult(String token, UserVO user, boolean isNewUser, String wxRelation) {
    }

    /** 发送短信验证码。返回是否发送成功；验证码本身<b>绝不回传</b>。 */
    void sendOtp(String phone);

    /** 带发起人的发码。见 {@code OtpSendGuard} 的「按发起人」那一维 */
    void sendOtp(String phone, String senderKey);

    /**
     * 会话续期：发新 token 并**立即吊销旧的**（token rotation）。
     * 不吊销旧的话，每次续期都会多留一把可用的钥匙 —— 用户点一次「退出」也收不回来。
     */
    LoginResult refresh(String currentToken);

    void logout(String currentToken);

    /**
     * 免登录「切到商家端」：凭已登录的 C 端 {@code userNo} 换取商家令牌(btk_)。
     *
     * <p>按 {@code mch_account.user_no == userNo} 找店主身份：有则签发并返回 btk_（<b>不撤销</b>
     * 当前 ctk_，用户要继续留在 C 端）；没有则抛 {@link ai.neargo.shop.common.ErrorCode#NOT_A_MERCHANT}，
     * 前端据此引导去入驻。见 TDD-C端免登录切商家端。
     *
     * @return btk_ 前缀的商家令牌
     */
    String switchToMerchant(String userNo);

    /**
     * 这个 C 端用户现在的<b>经营身份</b>：{@code "OWNER"} / {@code "STAFF"} / {@code null}。
     *
     * <p>{@link #switchToMerchant} 的只读版：同样的判定顺序（店主 → 店员 → 都不是），
     * 但<b>不签任何会话、不抛业务码</b>。给 {@code /mp/user/profile} 用，
     * 让「我的」那一页按真实身份决定显示「商家运营」还是「我也想开店」。
     *
     * <p><b>为什么不能让端上自己判</b>：端上手里只有 {@code merchantNo}
     * （= {@code usr_account.entity_no}，「常去的店」），而<b>店员行与 C 端账号之间
     * 没有任何一列相连</b> —— 店员是店主在后台录手机号加进来的。靠它判的话，
     * 一个已经在两家店当店长的人，在「我的」页看到的仍然是「我也想开店」。
     *
     * <p>判据必须与 {@link #switchToMerchant} 一致。松一档的后果不是多显示一个入口，
     * 而是<b>点进去报「你还不是商家」</b> —— 页面刚告诉他他是。
     */
    String merchantRoleOf(String userNo);

    /**
     * 设置 / 修改登录密码。<b>调用方必须已登录</b>——当前会话就是授权。
     *
     * <p>不收「旧密码」：能调到这里说明他此刻已经用验证码或微信登进来了，
     * 那比旧密码更强的证明。要旧密码只会让「忘了密码」变成死路，
     * 而重设密码的正路本来就是「验证码登录进来再设」。
     */
    void setPassword(String userNo, String rawPassword);

    /** 这个人设过密码没有 —— 端上据此决定「密码登录」入口给不给、文案说什么 */
    boolean hasPassword(String userNo);

    /**
     * @param grantType  {@link #GRANT_WECHAT_MP} / {@link #GRANT_PHONE_OTP} / {@link #GRANT_APPLE}
     * @param principal  主体：code / 手机号 / identityToken
     * @param credential 凭据：验证码等
     * @param merchantNo 从店铺码进来时带上，用于进店归因与费率分档（C-ST-09）
     * @param inviterNo  邀请人
     * @param agreed     是否勾选协议 —— 注册的合规前置，必须留痕
     */
    /**
     * 按手机号<b>确保有一个账号</b>：有就返回它，没有就建一个（<b>不签发任何令牌</b>）。
     *
     * <p>为「没装过 App 的人电话下单」而有（P-4.1.4）：客服替他下的单必须落在一个
     * 真实账号上，否则那张单没有主人 —— 他看不到、付不了、也退不了。
     *
     * <p><b>走的就是登录那条 {@code findOrCreate}</b>，不另起一套建户逻辑：
     * 所以他日后用这个手机号登录时命中的是**同一个账号**，
     * 那张单自然出现在他的订单列表里 —— 「认领」不需要任何额外动作。
     *
     * <p>不签发令牌是这条与登录的唯一区别：客服替他建号，但不该拿到他的会话。
     *
     * @param phone 完整手机号。<b>只进不出</b> —— 返回值只有 userNo，
     *              调用方要展示时一律用后四位（B12：完整号码永远不出 UserQueryPort）
     * @return 这个手机号对应的 userNo
     */
    String ensureAccountByPhone(String phone);

    /**
     * 这个账号的经营地区（TDD-注册地区与三步建店 AC4）。存量账号 {@code usr_account.market} 为空、
     * 或查无此人时按部署默认（{@code shop.merchant.default-market}）—— 读的一侧一律走这里，不直接读列。
     */
    String accountMarket(String userNo);

    /**
     * 这个账号已验证的登录标识（TDD-注册地区与三步建店 AC12，个人中心显示「账号」用）：
     * 有手机号给手机号，没有给邮箱（归一化地址）；都没有（如只有微信）或查无此人为 null。
     *
     * <p>手机号优先：手机号账号也可能日后绑邮箱，而它登录时认的一直是手机号。
     */
    String loginIdentifier(String userNo);

    /**
     * @param marketCode 注册地区（TDD-注册地区与三步建店 AC1–AC3）。<b>只在建号那一刻生效</b>，
     *                   已有账号忽略；不在 {@code shop.merchant.registration-markets} 内时落部署默认。
     *                   C 端与旧端不传 = 部署默认，与今天等价
     */
    record LoginCommand(String grantType, String principal, String credential,
                        String merchantNo, String inviterNo, Boolean agreed, String marketCode) {

        /** 不带注册地区的旧构造：C 端、员工与各处内部调用照旧用它。 */
        public LoginCommand(String grantType, String principal, String credential,
                            String merchantNo, String inviterNo, Boolean agreed) {
            this(grantType, principal, credential, merchantNo, inviterNo, agreed, null);
        }
    }

    record LoginResult(String token, UserVO user) {
    }
}
