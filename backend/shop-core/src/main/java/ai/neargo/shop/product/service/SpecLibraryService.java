package ai.neargo.shop.product.service;

import ai.neargo.shop.product.dto.CategorySpecVO;
import ai.neargo.shop.product.dto.SpecTemplateVO;

import java.util.List;
import java.util.Map;

/**
 * 规格库（V195）：规格项 / 规格值 / 类目绑定 / 商家覆盖四层的读侧。
 *
 * <p>单独一个服务而不是塞进 {@code MerchantGoodsServiceImpl}：那个类已经背着商品、SKU、
 * 库存、门店价五件事，再挂四张表的组装会让「改规格库」与「改商品保存」变成同一处风险。
 *
 * <p><b>对外形状不变。</b>商家侧仍旧拿到 {@code SpecTemplateVO[]}（name + options），
 * b-app 一个字都不用改 —— 换掉的是它背后的数据来源与「谁是主维度」的判据。
 */
public interface SpecLibraryService {

    /**
     * 某个类目该给商家看哪些规格。
     *
     * <p>只给 <b>SALE</b>（销售规格）维度：材质、产地这类 PROP 属性不进 SKU 矩阵，
     * 下发了商家就会把它们建成规格维度 —— 而那正是这一版要避免的笛卡尔积爆炸。
     *
     * @param merchantNo 用于带上这家店在平台维度下自建的值（scope=MERCHANT）
     * @return 主维度排第一（{@code is_primary}），其余按 sort。类目没绑任何维度时返回空表
     */
    List<SpecTemplateVO> templatesForCategory(String merchantNo, String categoryNo);

    /**
     * 这一类的**商品参数**（产地、保质期、材质…）—— {@code usage_type = PROP} 的那批。
     *
     * <p>与 {@link #templatesForCategory} 是同一条装配链路，只换 usage 判据：
     * 类目绑定 → 本店覆盖（停用/改名/排序/加减档位）→ 他自己加进来的。
     *
     * <p><b>参数不参与 SKU</b>：买家不用挑，商家填一个值就行 ——
     * 所以它不进 {@code spec_groups}，也不影响价格与库存。
     * 混进销售规格的后果是「不锈钢 × 24cm × 黑色」变成一个要单独定价备货的行，
     * 而他其实只想说「这口锅是不锈钢的」。
     */
    List<SpecTemplateVO> propsForCategory(String merchantNo, String categoryNo);

    /**
     * 这家店<b>能用的全部规格维度</b>，给「加一个规格组」那个入口挑。
     *
     * <p>与 {@link #templatesForCategory} 的差别是**范围**：那个只给本类目配好的几条
     * （选完类目自动预填用它），这个还要把<b>平台通用维度</b>（颜色、尺码、口味……）
     * 和这家店已经建过的一并给出。
     *
     * <p>为什么需要它：此前商家点「自定义规格」是<b>盲输</b> —— 界面上从没出现过
     * 平台有哪些维度，他只能凭记忆敲一个名字。后端确实有「与平台重名就用平台那个」
     * 的兜底，但那要他<b>恰好敲对字</b>：敲「味道」而平台叫「口味」就撞不上，
     * 于是库里多一个只有他一家能用的维度，他的货从此掉出跨店聚合。
     * 先看后挑，比敲对字可靠得多。
     *
     * <p>同样只给 SALE：PROP（材质、产地、保质期）不进 SKU 矩阵。
     *
     * @param categoryNo 当前类目，可空。给了就把这一类目已配的排在最前并标出来
     * @return 顺序即建议顺序：本类目已配的 → 平台通用 → 这家店自建的
     */
    List<SpecTemplateVO> pickableDims(String merchantNo, String categoryNo);

    /**
     * 能加进来的**商品参数**。与 {@link #pickableDims} 同一条路，只换 usage 判据。
     *
     * <p>参数也要能加：平台给这一类配的几条是起点不是上限 ——
     * 卖山货的想标「海拔」，平台没配，他该有地方把它加进来。
     */
    List<SpecTemplateVO> pickableProps(String merchantNo, String categoryNo);

    /**
     * 把商家提交的规格选项<b>反查成值编号</b>，供 SKU 快照使用。
     *
     * @param dimNo  规格组对应的维度（端上原样回传的 templateNo）；空 = 这一组不是模板来的
     * @param labels 该维度上商家实际用的选项文案
     * @return 文案 → valueNo。查不到的不入表 —— 手打的规格没有值编号，这是事实，不该造一个
     */
    Map<String, String> resolveValueNos(String merchantNo, String dimNo, List<String> labels);

    /**
     * 这个维度还能用吗（ACTIVE）。上架编译点用：快照里引用的维度可能
     * 既不在类目绑定也不在商家覆盖里（建品页允许直接挑平台通用维度），
     * 那条回落路径要能区分「没绑定」与「已停用」—— resolveValueNos 区分不了
     * （停用的是维度时，它的值仍是 ACTIVE，照样解析得出）。
     */
    boolean dimUsable(String dimNo);

    /** 运营端：所有在售类目 × 它支持的规格（含未绑定的类目，那正是要看的） */
    List<CategorySpecVO> catalog();

    // ---------------------------------------------------------------- 运营端维护

    /**
     * 规格库列表。
     *
     * @param universal {@code true} 只看通用、{@code false} 只看专用、{@code null} 全部。
     *                  <b>两个分区是运营端的主入口</b>：通用维度改一条全站生效，
     *                  专用维度只影响一个类目 —— 混在一张表里，改的人不知道自己动了多大范围
     */
    List<SpecDimVO> listDims(Boolean universal, String keyword, boolean includeArchived);

    /** 新建或改一个维度（{@code dimNo} 空 = 新建）。名字要过命名规范 */
    SpecDimVO saveDim(SaveDimCommand cmd);

    /** 归档 / 恢复一个维度。<b>不物理删</b> —— 历史商品还要靠它解释自己的 code */
    SpecDimVO archiveDim(String dimNo, boolean archived);

    /** 新建或改一个值（{@code valueNo} 空 = 新建）。QUANT 维度下必须给归一量 */
    SpecValueVO saveValue(SaveValueCommand cmd);

    SpecValueVO archiveValue(String valueNo, boolean archived);

    /**
     * 把商家自建的值<b>提升为平台值</b>：改 scope，编号不变，已经建好的商品不用重建。
     * 用得多的自有值就该进公共值池 —— 而这一步是运营的判断，不是自动发生的。
     */
    SpecValueVO promoteValue(String valueNo);

    /**
     * 合并重复值：把 {@code fromValueNos} 收敛到 {@code intoValueNo}。
     *
     * <p><b>三件事一起做</b>，少一件这次合并就只完成了一半：
     * <ol>
     *   <li>被合并的值置 {@code MERGED} 并记下 {@code merged_into} —— 不删，
     *       历史商品的 SKU 快照里存着它的编号</li>
     *   <li>它们的文案与别名<b>并进保留值的别名</b> —— 下次有人再输「750克」，
     *       撞车检测认得出来，不会又造一条</li>
     *   <li><b>改写 SKU 快照</b>里的 {@code option_value_nos} —— 不改的话，
     *       那批商品仍指向一个已退役的编号，聚合时它们与保留值那一堆各算各的</li>
     * </ol>
     *
     * @return 改写了多少条 SKU 快照
     */
    int mergeValues(String intoValueNo, List<String> fromValueNos);

    /** 类目绑定：整份替换这一个类目的维度列表（顺序即 sort，主维度只能有一个） */
    void saveCategoryBindings(String categoryNo, List<BindingCommand> bindings);

    // ---------------------------------------------------------------- 商家侧自定义

    /**
     * 这家店<b>按货架类目</b>能用到的规格。
     *
     * <p>与 {@link #pickableDims} 的差别是**范围来自哪里**：那个按「当前正在建的商品
     * 属于哪个类目」给，这个按「这家店摆了哪几类」给 —— 「我的规格」那一页不在
     * 任何一个类目下，它要回答的是整店的问题。
     *
     * <p>为什么不直接给平台的 13 个通用维度：一家只卖蔬菜和肉的店，
     * 看到「尺码」「口径」「时长」是纯噪音，而噪音会让他觉得这一页与自己无关。
     * 按他真正摆出来的类目给，每一行他都认得。
     *
     * @return 按货架顺序；没配规格的类目**也在列表里**（dims 为空）——
     *         那是运营侧的缺口，商家看得见才问得出来
     */
    List<StoreCategorySpecVO> dimsByStore(String merchantNo, String storeNo);

    /**
     * 某个维度下<b>平台有的全部档位</b>（含这家店在该维度下自建的）。
     *
     * <p>给「＋」那个弹框做候选：类目通常只裁了其中几档（蔬菜的重量只给 4 档），
     * 而商家要加的往往正是没裁进来的那一档（「平台重量有 750g，只是这一类没配」）。
     * 不给候选的话他只剩手输一条路 —— 手输的值没有编码，跨店聚合就断了。
     */
    List<SpecTemplateVO.Option> valuesOfDim(String merchantNo, String dimNo);

    /**
     * 保存这家店对某个类目规格的覆盖：**用哪几个、什么顺序、叫什么**。
     *
     * <p>整份替换该类目的覆盖行 —— 覆盖是一组有序的偏好，逐条 diff 没有收益。
     *
     * <p><b>改名只改展示</b>：`dim_no` 一个字不变，所以跨店聚合照常成立。
     * 与「我的类目」的 display_name 同一个模式 —— 那里已经证明过这条边界站得住。
     *
     * <p><b>只写与平台不同的那些</b>：跟平台一样的不落行。这样运营给类目加了新维度，
     * 没动过手的商家自动获得它；而灌一份全量副本的话，新维度永远到不了他们那儿，
     * 且没有任何一处会提示。
     */
    void saveOverrides(String merchantNo, String categoryNo, List<OverrideCommand> dims);

    /**
     * @param dimNo   平台维度编号
     * @param enabled 本店用不用它
     * @param label   <b>本店叫法</b>；空 = 用平台的。只换展示，dimNo 不变 ——
     *                所以三家店的同一个规格照样聚得到一起
     * @param values  用哪几档，按**平台值编码**（Option.code）索引
     */
    record OverrideCommand(String dimNo, boolean enabled, String label,
                           List<ValueOverrideCommand> values) {
    }

    /** @param code 平台值编码（与端上拿到的 Option.code 同一个） */
    record ValueOverrideCommand(String code, boolean enabled) {
    }

    /**
     * @param categoryName 店主改过名的用店主的叫法 —— 这一页是给他看的
     * @param dims  销售规格：买家要挑一档，每档单独定价、单独算库存
     * @param props 商品参数：只描述，不分 SKU、不影响价格与库存
     *
     * <p><b>两列并排而不是合成一列加个字段</b>：它们在界面上是两块，
     * 端上合成一列就得每处都先过滤一遍，而漏过滤一次就是「产地」被当成规格 ——
     * 那正是这一整期要消灭的东西。
     */
    record StoreCategorySpecVO(String categoryNo, String categoryName,
                               List<SpecTemplateVO> dims,
                               List<SpecTemplateVO> props) {
    }

    /**
     * @param usedCount 用在几件商品上 —— 停用前要知道自己在动多大范围
     * @param dimQuota  维度配额（已用 / 上限）。**摆出来而不是等他建到第 11 个才被拒**
     */
    record MerchantDimVO(String dimNo, String name, int valueCount, int usedCount,
                         String status, int dimUsed, int dimQuota, int valueQuota,
                         List<SpecValueVO> values) {
    }

    /** 商家自建配额：维度上限 */
    int MERCHANT_DIM_LIMIT = ai.neargo.shop.product.policy.SpecDimRules.MERCHANT_DIM_LIMIT;
    /** 商家自建配额：同一维度下的自有值上限 */
    int MERCHANT_VALUE_LIMIT = ai.neargo.shop.product.policy.SpecDimRules.MERCHANT_VALUE_LIMIT;

    record SaveDimCommand(String dimNo, String code, String name, String valueType, String unit,
                          String usageType, boolean universal, Integer sort) {
    }

    record SaveValueCommand(String valueNo, String dimNo, String code, String label,
                            java.math.BigDecimal numericValue, String numericUnit,
                            List<String> aliases, Integer sort) {
    }

    /**
     * @param valueNos 这一类目在该维度下开放的取值；空 = 不裁剪（该维度全部值可选）
     * @param labels   {@code valueNo → 类目内换名}；500g 在蔬菜下叫「约1斤」
     */
    record BindingCommand(String dimNo, String usageType, boolean primary, boolean required,
                          List<String> valueNos, java.util.Map<String, String> labels) {
    }

    /** @param inUse 有几个类目绑了它 —— 归档前要知道自己在动多大范围 */
    record SpecDimVO(String dimNo, String code, String name, String valueType, String unit,
                     String usageType, boolean universal, String scope, String entityNo,
                     int sort, String status, int valueCount, int inUse,
                     List<SpecValueVO> values) {
    }

    /** @param merchantCount 有几家店在用（自有值提升为平台值的判据） */
    record SpecValueVO(String valueNo, String dimNo, String code, String label,
                       java.math.BigDecimal numericValue, String numericUnit,
                       List<String> aliases, String scope, String entityNo,
                       int sort, String status, int merchantCount) {
    }
}
