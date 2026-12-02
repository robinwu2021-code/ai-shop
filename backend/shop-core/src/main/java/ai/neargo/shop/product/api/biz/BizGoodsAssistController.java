package ai.neargo.shop.product.api.biz;

import ai.neargo.shop.product.policy.GoodsKinds;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.context.annotation.Profile;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.auth.BizPerms;
import org.springframework.security.access.prepost.PreAuthorize;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.product.dto.SpecTemplateVO;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import java.util.List;

/**
 * B 端建品辅助：识图起草、生成图文描述、压缩包图片规划、文字解析。
 *
 * <p>作用域全部来自 {@link BizContext#requireMerchantNo()} —— <b>路径与入参里
 * 一律不接受 merchantNo</b>。接受了就等于把「我是谁」交给调用方声明，
 * 而那正是越权访问的入口。（由原 {@code BizGoodsController} 按资源拆出，路径与权限不变。）
 */
@Profile("api")
@RestController
public class BizGoodsAssistController {

    private final ai.neargo.shop.product.service.SpecLibraryService specLibrary;
    private final ai.neargo.shop.product.service.CategoryTreeService categoryTrees;
    private final ai.neargo.shop.spi.product.GoodsVisionPort vision;

    public BizGoodsAssistController(ai.neargo.shop.product.service.SpecLibraryService specLibrary,
                                   ai.neargo.shop.product.service.CategoryTreeService categoryTrees,
                                   ai.neargo.shop.spi.product.GoodsVisionPort vision) {
        this.specLibrary = specLibrary;
        this.categoryTrees = categoryTrees;
        this.vision = vision;
    }

    /**
     * 拍照识别商品。
     *
     * <p><b>一期没有视觉模型，恒返回「没认出来」（confidence=0）。</b>
     *
     * <p>为什么保留这个接口而不是从契约里删掉：B 端拍照录商品是<b>已经做完的交互</b>，
     * 契约里写得很清楚「低于阈值时页面不预填，只提示没认出来」——
     * 也就是说这条路径本来就设计成识别失败也能继续手填。返回 0 置信度是这个设计里
     * <b>合法的一档</b>，前端会正确降级；而删掉接口会让那个页面直接 404。
     *
     * <p>接上模型时只改这一个方法。在那之前，这里不该假装认出了什么。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @PostMapping("/biz/goods/recognize")
    public GoodsGuessVO recognize(@RequestBody RecognizeReq req) {
        /*
         * 把**候选类目**喂给模型，而不是让它自由发挥：不给列表时它会返回
         * 「日用品」这种不存在的编号，而查无此项的 categoryNo 落进草稿之后，
         * 商家要到点保存那一刻才撞上类目校验 —— 那时他已经不记得是谁填的了。
         *
         * 只给**挂得住商品的层级**（叶子/二级），一级大类不参与：把「食品生鲜」
         * 选给一个商品没有任何信息量，却会挤掉真正该选的那一档。
         */
        /*
         * 摊平成「编号 → 中文路径」。**只收二级与三级** ——
         * 一级大类（食品生鲜/日用百货）选给一个商品没有任何信息量，
         * 却会占掉模型本该选中真正那一档的机会。
         * 叶子的 children 是空列表不是 null（见 CategoryVO 注释），所以不必判空。
         */
        var categories = new java.util.LinkedHashMap<String, String>();
        for (var lv1 : categoryTrees.tree()) {
            for (var lv2 : lv1.children()) {
                if (lv2.children().isEmpty()) {
                    categories.put(lv2.categoryNo(), lv1.name() + "/" + lv2.name());
                } else {
                    for (var lv3 : lv2.children()) {
                        categories.put(lv3.categoryNo(),
                                lv1.name() + "/" + lv2.name() + "/" + lv3.name());
                    }
                }
            }
        }
        var guess = vision.recognize(req.imageUrl(), categories);
        if (guess == null) {
            // 识别不出来不是错误。confidence=0 时端上只提示、不预填（见 b-app shoot()）
            return new GoodsGuessVO("", "", GoodsKinds.TYPE_NORMAL, "", 0d);
        }
        return new GoodsGuessVO(guess.title(), guess.subtitle(), guess.type(),
                guess.categoryNo(), guess.confidence());
    }

    /**
     * 按商品名与主图**生成图文详情正文**（B 端「自动生成」按钮）。
     *
     * <p>返回的永远是**草稿**：端上把它填进那个可编辑的 textarea，商家改完再保存。
     * 这里不直接落库 —— 模型不知道这家店真实的产地与保质期，
     * 一键写进商品详情等于替商家做了他没做过的承诺。
     *
     * <p>生成不出来时返回空串而不是报错：这个按钮是省事的捷径，
     * 不是必经步骤，模型不可达时商家照样能自己写。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @PostMapping("/biz/goods/describe")
    public DescribeVO describe(@RequestBody DescribeReq req) {
        String category = categoryPath(req.categoryNo());
        String text = vision.describe(req.imageUrl(), req.title(), req.subtitle(), category,
                req.params() == null ? List.of() : req.params().stream()
                        .map(p -> new ai.neargo.shop.spi.product.GoodsVisionPort.ParamKV(p.name(), p.label()))
                        .toList());
        return new DescribeVO(text == null ? "" : text, suggestParams(req, category));
    }

    /**
     * 类目路径的中文名（「食品生鲜/水果」）。喂给模型用中文名而不是编号：模型认得前者，不认得 CAT120。
     * 只认二级、三级类目（一级不是可建商品的类目）；查不到返回空串。
     */
    private String categoryPath(String categoryNo) {
        String category = "";
        if (categoryNo != null && !categoryNo.isBlank()) {
            for (var lv1 : categoryTrees.tree()) {
                for (var lv2 : lv1.children()) {
                    if (lv2.categoryNo().equals(categoryNo)) {
                        category = lv1.name() + "/" + lv2.name();
                    }
                    for (var lv3 : lv2.children()) {
                        if (lv3.categoryNo().equals(categoryNo)) {
                            category = lv1.name() + "/" + lv2.name() + "/" + lv3.name();
                        }
                    }
                }
            }
        }
        return category;
    }

    /** 一次最多看多少个文件。再多就不是「一件商品的图」了，模型的输出也装不下 */
    static final int ZIP_MAX_FILES = 200;

    /**
     * 压缩包的文件结构 → 标准结构（TDD-商品压缩包导入 AC11/AC12）：主图 / 详情 / 文案 / 不导入。
     *
     * <p><b>默认交给模型</b>：目录叫「01-首图」「长图」「白底」都能分对 —— 规则只认「主图/详情」。
     * 模型只看路径与宽高，不看图片内容，所以不用先上传。
     *
     * <p><b>逐文件兜底</b>：模型的分法逐个校验（{@link ai.neargo.shop.product.dto.ZipPlanning}），
     * 不合格的那一个用端上随请求带来的规则分法。模型关着、超时、整段不是 JSON，就全按规则 ——
     * 导入不因为模型挂掉而失败。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @PostMapping("/biz/goods/zip-plan")
    public ZipPlanVO zipPlan(@RequestBody ZipPlanReq req) {
        List<ai.neargo.shop.spi.product.GoodsVisionPort.ZipFile> files = req.files() == null ? List.of()
                : req.files().stream()
                        .filter(f -> f != null && f.path() != null && !f.path().isBlank())
                        .map(f -> new ai.neargo.shop.spi.product.GoodsVisionPort.ZipFile(
                                f.path(), f.width(), f.height()))
                        .toList();
        if (files.size() > ZIP_MAX_FILES) {
            throw ai.neargo.shop.common.BizException.of(ai.neargo.shop.common.ErrorCode.BAD_REQUEST);
        }
        List<ai.neargo.shop.spi.product.GoodsVisionPort.ZipPick> llm = files.isEmpty() ? null
                : vision.mapZip(req.title(), categoryPath(req.categoryNo()), files, req.txtPreview());
        List<ai.neargo.shop.spi.product.GoodsVisionPort.ZipPick> rule = req.ruleHint() == null ? List.of()
                : req.ruleHint().stream()
                        .filter(h -> h != null && h.path() != null)
                        .map(h -> new ai.neargo.shop.spi.product.GoodsVisionPort.ZipPick(
                                h.path(), h.target(), h.order() == null ? 0 : h.order(), false))
                        .toList();
        var plan = ai.neargo.shop.product.dto.ZipPlanning.resolve(files, llm, rule);
        return new ZipPlanVO(plan.source(), plan.items().stream()
                .map(i -> new ZipPlanVO.Item(i.path(), i.target(), i.order()))
                .toList());
    }

    /**
     * 本品类的标准参数清单（给模型的「只能往这里落」）。
     *
     * <p>用 {@code BizContext.current()} 而不是 {@code requireMerchantNo()}：清单取不到时
     * 应该退回自由抽取，而不是让整次识别 403 —— 识别是辅助，不该因为它挡住录入。
     * 商家号只用来带上他自建的维度；取不到就只用平台的。
     */
    private List<ai.neargo.shop.spi.product.GoodsVisionPort.ParamHint> paramHints(String categoryNo) {
        if (categoryNo == null || categoryNo.isBlank()) {
            return List.of();
        }
        try {
            return specLibrary.propsForCategory(BizContext.current().merchantNo(), categoryNo).stream()
                    .map(t -> new ai.neargo.shop.spi.product.GoodsVisionPort.ParamHint(
                            t.templateNo(), t.name(), t.valueType()))
                    .toList();
        } catch (RuntimeException e) {
            // 清单拿不到不该让识别失败 —— 退回自由抽取，与没有类目时一样
            return List.of();
        }
    }

    /**
     * 从一段自由文字识别商品信息（C-AC 快速录入 · AC5/AC6）。
     *
     * <p><b>P1 只跑规则层</b>：价格、重量、快递、不发货区域这几类确定性字段，
     * 正则一抓一个准。规格的语义归类（「单果140g+」算哪个维度）要 LLM，是 P2。
     *
     * <p><b>规则抽到的字段永不丢</b>——这就是「LLM 兜底」的真正形态：接上 LLM 之后
     * 它只补 {@code specs}/{@code params} 的语义归类，而价格以规则正则为准，
     * LLM 不得改写（价格错是真金白银）。所以这个端点从 P1 到 P2 契约形状不变，
     * P1 只是 specs/params 恒空。
     *
     * <p>全部是**草稿**：端上摆成待确认清单，商家逐项勾了才落表单
     * （与 describe/recognize 同口径，见 GoodsTextParseVO 注释）。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @PostMapping("/biz/goods/parse-text")
    public GoodsTextParseVO parseText(@RequestBody ParseTextReq req) {
        var rule = ai.neargo.shop.product.service.GoodsTextRuleParser.parse(req.text());
        /*
         * **文字也走 LLM**：规则稳定抽确定字段（价格/快递/省），LLM 补参数归类
         * （「单果140g+」→单果重量、「净重4.5斤」→净重）与省名识别。**价格以规则为准**
         * （真金白银不交给概率，TDD §3）；LLM 不可用就退回纯规则，一行不丢。
         */
        /*
         * **先知道是什么东西，再抽**（TDD-商品快速录入-品类感知与逐项确认 §7 第 2 条）。
         * 有类目就把这个品类的标准参数清单交给模型 —— 它的任务是把输入**映射**到这些参数上，
         * 不是自己起名。没有类目时清单为空，模型照旧自由抽取（落成自由参数，与此前一致）。
         */
        List<ai.neargo.shop.spi.product.GoodsVisionPort.ParamHint> hints = paramHints(req.categoryNo());
        var extract = vision.extractText(req.text(), hints);
        String title = extract != null && extract.confidence() >= 0.5
                && extract.name() != null && !extract.name().isBlank() ? extract.name() : null;

        // 有承运商 = 走快递。值对齐 packages/shared 的 FULFILLMENT.EXPRESS（端上据此勾履约）
        List<String> fulfillment = rule.carriers().isEmpty()
                ? List.of() : List.of("EXPRESS");
        // 空列表拼出来是空串，统一成 null —— 端上判「有没有不发货区域」只看一个条件
        String region = rule.excludeRegions().isEmpty()
                ? null : String.join(" ", rule.excludeRegions());

        /*
         * LLM 抽到的参数 → **核对到本品类的标准参数**（ParamMapping）。
         *
         * 此前这里直接拿属性名当 dimNo 转发 —— 生产草稿里于是出现 {dimNo:"净重"} 这种
         * 游离参数：写进去了，却不是这个商品的「净含量」。现在对上了就用标准维度号与标准名称，
         * 端上 applyParamPicks 按维度号落到那一行；对不上的仍作自由参数，什么都不丢。
         */
        List<GoodsTextParseVO.ParamDraft> params = new java.util.ArrayList<>();
        if (extract != null) {
            for (var p : extract.params()) {
                var r = ai.neargo.shop.product.dto.ParamMapping.resolve(p, hints);
                params.add(new GoodsTextParseVO.ParamDraft(
                        r.dimNo(), r.name(), p.value(), "llm", extract.confidence(), p.name()));
            }
        }

        /*
         * **不发货/限购地区 → 省级码**（接 #3 restricted_regions）。规则的省名 ∪ LLM 的省名,
         * 各自映射成国标两位码、去重。端上在确认层(#5a)确认后落进商品 restricted_regions;
         * excludeRegionText 仍保留（经营范围/运费模板那条只跳转,守 AC9）。
         */
        java.util.LinkedHashSet<String> regionCodes = new java.util.LinkedHashSet<>();
        for (String name : rule.excludeRegions()) {
            String code = ai.neargo.shop.common.Provinces.codeOfName(name);
            if (code != null) {
                regionCodes.add(code);
            }
        }
        if (extract != null) {
            for (String name : extract.provinces()) {
                String code = ai.neargo.shop.common.Provinces.codeOfName(name);
                if (code != null) {
                    regionCodes.add(code);
                }
            }
        }

        boolean hit = !rule.pricesMinor().isEmpty() || !rule.weights().isEmpty()
                || !rule.carriers().isEmpty() || region != null || !params.isEmpty() || !regionCodes.isEmpty();
        double confidence = hit ? 1d : (extract != null ? extract.confidence() : 0d);
        return new GoodsTextParseVO(
                List.of(), params,
                rule.pricesMinor(), rule.weights(), rule.carriers(),
                fulfillment, region, new java.util.ArrayList<>(regionCodes), confidence, title);
    }

    /**
     * 顺带把**商品参数**也挑好（§2.B）。
     *
     * <p><b>挂在同一个端点上而不是另开一个</b>：商家点的是同一个「自动生成」按钮，
     * 两件事同一次往返；而新开一条 /biz 端点要在七处登记，为一个附带结果不值当。
     *
     * <p>候选值来自**这一类目的 PROP 维度**（平台配的模板），所以模型只能在里面选。
     * 类目没配 PROP 维度时这里就是空的 —— 那正是补 V349 之前的样子：
     * 水果类目只有「产地」一个维度，参数区最多出一行。
     */
    private List<DescribeVO.ParamPick> suggestParams(DescribeReq req, String category) {
        if (req.categoryNo() == null || req.categoryNo().isBlank()) {
            return List.of();
        }
        List<SpecTemplateVO> props = specLibrary.propsForCategory(
                BizContext.requireMerchantNo(), req.categoryNo());
        if (props.isEmpty()) {
            return List.of();
        }
        // 维度名 → 候选值标签。用**名字**而不是编号喂模型：它认得「冷藏 0~5℃」，不认得 SV_STORAGE_STGCHILL
        var candidates = new java.util.LinkedHashMap<String, List<String>>();
        for (SpecTemplateVO t : props) {
            List<String> labels = t.options().stream().map(SpecTemplateVO.Option::label).toList();
            if (!labels.isEmpty()) {
                candidates.put(t.name(), labels);
            }
        }
        if (candidates.isEmpty()) {
            return List.of();
        }
        var picked = vision.suggestParams(req.imageUrl(), req.title(), req.subtitle(), category, candidates);
        // 把标签翻回端上要的 (dimNo, valueNo, label) —— 端上存的是编号，展示的是标签
        var out = new java.util.ArrayList<DescribeVO.ParamPick>();
        for (SpecTemplateVO t : props) {
            String label = picked.get(t.name());
            if (label == null || label.isBlank()) {
                continue;
            }
            t.options().stream().filter(o -> label.equals(o.label())).findFirst().ifPresent(o ->
                    out.add(new DescribeVO.ParamPick(t.templateNo(), t.name(), o.code(), o.label())));
        }
        return out;
    }

    /**
     * @param params 商家**已经填好**的商品参数（TDD-商品描述带参数生成）。可不传 ——
     *               不传时提示词与加这个字段之前逐字相同，老客户端不受影响。
     *               传的是中文名与中文值（「产地」「山西运城临猗」），不是 dimNo/code：
     *               模型认得前者，不认得 SD_ORIGIN_DETAIL（与 categoryPath 同一条取舍）。
     */
    public record DescribeReq(String imageUrl, String title, String subtitle, String categoryNo,
                              List<ParamIn> params) {

        /** 与端上落进 {@code prd_goods.params} 的那几个字段同形，这里只取模型用得上的两项 */
        public record ParamIn(String name, String label) {
        }
    }

    /**
     * @param detail 空串 = 没生成出来。端上据此提示，而不是把空白填进详情框
     * @param params 替商家挑好的商品参数（可能为空）。<b>同样是草稿</b> ——
     *               端上摆成待确认的选项，商家点了才算数
     */
    public record DescribeVO(String detail, List<ParamPick> params) {

        /**
         * 与端上落进 {@code prd_goods.params} 的那四个字段同形（b-app params.ts:223）。
         *
         * <p><b>不发 valueNo</b>：那是库里的行号，端上手里只有 code —— code 才是跨店可比的
         * 稳定编码。发一个行号过去，端上原样存回来就是一条对不上的引用（params.ts 里
         * 那段注释记着同一条）。
         */
        public record ParamPick(String dimNo, String name, String code, String label) {
        }
    }

    public record ParseTextReq(String text, String categoryNo) {
    }

    /**
     * 压缩包分类请求。**对齐 b-app 契约 ZipPlanReq**。
     *
     * @param ruleHint 端上规则（classifyZip）的分法：模型那一条不合格时用它
     */
    public record ZipPlanReq(String title, String categoryNo, List<ZipFileReq> files, String txtPreview,
                             List<ZipHintReq> ruleHint) {
    }

    /**
     * 规则分法的一条。**字段一律装箱**：此前直接收 port 的 {@code ZipPick}（{@code boolean cover}），
     * 端上不发 cover，而 Jackson 3 默认 FAIL_ON_NULL_FOR_PRIMITIVES —— 整条请求 400，
     * 端上按约定退回规则，于是**模型一次都没被用上**，界面上看不出任何异样（2026-10-07 生产探到）。
     */
    public record ZipHintReq(String path, String target, Integer order) {
    }

    /** 压缩包里的一个文件：相对路径 + 宽高（txt、读不到时为空） */
    public record ZipFileReq(String path, Integer width, Integer height) {
    }

    /**
     * 压缩包分类结果。**对齐 b-app 契约 ZipPlan**。
     *
     * @param source LLM（全部来自模型）/ RULE（全部按规则）/ MIXED
     * @param items  每个文件一条：去向 MAIN / DETAIL / TEXT / IGNORE，同一去向内的顺序从 1 起
     */
    public record ZipPlanVO(String source, List<Item> items) {
        public record Item(String path, String target, int order) {
        }
    }

    /**
     * 文字识别结果。**对齐 b-app 契约 GoodsTextParse**（镜像关系，改名端上解析就失败）。
     *
     * <p>全部是草稿。P1 规则层只填 pricesMinor / weights / carriers / fulfillment /
     * excludeRegionText；specs / params 要 LLM 语义归类，P1 恒空、P2 填 —— 字段先占住，
     * 契约形状不随分期变。
     *
     * @param pricesMinor       抽到的价（分）。带「元/￥」的数字才算
     * @param weights           重量/净重候选（原文，如「4.5斤」「140g」），规格值候选
     * @param carriers          承运商（顺丰/圆通…），给运费模板用
     * @param fulfillment       履约方式。有快递→["EXPRESS"]（对齐 shared FULFILLMENT）
     * @param excludeRegionText 不发货区域文本，可空。**只回文本**——不自动改运费模板
     * @param confidence        1=规则抽到了东西，0=没认出来
     */
    public record GoodsTextParseVO(List<SpecDraft> specs,
                                   List<ParamDraft> params,
                                   List<Long> pricesMinor,
                                   List<String> weights,
                                   List<String> carriers,
                                   List<String> fulfillment,
                                   String excludeRegionText,
                                   /**
                                    * 不发货/限购地区 → 省级 regionCode（#3/#4①）。规则省名 ∪ LLM 省名映射去重。
                                    * 端上在确认层确认后落进商品 {@code restricted_regions};与只跳转的
                                    * {@code excludeRegionText}（运费模板/经营范围那条，守 AC9）并存、互不替代。
                                    */
                                   List<String> restrictedRegions,
                                   double confidence,
                                   String title) {
        /** 规格维度草稿（LLM 归类，P1 空）。 */
        public record SpecDraft(String name, List<String> options) {
        }

        /**
         * 参数草稿。source=llm/rule。
         *
         * @param dimNo   落到的维度号。核对到本品类标准参数时是真维度号（SD_NET_CONTENT），
         *                对不上时是原文叫法（自由参数的旧形状）
         * @param name    展示名。对上了是**标准名称**（净含量）
         * @param rawName **原文叫法**（净重）。端上靠它找出同义的旧自由参数 ——
         *                商家手工建过「净重」、或早先识别留下的 {dimNo:"净重"}，
         *                落标准参数「净含量」时要在确认区写出「替换「净重 4.5斤」」交给他勾，
         *                否则两行并列出现在参数卡里
         */
        public record ParamDraft(String dimNo, String name, String label,
                                 String source, double confidence, String rawName) {
        }
    }

    public record RecognizeReq(String imageUrl) {
    }

    /** 对齐 b-app {@code GoodsGuess}。全部是建议值，店主可改可弃。 */
    /**
     * @param subtitle   一句话卖点。**建议值**，店主可改可弃
     * @param categoryNo 类目编号。已按候选表校验过 —— 模型给的编号不在表里时是空串，
     *                   不会把一个查无此项的编号塞进草稿（那样商家要到保存那刻才撞上校验）
     */
    public record GoodsGuessVO(String title, String subtitle, String type,
                               String categoryNo, double confidence) {
    }
}
