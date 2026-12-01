package ai.neargo.shop.product.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.product.dto.GoodsDiffs;
import ai.neargo.shop.product.dto.PublishPreviewVO.DiffRow;
import ai.neargo.shop.product.dto.SpuStdVO;
import ai.neargo.shop.product.service.MerchantGoodsService.SaveCommand;
import ai.neargo.shop.product.service.MerchantGoodsService.SpecGroup;
import ai.neargo.shop.product.service.StandardGoodsService;
import ai.neargo.shop.store.entity.PrdGoods;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** 保存命令的几样纯处理：按标准品对齐、规格组落库形状、改动摘要、草稿快照解析。 */
@Component
public class GoodsCommands {

    private final StandardGoodsService standards;
    private final ObjectMapper json;

    public GoodsCommands(StandardGoodsService standards, ObjectMapper json) {
        this.standards = standards;
        this.json = json;
    }

    /** 从标准品建：类目以标准品为准（形态跟着回到标准品那一档），规格组按位次对上标准品的 optionCode；商家追加的组原样保留 */
    public SaveCommand applyStd(SaveCommand cmd) {
        if (cmd.stdNo() == null || cmd.stdNo().isBlank()) {
            return cmd;
        }
        SpuStdVO std = standards.find(cmd.stdNo());
        if (std == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        List<SpecGroup> given = cmd.specGroups() == null ? List.of() : cmd.specGroups();
        List<SpecGroup> merged = new ArrayList<>();
        for (int i = 0; i < given.size(); i++) {
            SpecGroup g = given.get(i);
            if (i >= std.specGroups().size()) {
                merged.add(g);
                continue;
            }
            List<String> codes = std.specGroups().get(i).optionCodes() == null ? List.of() : std.specGroups().get(i).optionCodes();
            List<String> aligned = new ArrayList<>();
            for (int j = 0; g.options() != null && j < g.options().size(); j++) {
                aligned.add(j < codes.size() ? codes.get(j) : null);
            }
            merged.add(new SpecGroup(g.name(), g.options(), aligned, g.templateNo()));
        }
        return new SaveCommand(cmd.goodsNo(), cmd.title(), cmd.subtitle(), cmd.titleI18n(), cmd.subtitleI18n(),
                std.categoryNo(), cmd.cover(), cmd.images(), merged, cmd.skus(), cmd.fulfillments(), cmd.limitPerUser(),
                cmd.fresh(), cmd.service(), cmd.groupBuy(), cmd.stdNo(), cmd.detail(), cmd.detailImages(), cmd.params(),
                cmd.saleMode(), cmd.restrictedRegions(), cmd.entrySource(), cmd.freightTemplateNo());
    }

    /** spec_groups 的落库形状：name、options，有才带 optionCodes、templateNo */
    public String specGroupsJson(List<SpecGroup> groups) {
        if (groups == null || groups.isEmpty()) {
            return "[]";
        }
        return write(groups.stream().map(g -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", g.name());
            m.put("options", g.options() == null ? List.of() : g.options());
            if (g.optionCodes() != null && !g.optionCodes().isEmpty()) {
                m.put("optionCodes", g.optionCodes());
            }
            if (g.templateNo() != null && !g.templateNo().isBlank()) {
                m.put("templateNo", g.templateNo());
            }
            return m;
        }).toList());
    }

    /** 修订历史上的「改了什么」：只列字段名；新建或没变返回 null */
    public String summarize(PrdGoods live, SaveCommand cmd) {
        if (live.getGoodsNo() == null || cmd.goodsNo() == null || cmd.goodsNo().isBlank()) {
            return null;
        }
        List<DiffRow> rows = new ArrayList<>();
        GoodsDiffs.row(rows, "title", "商品名称", live.getTitle(), cmd.title());
        GoodsDiffs.row(rows, "subtitle", "副标题", live.getSubtitle(), cmd.subtitle());
        GoodsDiffs.row(rows, "cover", "商品图", live.getCover(), cmd.cover());
        GoodsDiffs.row(rows, "category", "主营类目", live.getCategoryNo(), cmd.categoryNo());
        GoodsDiffs.row(rows, "saleMode", "销售方式", live.getSaleMode(), cmd.saleMode());
        GoodsDiffs.row(rows, "detail", "图文详情", live.getDetail(), cmd.detail());
        GoodsDiffs.row(rows, "limit", "每人限购", live.getLimitPerUser() == null ? null : String.valueOf(live.getLimitPerUser()),
                cmd.limitPerUser() == null ? null : String.valueOf(cmd.limitPerUser()));
        GoodsDiffs.row(rows, "restricted", "限购地区", live.getRestrictedRegions(),
                cmd.restrictedRegions() == null ? live.getRestrictedRegions() : write(cmd.restrictedRegions()));
        GoodsDiffs.row(rows, "params", "商品参数", GoodsDiffs.renderParams(live.getParams()),
                GoodsDiffs.renderParams(cmd.params() == null ? live.getParams() : write(cmd.params())));
        return rows.isEmpty() ? null : rows.stream().map(DiffRow::label).distinct().collect(Collectors.joining("、"));
    }

    /** 草稿快照 → 命令；读不动回 null（快照不是契约，形状随编辑器走） */
    public SaveCommand parse(String payload) {
        if (payload == null || payload.isBlank()) {
            return null;
        }
        try {
            return json.readValue(payload, SaveCommand.class);
        } catch (Exception e) {
            return null;
        }
    }

    public String write(Object v) {
        try {
            return json.writeValueAsString(v == null ? List.of() : v);
        } catch (Exception e) {
            return "[]";
        }
    }

    public String writeMap(Map<String, String> m) {
        return m == null || m.isEmpty() ? null : write(m);
    }
}
