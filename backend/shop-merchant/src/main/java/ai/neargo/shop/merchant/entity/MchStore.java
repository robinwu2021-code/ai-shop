package ai.neargo.shop.merchant.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/**
 * 门店（V44 起由「主体的门面」升级为门店实体，表名 mch_store）。与 {@link MchEntity}（主体）分开：
 * 公告今天写明天改，而主体表被下单链路读 —— 改公告不该去抢那一行的锁。
 *
 * <p>经营范围（{@code serviceScope} / 覆盖社区）刻意<b>留在主体上</b>：
 * 那决定的是「这家店的货谁能看到」（ADR-009），是主体属性而不是门面装修。
 */
@Getter
@Setter
@TableName("mch_store")
public class MchStore extends BaseEntity {
    @TableField(updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.NEVER)
    private String businessTypeCode;
    @TableField(updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.NEVER)
    private String commerceModel;
    @TableField(updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.NEVER)
    private Long businessTypeChangedAt;

    /**
     * 自营：平台是销售主体。没有 EDI 时只能自营，故为默认值。
     *
     * <p>取值域的**唯一定义处**在 {@code MerchantQueryPort}——跨域调用方
     * （如 settle 生成结算单时）不能依赖商家域，所以放在契约上。这里只是转引用，
     * 不重新写一份字面量：两处各写一份，改一处就会静默分岔。
     */
    public static final String SELF_OPERATED = ai.neargo.shop.spi.user.MerchantQueryPort.MODE_SELF_OPERATED;
    /** 第三方：商家是销售主体，平台收佣金。需要 EDI 与收付通。 */
    public static final String THIRD_PARTY = ai.neargo.shop.spi.user.MerchantQueryPort.MODE_THIRD_PARTY;

    /*
     * 门店状态三维（TDD-门店状态三维拆分）：生命周期 status、营业 businessState、下线 offlineViolationNo，
     * 外加套餐只读 planSuspended。「能接单」= 生成列 accepting_orders；判断只在 StoreAvailability。
     */
    /** 生命周期：在用 */
    public static final String ACTIVE = ai.neargo.shop.spi.user.StoreAvailability.ACTIVE;
    /** 生命周期：商家停用（不接新单，已有单照常） */
    public static final String DISABLED = ai.neargo.shop.spi.user.StoreAvailability.DISABLED;
    /** 生命周期：已关店（终态，运营端关） */
    public static final String CLOSED = ai.neargo.shop.spi.user.StoreAvailability.CLOSED;
    public static final String OPEN = ai.neargo.shop.spi.user.StoreAvailability.OPEN;
    public static final String PAUSED = ai.neargo.shop.spi.user.StoreAvailability.PAUSED;
    public static final String PAUSE_OPS = ai.neargo.shop.spi.user.StoreAvailability.PAUSE_OPS;
    public static final String PAUSE_ENTITY_FROZEN = ai.neargo.shop.spi.user.StoreAvailability.PAUSE_ENTITY_FROZEN;
    /**
     * 旧值，迁移后库里不再出现：商家停用改 {@link #DISABLED}，套餐只读只看 {@link #planSuspended}。
     * 只剩 B 端过渡期把请求里的 READONLY 当 DISABLED 收。
     */
    @Deprecated
    public static final String READONLY = "READONLY";
    /** 旧值，迁移后库里不再出现：强制下线改看 {@link #offlineViolationNo}。 */
    @Deprecated
    public static final String SUSPENDED = "SUSPENDED";

    /** 营业：OPEN / PAUSED */
    private String businessState;
    /** 停业原因：OPS / ENTITY_FROZEN；营业时为空 */
    private String pauseReason;
    private java.time.LocalDateTime pausedAt;
    /** 强制下线所挂的违规号；空 = 未下线。解除只清这一列 */
    private String offlineViolationNo;
    /** 生成列：能否接新单。只读 —— 写它库会报错 */
    @TableField(insertStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.NEVER,
            updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.NEVER)
    private Boolean acceptingOrders;

    /** 响应里的 state 块（09 §0.4） */
    public ai.neargo.shop.spi.user.StoreState state() {
        return ai.neargo.shop.spi.user.StoreState.of(status, businessState, pauseReason, offlineViolationNo,
                planSuspended, acceptingOrders);
    }

    /** 端口可用度码（ACTIVE 能接单 / READONLY 只履约 / SUSPENDED 下线 / 生命周期），见 StoreAvailability.code */
    public String availabilityCode() {
        return ai.neargo.shop.spi.user.StoreAvailability.code(state());
    }

    /**
     * 计入门店额度：生命周期在用且不是套餐压下的（与拆分前「status=ACTIVE」同一批 ——
     * 套餐只读的店旧值是 READONLY，不占额度）。停业 / 下线不影响额度：它们与套餐正交。
     */
    public boolean countsTowardQuota() {
        return ACTIVE.equals(status) && !Boolean.TRUE.equals(planSuspended);
    }

    /** 已有单照常履约的门店（替代旧的 status IN (ACTIVE, READONLY)） */
    public static com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<MchStore> servingExisting(
            com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<MchStore> w) {
        return w.in(MchStore::getStatus, ACTIVE, DISABLED).isNull(MchStore::getOfflineViolationNo);
    }

    private String entityNo;

    /**
     * 经营模式：{@link #SELF_OPERATED} / {@link #THIRD_PARTY}。
     *
     * <p>挂在门店而不是主体上：同一主体下旗舰店做自营、加盟店做第三方是常见形态，
     * 而选择依据（品类、供货方资质、履约控制）本来就是按店不同的。
     *
     * <p><b>与「分账时机」是两个正交的轴</b>，不要合并成一个枚举——
     * 合并之后「自营 + 直连分账」这种非法组合在类型上就是可表达的。
     */
    private String businessMode;

    /** 门店业务键。 */
    private String storeNo;

    /** 门店名，<b>可与主体名不同</b>（「张记粮油·文三路店」）。 */
    private String name;

    /** 默认门店。一主体<b>恰好一个</b>，删不掉 —— 它是单店商家的全部。 */
    private Boolean isDefault;

    /**
     * 这家店自己的店铺码（V298）。
     *
     * <p>默认店回填自 {@code mch_entity.store_code} —— <b>已经印出去的贴纸因此不作废</b>，
     * 只是从此归到默认店名下，与今天的口径一致（今天所有分店共用一个码，本来也只能算到主体）。
     *
     * <p><b>空 = 这家分店还没发过码</b>，不是「码是空串」。分店要各算各的获客，
     * 得先发码再印。
     */
    private String storeCode;

    /**
     * 门店代码（V753，pocket 19 号方案）：{@code yymm} + 1000–9999，员工在本店绑定的设备上用「门店代码 + 员工编号 + 密码」登录。
     * 建店后由 {@code StoreLoginCodes.ensure} 发放，发放后不变、不回收；空 = 还没发（补偿任务会补）。与 {@link #storeCode}（立牌码）无关。
     */
    private String loginCode;
    /** 门店代码发放时间 */
    private java.time.LocalDateTime loginCodeAt;

    /**
     * 门店代码（V357）：<b>店主自己定的那一串</b>，用在对外链接 {@code /s/<代码>} 上。
     *
     * <p>与 {@link #storeCode} 并存而不是取代它 —— 后者是印在物料上的（6 位随机大写），
     * V298 的注释把理由写死了：「已经印出去的码不作废」。解析时两列都认，slug 先、code 后
     * （顺序固定：MySQL 默认 collation 不区分大小写，"哪个查得到用哪个"会变成看运气）。
     *
     * <p><b>空 = 店主还没设过</b>，链接回落 {@code store_code}，与 V357 之前的行为一致。
     * 格式与保留词在 {@code StoreSlugs} 里，不在这儿重复一份。
     */
    private String slug;

    /**
     * 这家店的小程序码 PNG（base64，不含 {@code data:} 前缀）。
     *
     * <p><b>生成一次就复用</b>：微信永久码每个 appid 总量有限，码下沉到门店之后
     * 每家分店各要一张 —— 现调现用会把额度耗光，而耗光之后新商家再也拿不到码。
     */
    private String acodeBase64;

    public static final String PENDING_OPEN = "PENDING_OPEN";
    private String status;
    /** Explicit operating admission; NULL means no historic decision is asserted. */
    private String operationalReview;
    private String operationalSource;
    private String operationalOrderNo;
    private Long operationalDecidedAt;
    private Long operationalSubmittedAt;

    /**
     * 因**套餐降级**被压为只读（V150）。与商家自己停用的 {@link #READONLY} 状态相同，
     * 靠这一列区分「谁压的」。
     *
     * <p><b>补缴恢复时只回这一批</b>：降级压了 2 家、商家又自己停了 1 家时，
     * 三家的 status 一模一样 —— 全恢复等于平台替商家做了开店决定，
     * 全不恢复等于他买的东西没还给他。
     *
     * <p>与 {@code prd_store_goods.platform_suspended} 是同一个形状：
     * 凡是「系统压下去、以后要按原样还回来」的地方，都必须留标记说明是谁压的。
     */
    private Boolean planSuspended;

    /**
     * 这家店用哪个收款商户号（{@code mch_payment_merchant}）。
     *
     * <p><b>为空 = 用主体的默认商户号</b> —— 单通道时永远为空，行为与今天一致。
     *
     * <p>它是<b>关联而不是归属</b>：门店归属主体，商户号也归属主体，
     * 两者之间可以换。如果门店归属商户号，换收款方就等于换店 ——
     * 评价清零、老客断链，而它本质上只是换了个收钱的口子。
     */
    private String payMerchantNo;

    /** 最近一次切换收款商户号的时间。换商户号会改变钱的去向，要能追。 */
    private Long paymentChangedAt;
    private String announcement;

    /**
     * 公告失效时刻（epoch 毫秒）。<b>空 = 长期有效</b>。
     *
     * <p>过期**由读时判断**（见 {@link #effectiveAnnouncement()}），不跑定时任务：
     * 定时会在重启、时区、漏跑上出问题，而这件事经不起漏一次 ——
     * 「昨天到货」挂一周比没有公告更伤信任，买家是照着它来的。
     */
    private Long announcementUntil;

    /**
     * 公告最后一次发布的时刻（epoch 毫秒）。
     *
     * <p><b>只在正文真的变了的时候写</b>：改有效期、改营业时间、换收款号都不动它。
     * 用 {@code updated_at} 代替的话，一句三周前的公告会因为店主今天改了营业时间
     * 而显示成「刚刚更新」—— 那比不显示时间更糟。
     */
    private Long announcementAt;

    /**
     * 最近用过的公告，JSON 数组最多 5 条，按最近使用排序。
     *
     * <p>店主的公告是在几句话之间轮换（「今天到货」「今日售罄」「下午半价」），
     * 不是每次都写新的 —— 存下来点一下即换，比每次重打一遍快一个量级。
     */
    private String announcementRecent;

    /**
     * 此刻**对外该显示的**公告：过期即空。
     *
     * <p>两条读路径都要走它 —— B 端的 `profile()` 与 C 端的 `storeFront()`。
     * 只在一处判过期的话，另一处会继续显示已经过期的那条，
     * 而这种不一致最难被发现：商家自己看是空的，买家看到的却是昨天的货。
     */
    public String effectiveAnnouncement() {
        if (announcement == null || announcement.isBlank()) {
            return "";
        }
        if (announcementUntil != null && announcementUntil < System.currentTimeMillis()) {
            return "";
        }
        return announcement;
    }
    /** 门店日常联系人，与寄件联系人及主体证照资料独立。 */
    private String contactName;
    private String contactPhone;
    /** 对外电话，顾客看得到。只收店主自己填的，不拿 {@link #contactPhone} 顶替。 */
    private String publicPhone;
    private String openHours;
    private String address;

    /**
     * 门牌号 / 楼栋，商家手填（「3 栋 2 单元 501」）。
     *
     * <p><b>与 {@link #address} 分开</b>：那条来自地图选点，只到小区或路名；
     * 买家照着找门缺的就是这一截。合成一格的话，商家补完门牌号再点一次选点，
     * 整条被覆盖 —— 他补的那截无声消失，而地址看着还是对的。
     */
    @com.baomidou.mybatisplus.annotation.TableField(
            updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.ALWAYS)
    private String addressDetail;

    /**
     * 建店时行业选「其他」后老板自填的行业名（V629，≤20 字）。<b>只是说明</b>：
     * 经营类型仍以 {@link #businessTypeCode} 为准，任何判定都不读这一列。
     */
    private String industryText;

    /** 同上，子业态选「其他」时自填的那一级（V629，≤20 字） */
    private String subIndustryText;

    /** 建店选的行业码（V643，TDD-子行业与能力端验收 B4）；存量门店或顶层「其他」为空 */
    private String industryCode;

    /** 建店选的子行业码（V643）；子行业「其他」时为空 */
    private String subIndustryCode;

    /* 主推商品（featured）不在门店上：只有 B 端读、C 端从没读过，新库删了这一列（TDD-平台基础库换表 第 2 步 C，Q3） */

    /**
     * 门店背景图（V368，店主在 B 端设置）。C 端门户顶部：<b>有就是这张照片，空就是主色浅底</b>。
     * 空串 = 店主清掉了；null = 从没设过 —— 两者读出来都是「没设」。
     */
    private String bannerUrl;

    /**
     * 配送半径（米）。默认 3km。
     *
     * <p>挂门店不挂主体：半径是从**这家店门口**量出去的。挂主体的话，
     * 第二家店一开，两边的覆盖范围就都是错的 —— 而错法是「明明送得到却下不了单」，
     * 用户不会来反馈，只会换一家。
     */
    private Integer deliveryRadiusM;

    /** 起送价（分）。0 = 不设门槛。 */
    private Long deliveryMinOrderMinor;

    /** 配送费（分）。0 = 免费送。 */
    private Long deliveryFeeMinor;

    /** 免配送费门槛（分）。0 = 不免。 */
    private Long deliveryFreeThresholdMinor;

    /**
     * 门店评分（V155，ADR-011 决定表第 3 行）。**×10 存整数**，与主体那几列同名同口径。
     *
     * <p>为什么门店要有自己的分：顾客评的是「楼下那家」。三家店混成一个分，
     * 好店会被差店拖下去，而新开的分店会凭空继承老店的分。
     *
     * <p>{@code ratingCount = 0} 是「暂无评价」，不是 0 分 ——
     * 新店与老评价还没重算过的店都是这个形状，页面要按条数判空而不是按分值。
     */
    private Integer rating;
    private Integer ratingCount;
    private Integer scoreGoods;
    private Integer scoreService;
    private Integer scoreSpeed;

    /** 门店坐标（E6，V190；坐标系见 {@link #coordSys}）。地理编码或定位回填；候选取货点按它排距离 */
    private Integer latE6;
    private Integer lngE6;
    /**
     * {@link #latE6}/{@link #lngE6} 的坐标系（V630）：{@code gcj02} / {@code wgs84}。建店地图选点时写入 ——
     * 大陆高德是 gcj02，台湾 / 阿联酋 Google 是 wgs84（TDD-双地图提供方与门店选点 AC5）。
     * null = 存量与非选点路径写的坐标，按历史口径即 gcj02。
     */
    private String coordSys;
    /** 地理编码给的区县码（国标 6 位），与 sys_region 同口径 */
    private String adcode;
    /** 地址经地理编码校验并标准化（V190）。没配地图密钥时保持 0，不拦保存 */
    private Boolean addressVerified;

    /**
     * 这家店是否接受<b>线下（当面）收款</b>。支付方式四层判定的第 ③ 层。
     *
     * <p><b>默认关</b>（与商品侧 pay_modes 的「默认放行」不同）：
     * 它是「这家店愿不愿意」，属于商家的经营决定，不该由平台替他打开。
     *
     * <p>资质挂在<b>主体</b>上（{@code mch_qualification.entity_no}），
     * 而这个开关在<b>门店</b>上 —— 一家主体下三家分店共用同一张证，
     * 但可以只有临街那家开线下收款。<b>证是主体的，店是主体开的。</b>
     */
    private Integer offlinePayEnabled;

    /**
     * 货到付款（商家自送 + 线下付）。<b>单独一个开关，不跟着上面那个一起开。</b>
     *
     * <p>它是整张「支付方式 × 履约方式」组合表里<b>风险最高的一格</b> ——
     * 拒收、跑单，损失全在商家。所以要商家在承担得起的时候自己打开。
     */
    private Integer codEnabled;

    /*
     * 发货设置（V352，TDD-快递100商家寄件 §7）。全部可空：空 = 回落门店名 / 店主登录手机 / 门店地址。
     * updateStrategy=ALWAYS：商家把寄件人清空是「改回默认」，updateById 默认跳过 null 会让这一下不生效。
     */
    @com.baomidou.mybatisplus.annotation.TableField(
            updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.ALWAYS)
    private String shipSenderName;
    @com.baomidou.mybatisplus.annotation.TableField(
            updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.ALWAYS)
    private String shipSenderPhone;
    @com.baomidou.mybatisplus.annotation.TableField(
            updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.ALWAYS)
    private String shipAddress;
    /** 默认快递公司，微信 delivery_id */
    @com.baomidou.mybatisplus.annotation.TableField(
            updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.ALWAYS)
    private String shipCarrier;
    /** 默认包裹重量（克） */
    @com.baomidou.mybatisplus.annotation.TableField(
            updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.ALWAYS)
    private Integer shipWeightG;
}
