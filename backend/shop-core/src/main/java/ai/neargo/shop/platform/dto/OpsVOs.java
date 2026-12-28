package ai.neargo.shop.platform.dto;

import ai.neargo.shop.spi.user.MerchantAdminPort;

import java.util.List;

/** 平台端对外结构。 */
public final class OpsVOs {

    private OpsVOs() {
    }

    /**
     * {@code perms} <b>只用于前端控制展示</b>；真正的拦截在后端 @PreAuthorize。
     *
     * <p>数据域三个字段<b>空 = 不限定（全量）</b>。
     * ⚠️ 它们目前<b>只存不用</b> —— 各域查询还没按它裁剪，UI 上标明了尚未生效。
     */
    /**
     * @param mustChangePassword 首登必须改密。**要透给前端** ——
     *     不透的话新员工拿一次性密码登进来就能一直用，
     *     而那个密码经过了建号人的屏幕与剪贴板。
     * @param secondFactorExempt 免二次验证白名单：第二因子开着时这个账号只凭密码登录
     */
    public record StaffVO(String staffNo, String username, String realName,
                          List<String> roles, List<String> perms, String status,
                          String merchantNo, String communityNo, String pickupNo,
                          Long lastLoginAt, boolean mustChangePassword, boolean secondFactorExempt,
                          List<String> businessModules) {
    }

    /**
     * 登录结果。开着第二因子时，密码那一步只回 {@code challenge}（挑战号）与 {@code challengeTo}（码发到哪个邮箱，已掩码），
     * {@code token} / {@code staff} 为空；第二步 {@code /ops/auth/login/verify} 才回会话。
     */
    public record LoginResultVO(String token, StaffVO staff, String challenge, String challengeTo) {

        public LoginResultVO(String token, StaffVO staff) {
            this(token, staff, null, null);
        }

        public static LoginResultVO challenge(String challenge, String challengeTo) {
            return new LoginResultVO(null, null, challenge, challengeTo);
        }
    }

    /**
     * @param before 变更前结构化快照（原样透传的 JSON 字符串），没有则 null —— 前端不伪造
     * @param after  变更后结构化快照，同上
     */
    public record AuditLogVO(long logNo, String staffNo, String staffName, String action,
                             String target, String detail, long at,
                             String ip, String clientType, boolean critical,
                             String before, String after) {
    }

    /**
     * 入驻申请。审核页与 C 端「我的申请进度」共用。
     *
     * @param contactName  联系人姓名 —— 审核要打电话找人，只有号码不够
     * @param category     主营类目，决定通过后授予的类目授权范围
     * @param communityNos 覆盖社区。<b>通过时必须非空</b>（ADR-009），否则商家对谁都不可见
     * @param auditedAt    审核完成时间；PENDING/REVIEWING 期间为 0
     */
    public record MerchantApplyVO(String applyNo, String merchantNo, String name, String subject,
                                  String contactName, String contactPhone, String category,
                                  String desc, String serviceScope,
                                  List<String> communityNos, List<String> licenses,
                                  boolean asPickupPoint,
                                  /** 行业。审核页要看到它 —— 它决定这家店能不能开小微 */
                                  String industry,
                                  /**
                                   * 商家<b>自己写的</b>行业（仅 {@code industry = OTHER} 时非空，V360）。
                                   *
                                   * <p>审核页必须看到它：意向表收这一句的全部目的就是知道
                                   * 「他想做的是平台还接不了的哪一类」。不展示等于收了没收。
                                   */
                                  String industryNote,
                                  String status, String rejectReason,
                                  long createdAt, long auditedAt,
                                  /**
                                   * 结构化资质（V79）。<b>审核台要看到类型与有效期</b> ——
                                   * 上面的 {@code licenses} 只有图片 URL，审核员看不出
                                   * 「这是执照还是食品证」「什么时候过期」，
                                   * 而通过之后转存进 mch_qualification 的正是这一份。
                                   */
                                  List<QualificationItemVO> qualificationItems,
                                  /**
                                   * <b>这张单是运营代填的</b>（三期）。
                                   *
                                   * <p>给的是布尔而不是代填人的 user_no：商户要知道的是
                                   * 「这不是我自己填的」，而不是某个运营的账号标识 ——
                                   * 把员工标识发给外部商户是另一件事，且没有人需要它。
                                   * 运营端要查是谁填的，走审计日志。
                                   */
                                  boolean onBehalf,
                                  /**
                                   * 商户本人同意《商家服务协议》的时刻（毫秒）；<b>0 = 尚未同意</b>。
                                   *
                                   * <p>⚠️ 0 不等于「他拒绝了」，也不等于「代填的单子」——
                                   * 存量单子这一列同样是空的（协议勾选此前从没落过库）。
                                   * 要分开看 {@link #onBehalf}。
                                   */
                                  long agreedAt,
                                  /**
                                   * 推荐人手机号（V353，选填）。<b>给运营端审核页看的</b> ——
                                   * 奖励由运营按这个号人工发（TDD-C 端裂变与商家招募 §8.3）。
                                   *
                                   * <p>C 端拿到它但<b>不渲染</b>：端内出现任何与推荐/奖励相关的展示，
                                   * 都会把「拉人头 + 奖励」这件事搬回小程序里，而那正是要避开的。
                                   */
                                  String referrerPhone,
                                  String ownerUserNo, String marketCode,
                                  MerchantAdminPort.InitialStore storeProfile,
                                  String storeNo) {
        public MerchantApplyVO(String applyNo, String merchantNo, String name, String subject, String contactName, String contactPhone, String category, String desc, String serviceScope, List<String> communityNos, List<String> licenses, boolean asPickupPoint, String industry, String industryNote, String status, String rejectReason, long createdAt, long auditedAt, List<QualificationItemVO> qualificationItems, boolean onBehalf, long agreedAt, String referrerPhone) {
            this(applyNo, merchantNo, name, subject, contactName, contactPhone, category, desc, serviceScope, communityNos, licenses, asPickupPoint, industry, industryNote, status, rejectReason, createdAt, auditedAt, qualificationItems, onBehalf, agreedAt, referrerPhone, null, null, null, null);
        }
    }

    /** @param expireAt 有效期截止（毫秒）；<b>null = 长期有效</b> */
    public record QualificationItemVO(String type, String code, String imageUrl,
                                      Long expireAt, String issuer) {
    }
}
