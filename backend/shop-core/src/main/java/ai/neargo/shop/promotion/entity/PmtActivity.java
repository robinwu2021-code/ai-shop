package ai.neargo.shop.promotion.entity;

import ai.neargo.shop.common.BaseEntity;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.spi.marketing.ActivityRefusal.Reason;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import java.time.LocalDateTime;

/**
 * 活动 = 触发 × 优惠 × 排期 × 限量。
 *
 * <p>老模型（{@code mkt_campaign}）用一个 {@code type} 表达四类玩法，于是
 * 「第二件半价」= QTY × PRICE、「满额送券」= AMOUNT × COUPON 这类组合<b>加不进去</b> ——
 * 每加一种就要改一次算价。拆开之后新玩法是新组合，不是新枚举。
 */
@Getter
@Setter
@TableName("pmt_activity")
public class PmtActivity extends BaseEntity {
    @com.baomidou.mybatisplus.annotation.TableField(exist = false)
    private String documentNo;


    /** 无条件（发券型活动） */
    public static final String TRIGGER_NONE = "NONE";
    /** 订单满额 */
    public static final String TRIGGER_AMOUNT = "AMOUNT";
    /** 买够件数 */
    public static final String TRIGGER_QTY = "QTY";
    /** 命中商品 */
    public static final String TRIGGER_GOODS = "GOODS";
    /**
     * 拼够人数成团（团购）。<b>与 {@link #TRIGGER_QTY} 不是一回事</b>：
     * 那个数的是「这一单买了几件」，这个数的是「几个<b>不同的买家</b>进了同一个团」。
     *
     * <p>团购是 {@code GROUP × PRICE} 这个组合，不是一个新的活动类型 ——
     * 见本类开头那句「新玩法是新组合，不是新枚举」。
     *
     * <p><b>活动只持有规则</b>（几人成团、成团价、哪些货、什么时候）。
     * 「团」本身是有生命周期的实体（团号、发起人、自提点、成员、成没成），
     * 它在 {@code pmt_group} 里，不在这儿。混进来的话，
     * 「活动结束了」与「这一团散了」会变成同一件事，而它们不是。
     */
    public static final String TRIGGER_GROUP = "GROUP";
    /**
     * 到截单时刻成交（社区集单）。<b>与 {@link #TRIGGER_GROUP} 同属「集体达成」</b>，
     * 区别只在成团条件：团数的是人，集单看的是钟 —— 到点就成，有多少单算多少单
     *（起订量是商家的保护线，见 {@link #minQty}）。
     *
     * <p>优惠只能是 {@link #BENEFIT_PRICE}（集单价）。实例是「一期」：
     * {@code cmt_period}，一个截单日一行（ADR-024）。
     */
    public static final String TRIGGER_CUTOFF = "CUTOFF";
    /**
     * 自己组合（原型 s11）：条件与优惠不在主表那一组字段里，在 {@code pmt_activity_rule}。
     * 触发与优惠两列都写 COMBO —— 只看其中一列分支的老代码会跳过它，而不是把它当成某个旧玩法。
     */
    public static final String TRIGGER_COMBO = "COMBO";
    /**
     * 裂变邀请（邀请有礼）：平台活动，被邀请的新用户注册即触发，双方按份数得券（TDD-会员营销库收敛 P6-F）。
     * 不走报名、不进计价；邀请台账在 {@code pmt_invite}。
     */
    public static final String TRIGGER_FISSION = "FISSION";

    /** 减金额 */
    /** 自己组合：优惠在 {@code pmt_activity_rule} 里，可以是几样叠加 */
    public static final String BENEFIT_COMBO = "COMBO";
    public static final String BENEFIT_CUT = "CUT";
    /** 改单价（限时特价） */
    public static final String BENEFIT_PRICE = "PRICE";
    /** 送商品 */
    public static final String BENEFIT_GIFT = "GIFT";
    /** 发券 */
    public static final String BENEFIT_COUPON = "COUPON";

    /** 短期：有起有止 */
    public static final String ONE_OFF = "ONE_OFF";
    /** 长期：没有结束时间 —— <b>因此必须有限量或预算</b>，否则是永久敞口 */
    public static final String ALWAYS_ON = "ALWAYS_ON";
    /** 周期：每周三、每天某几个小时 */
    public static final String RECURRING = "RECURRING";

    public static final String DRAFT = "DRAFT";
    public static final String RUNNING = "RUNNING";
    public static final String PAUSED = "PAUSED";
    public static final String ENDED = "ENDED";

    /** 到期 */
    public static final String ENDED_EXPIRED = "EXPIRED";
    /** 到量 */
    public static final String ENDED_QUOTA = "QUOTA";
    /** 预算用尽 */
    public static final String ENDED_BUDGET = "BUDGET";
    /** 商家手动停的 */
    public static final String ENDED_MANUAL = "MANUAL";

    private String scene;
    private String currentVersionNo;
    private String draftSnapshot;

    private String activityNo;
    private String entityNo;
    private String storeNo;
    private String name;
    private String goal;

    private String triggerType;
    private Long triggerAmount;
    private Integer triggerQty;

    private String benefitType;
    private Long benefitAmount;
    private Integer benefitQty;
    private String benefitRef;

    private String scheduleType;
    private LocalDateTime startAt;
    private LocalDateTime endAt;
    private String scheduleRule;

    private Integer quota;
    private Integer quotaUsed;
    private Long budgetAmount;
    private Long budgetUsedAmount;

    private String status;
    /** 商家问「怎么停了」要有答案 —— 停了但说不出为什么，他会以为是系统坏了 */
    private String endedReason;
    private java.time.LocalDateTime archivedAt;

    /** CUTOFF：每期截单时刻 HH:mm，市场时区 */
    private String cutoffTime;
    /** CUTOFF：提货日 = 截单日 + N 天 */
    private Integer pickupOffset;
    /** CUTOFF：提货日几点起可取 HH:mm */
    private String pickupFrom;
    /** CUTOFF：起订量（份）。空 = 不设，截单即成 */
    private Integer minQty;
    /** CUTOFF：每期份数上限。空 = 不限 */
    private Integer periodQuota;
    /**
     * CUTOFF：未达起订量时商家的处理时限（小时）。空 = 取配置默认。
     * <b>每个活动单独配</b>（店主 2026-09-18 定）。
     */
    private Integer decideHours;
    /** GROUP：开团后多少小时内成团。空 = 24 */
    private Integer groupHours;
    /** FISSION：邀请人得几份奖励 */
    private Integer inviterRewardCount;
    /** FISSION：被邀请人得几份奖励 */
    private Integer inviteeRewardCount;

    // ---------------------------------------------------------------- 平台活动（V337 · 详细设计 §1.6）

    /** 谁发起的活动。商家活动 = MERCHANT（缺省），平台活动 = PLATFORM */
    public static final String OWNER_MERCHANT = "MERCHANT";
    public static final String OWNER_PLATFORM = "PLATFORM";
    /**
     * 平台活动的 entity_no 哨兵值。**不用 null**：每一条按「entity_no = 这家商家」的查询
     * 天然看不到它 —— 商家活动列表、算价、数据域都不会误把平台活动当成自己的。
     */
    public static final String PLATFORM_ENTITY = "PLATFORM";

    private String owner;
    /** 连锁活动所属的商户集团与品牌；商家、平台活动为空 */
    private String managementNo;
    private String brandNo;
    /** 平台出资占优惠额的万分比（10000 全额 / 5000 一半 / 0 不出）；商家活动为空 */
    private Integer platformShareBp;
    /** 报名截止（毫秒） */
    private LocalDateTime enrollDeadline;
    /** 报名门槛 JSON：minRating / noViolationDays / categoryNos / cityCodes */
    private String enrollRule;
    /** 已通过的报名占掉的平台预算（分）。带条件 UPDATE 占，不超过 budget_amount */
    private Long enrollReservedAmount;

    public boolean isPlatform() {
        return OWNER_PLATFORM.equals(owner);
    }

    /**
     * 此刻生不生效。<b>排期判断只有这一处</b>。
     *
     * <p>三种排期都收敛到这里：短期看起止、长期只看状态、周期还要看今天是周几、
     * 现在是不是在那个时段里。散在各处的话，「为什么活动没生效」会有三份不同的答案。
     *
     * <p>不判受众、不判限量 —— 那是另外两件事（受众看人，限量看已用）。
     * 混在一起会让「他不在受众里」和「活动已经过期」共用一条排查路径。
     */
    public boolean isActiveAt(long now, java.time.ZoneId zone) {
        return inactiveReason(now, zone) == null;
    }

    /** 此刻为什么不生效；生效为空 */
    public Reason inactiveReason(long now, java.time.ZoneId zone) {
        if (!RUNNING.equals(status)) {
            return ENDED.equals(status) ? Reason.ENDED : Reason.NOT_RUNNING;
        }
        if (startAt != null && UtcTime.millis(startAt) > now) {
            return Reason.NOT_IN_PERIOD;
        }
        if (endAt != null && UtcTime.millis(endAt) < now) {
            return Reason.ENDED;
        }
        return !RECURRING.equals(scheduleType) || RecurringRule.parse(scheduleRule).matches(now, zone)
                ? null : Reason.NOT_IN_PERIOD;
    }

    /** 从 {@code now} 往后会不会和这段时间同时生效。不看状态、限量 */
    public boolean overlaps(ActivityPeriod period, long now, java.time.ZoneId zone) {
        return ActivityPeriod.of(this).overlaps(period, now, zone);
    }

    /** 还有没有量。限量为空 = 不限 */
    public boolean hasQuotaLeft() {
        return quota == null || nz(quotaUsed) < quota;
    }

    /**
     * 预算还剩多少（分）。<b>没设预算（空或 0）= 不限</b>，给 {@link Long#MAX_VALUE}。
     *
     * <p>与限量同一个口径：保存时「长期活动要么限量、要么预算」，那么预算就必须真的能把活动停下来 ——
     * 此前算价只看限量，只设了预算的长期活动花多少都照减。
     */
    public long budgetLeft() {
        if (budgetAmount == null || budgetAmount <= 0) {
            return Long.MAX_VALUE;
        }
        return Math.max(0L, budgetAmount - (budgetUsedAmount == null ? 0L : budgetUsedAmount));
    }

    /** 还有没有预算。没设预算 = 不限 */
    public boolean hasBudgetLeft() {
        return budgetLeft() > 0;
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }
}
