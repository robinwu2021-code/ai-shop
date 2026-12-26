package ai.neargo.shop.promotion.service;

import ai.neargo.shop.job.RecoveryBatch.Tally;
import ai.neargo.shop.promotion.dto.GroupVOs.GroupBuyVO;

/** 拼团的状态收口：审核、到期未成团、平台中止与改状态、商家散团。 */
public interface GroupSettleService {

    /**
     * 到期未成团的团置为 FAILED 并退款，近几天失败的团再补退一遍。由 {@code GroupExpireJob} 每分钟调。
     *
     * @return 完成 = 这一轮置失败的团数，失败 = 状态没改成或钱没退完的团数（下一轮再试）
     */
    Tally expireOverdue(long now);

    /**
     * 平台中止拼团（P-8.1.2）。团置 {@code FAILED}，参团的人按流团处理。
     *
     * <p>此前平台对拼团**没有任何干预手段**：商家开了个违规团、或者标错了原价
     * 把「团购价」做成比原价还高，运营只能去改数据库。
     *
     * <p>只给「中止」不给「强制成团」：中止是止损，成团是替商家做生意决定——
     * 后者一旦出错（商家备不出货），承担后果的是不知情的用户。
     *
     * @param reason 中止理由，**必填且会展示给参团用户** —— 团没了总得给个说法
     */
    GroupBuyVO abortGroup(String groupNo, String reason, String operatorNo);

    /** 商家散团（s10）：还在拼的团置 FAILED，参团的已付款子单逐张全额退款 */
    GroupBuyVO dissolve(String merchantNo, String groupNo, String reason);

    /**
     * 审核一个待上线的团（开关 {@code group.audit} 打开时才会有待审的团）。
     *
     * <p>通过 → {@code PENDING → OPEN}（这一刻起 C 端可见、可参团）；
     * 驳回 → {@code PENDING → FAILED}，<b>理由必填</b>：商家会原样看到它。
     *
     * <p>两条业务校验放在这里而不是只做 UI 提示：
     * <b>1 个人不叫团</b>（minCount ≥ 2）、<b>团购价必须低于原价</b> ——
     * 后者若不成立，「团购」这个词本身就是假的，而它已经印在 C 端页面上了。
     *
     * @param pass   通过或驳回
     * @param reason 驳回理由；通过时可空
     */
    GroupBuyVO auditGroup(String groupNo, boolean pass, String reason, String operatorNo);

    /**
     * 运营直接改团的状态（跨状态干预，与 {@link #abortGroup} 的区别是它不限定目标态）。
     *
     * <p><b>只允许合法迁移</b>：PENDING→OPEN/FAILED、OPEN→FORMED/FAILED。
     * 不校验的话，运营可以把一个已失败的团改回 OPEN，而参团人早就被退款了。
     */
    GroupBuyVO setGroupStatus(String groupNo, String status, String operatorNo);
}
