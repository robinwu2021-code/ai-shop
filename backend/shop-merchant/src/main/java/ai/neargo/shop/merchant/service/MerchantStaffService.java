package ai.neargo.shop.merchant.service;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.merchant.dto.StaffVO;
import java.util.List;
import java.util.Map;

/**
 * 商家员工账号（B-11.10）。
 *
 * <p><b>员工有自己的登录身份，不依赖 C 端账号</b>。早先的设计强制绑 C 端账号，
 * 理由是「店员多半已是 C 端用户」——那只在小程序里成立。在 App 上，
 * 要求店员先注册成消费者才能上班，是把雇佣关系硬塞进一个消费关系里。
 *
 * <p>两条登录路径解析到<b>同一条员工记录</b>：
 * 小程序走 C 端账号（{@code user_no}），App 走员工手机号（{@code login_phone}）。
 */
public interface MerchantStaffService {
    /** 当前岗位名称只用于显示，鉴权仍按角色编码和权限点。 */
    Map<String, String> localRoleNames(String entity, List<String> codes);


    /**
     * 员工登录（App 路径）。手机号 + 验证码，<b>不建 C 端账号</b>。
     *
     * <p>没有密码：小店里没有人能帮店员重置密码，而短信验证码不需要记。
     *
     * @return 令牌；该手机号不是任何主体的在职员工时抛 403 ——
     *         <b>不是「账号不存在」</b>，那会把「谁是这家店的员工」变成一条可枚举的信息
     */
    String loginByPhone(String phone, String code);

    /**
     * 发一个员工会话，<b>不校验验证码</b> —— 调用方必须已经验过。
     *
     * <p>为统一登录而拆出来：`/biz/auth/login` 现在一个端点同时管老板与店员，
     * 而验证码是<b>一次性</b>的。先走消费者登录（那一步消费掉验证码、顺带
     * 「登录即注册」）、再回头判这个手机号是不是店员时，码已经用掉了 ——
     * 两条路各验一次的写法在这里必然失败，且失败得像「验证码错了」。
     *
     * @return 该手机号的在职员工会话；不是员工则 {@link java.util.Optional#empty()}
     *         —— 这里不抛 403，因为「不是员工」在统一登录里是正常分支（他是老板或新用户）
     */
    java.util.Optional<String> issueStaffSession(String phone);

    /**
     * 这个 principal 的员工登录手机号；不是员工就返回空串。
     *
     * <p>{@code principal} 两条路径都认（{@code user_no} 或 {@code mch_account_no}），
     * 与 {@code BizIdentityResolver} 同一口径 —— 两处分岔的话，
     * 会出现「作用域解析得到、档案查不到」这种自相矛盾的响应。
     */
    String loginPhoneOf(String principal);

    record ProfileDetails(String displayName, String loginPhone) {}

    /**
     * 当前操作人（06 号契约 §6.1 {@code /biz/context}、§6.6）。{@code staffNo} 一律是 {@code mch_account_no}：
     * 员工取自己的帐号，老板取本主体的 OWNER 帐号；它也是 {@code X-Staff-No}、授权单申请人与店长、刷卡操作人的号。
     *
     * @param userNo       用户号（{@code usr_account}）；员工还没绑用户帐号时为空
     * @param employeeCode 工号，可空、可改，<b>不作身份</b>
     */
    record Operator(String userNo, String staffNo, String displayName, String employeeCode) {}

    /** 当前会话在这个主体下的操作人；找不到在职帐号时 staffNo 为空 */
    Operator operatorOf(String merchantNo, LoginUser user);

    /**
     * 店长授权用：刚用 {@code principal}（手机号或邮箱）+ 密码验过的用户 {@code userNo}，在这个主体下的在职帐号号。
     * 老板帐号与已绑定用户的员工帐号按用户号认；还没绑用户的员工帐号按登录手机号或邮箱认。老板优先。找不到为空。
     */
    String accountOfLogin(String merchantNo, String userNo, String principal);
    ProfileDetails profileDetails(LoginUser user);

    /** 当前登录账号的显示名（用户名）。空串 = 没设过。按 principal 自查，不受数据域约束。 */
    String displayNameOf(String principal);

    /** 改当前登录账号的显示名（用户名）。空白或超长则拒。店员改的是自己那一行，不碰别人。 */
    void renameSelf(String principal, String displayName);

    // ---------------------------------------------------------------- 员工管理（B-11.10）

    /** 本主体的员工列表（含已停用的）。停用的也要看得见 —— 看不见的话没人能把他重新启用。 */
    java.util.List<StaffVO> list(String merchantNo);

    record PasswordTarget(String mchAccountNo, String employeeCode, String maskedName) {}

    /** 精确查找本店可协助的门店型账号，不返回联系方式或其他门店资料。 */
    default PasswordTarget passwordTarget(String merchantNo, String storeNo, String actorNo, String employeeCode) {
        throw new UnsupportedOperationException();
    }

    /**
     * 新增员工。
     *
     * <p><b>不发密码、不建 C 端账号</b>：加一行记录，他用自己的手机号 + 验证码就能登录。
     * 让店长替店员设密码，等于店长知道店员的密码。
     *
     * <p>同一手机号在同一主体下只能有一条（库上有唯一键兜底）。
     * 重复添加时**把已停用的那条重新启用**，而不是报「已存在」——
     * 店员离职再回来是常事，报错只会让店长去建一个带后缀的假号码。
     */
    StaffVO add(String merchantNo, String loginPhone, String displayName);

    StaffVO addWithLogin(String merchantNo, String loginPhone, String displayName,
                         String loginEmail, String employeeCode, String storeNo, String role);

    /**
     * 停用 / 启用员工。
     *
     * <p><b>老板不能被停用</b>：停掉之后这个主体就没有人能管了，
     * 而恢复它需要平台介入 —— 一个能把自己锁在门外的按钮不该存在。
     *
     * <p>停用**不删门店授权**：他回来时授权还在。真要收回授权是另一个动作。
     */
    StaffVO setStatus(String merchantNo, String mchAccountNo, boolean active);

    /**
     * 改员工的登录方式（{@code POST /biz/staff/login}，09 §6、§0.6）：手机号、邮箱、员工编号，传哪项改哪项。
     *
     * <p>与加员工同一套唯一性：本主体内任一登录方式不能撞到别人（409）。老板不走这里 ——
     * 他用全局登录人登录，改号走自己的帐号设置。
     * 换了手机号或邮箱就踢掉他的在线会话：原来那个号背后可能是另一个人。
     * 设的是绝对值，同一请求重放得到同一结果。
     */
    StaffVO updateLogin(String merchantNo, String mchAccountNo, String loginPhone, String loginEmail,
                        String employeeCode);

    /**
     * 加员工页的默认员工编号（19 号方案 A9）：主体内现有纯数字编号最大值 + 1（至少 1002）。
     * 只是建议、不占号；真正分配在加员工时锁主体后完成。
     */
    /**
     * 门店型员工（19 号方案 §15.5 A7）：建本主体登录人（只有密码、没有手机 / Email）与成员行、授门店角色，
     * 密码设为临时密码（必须改，带到期时间与发放人）。门店与角色必填（门店型只能进这家店）。
     */
    default StaffVO addStoreOnly(String merchantNo, String displayName, String employeeCode, String storeNo,
                                 String role, String tempPassword, java.time.LocalDateTime tempExpiresAt,
                                 String issuedBy) {
        throw new UnsupportedOperationException();
    }

    /**
     * 重发临时密码的对象（A12）：本主体启用中的员工（不再限门店型，表结构方案 §13-②）。{@code byOwner=false}（店长）时
     * 还要求他在 {@code actorStoreNo} 有角色、且所有角色都不是店长 —— 否则 70006 TARGET_NOT_MANAGEABLE。
     *
     * @return 目标员工的商家登录人号（login_no）
     */
    default String tempPasswordTarget(String merchantNo, String mchAccountNo, boolean byOwner, String actorStoreNo) {
        throw new UnsupportedOperationException();
    }

    /**
     * A1 建员工（表结构方案 §11.2）：建本主体登录人 + 成员行（+ 本店角色）。{@code password} 有则用之；
     * 没有则用预设密码并要求首登改密；没配预设密码 → 400 {@code DEFAULT_PASSWORD_NOT_CONFIGURED}。
     * 手机 / Email 都没有时是门店型，门店与角色必填。重新加回已有员工时，只有明确传了密码才覆盖。
     */
    default StaffVO create(String merchantNo, String loginPhone, String loginEmail, String displayName,
                           String employeeCode, String storeNo, String role, String password, String issuedBy) {
        throw new UnsupportedOperationException();
    }

    /**
     * A2 重设员工密码：不传用预设密码并要求首登改密。范围同临时密码（老板：本主体员工；店长：本店非店长员工），
     * 不能重设老板与全局登录人。吊销该员工全部会话，记 {@code STAFF_PWD_RESET}。
     */
    default StaffVO resetPassword(String merchantNo, String mchAccountNo, String password, boolean byOwner,
                                  String actorStoreNo, String issuedBy) {
        throw new UnsupportedOperationException();
    }

    /** A3：带店长范围的 {@link #updateLogin(String, String, String, String, String)}（表结构方案 §13-①） */
    default StaffVO updateLogin(String merchantNo, String mchAccountNo, String loginPhone, String loginEmail,
                                String employeeCode, boolean byOwner, String actorStoreNo) {
        throw new UnsupportedOperationException();
    }

    /** A4 员工本人改密码：与预设密码相同 → 400 {@code SAME_AS_DEFAULT_PASSWORD}；吊销本人其他会话 */
    default void changeOwnPassword(String mchAccountNo, String password, String keepToken) {
        throw new UnsupportedOperationException();
    }

    /** A5 第一步的校验：手机 / Email 恰好一个、格式按主体市场、本主体里别人用着 → 70105；返回主体号 */
    default String ownContactTarget(String mchAccountNo, String loginPhone, String loginEmail) {
        throw new UnsupportedOperationException();
    }

    /** A5 第二步：验证码已验过，写已验证的手机 / Email，吊销本人其他会话，记 {@code STAFF_CONTACT_CHANGE} */
    default StaffVO setOwnContact(String mchAccountNo, String loginPhone, String loginEmail, String keepToken) {
        throw new UnsupportedOperationException();
    }

    /** 记下新临时密码（A12）：要求改密、过期时间、发放人；吊销他的全部会话；写「重發臨時密碼」（不含密码） */
    default void markTempPassword(String merchantNo, String mchAccountNo, java.time.LocalDateTime expiresAt,
                                  String issuedBy) {
        throw new UnsupportedOperationException();
    }

    /**
     * 门店型转联络型的对象与校验（A13）：本主体门店型员工；手机号或 Email 恰好一个；本主体里别人用着 → 70105。
     *
     * @return 目标员工的商家登录人号（login_no）
     */
    default String contactTarget(String merchantNo, String mchAccountNo, String loginPhone, String loginEmail) {
        throw new UnsupportedOperationException();
    }

    /** 门店型转联络型（A13）：写手机号或 Email、{@code account_kind = CONTACT}；密码不变 */
    default StaffVO convertToContact(String merchantNo, String mchAccountNo, String loginPhone, String loginEmail) {
        throw new UnsupportedOperationException();
    }

    default String suggestEmployeeCode(String merchantNo) {
        throw new UnsupportedOperationException();
    }

    /**
     * 授权到店：给这个员工在某家门店一个角色。
     *
     * <p><b>逐店授权</b>，A 店店长可以同时是 B 店店员 —— 这是小连锁的常态：
     * 老店的店长去新店帮忙，但新店不归他管。
     *
     * <p>{@code role} 传空表示<b>收回这家店的授权</b>。
     */
    /**
     * 授予或撤销**一个**门店角色（V18 起一人一店可多角色）。
     *
     * <p><b>增量式，不是覆盖式</b>：这一次只动 {@code role} 这一个角色，不碰别的。
     * 覆盖式在多角色下是错的 —— 老板想「再加一个配送员」，结果把「店员」冲掉了。
     *
     * @param granted true 授予、false 撤销。撤到一个不剩 = 从这家店移除他
     */
    StaffVO grantStore(String merchantNo, String mchAccountNo, String storeNo,
                       String role, boolean granted);

    /**
     * 员工与授权的变更记录（B-11.10.3），倒序。
     *
     * <p><b>为什么要有它</b>：授权变更是权限扩散的唯一入口 —— 加人、停用、
     * 给角色、撤角色。别的动作都有业务单据兜底，唯独这几个做完就没了，
     * 三个月后问「谁把张三提成了店长」答不出来。
     *
     * @param targetAccountNo 只看某个人的；传空看全部
     */
    java.util.List<ai.neargo.shop.merchant.dto.StaffLogVO> logs(String merchantNo,
                                                                String targetAccountNo);

    // ------------------------------------------------------------ account self-service (TDD-商户App统一登录与账号)

    /** 这个商家登录人（老板）当老板的在用主体。 */
    java.util.List<String> ownedEntityNos(String loginNo);

    /** Stores of the entities returned by {@link #ownedEntityNos}. */
    java.util.List<String> ownedStoreNos(String loginNo);

    /**
     * 老板注销商家帐号：他的成员行全部停用、会话吊销，他拥有的门店转为停用（只读）。
     * 只动商家端；会员帐号不受影响（TDD-商家端独立登录与员工帐号 §6 偏差 4）。
     */
    void retireOwner(String loginNo);
}
