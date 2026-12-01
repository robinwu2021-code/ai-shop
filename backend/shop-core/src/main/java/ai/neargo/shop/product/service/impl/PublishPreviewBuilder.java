package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.product.dto.GoodsDiffs;
import ai.neargo.shop.product.dto.PublishPreviewVO;
import ai.neargo.shop.product.dto.PublishPreviewVO.DiffRow;
import ai.neargo.shop.product.service.GoodsRevisionService;
import ai.neargo.shop.product.service.MerchantGoodsService.SaveCommand;
import ai.neargo.shop.product.service.MerchantGoodsService.Sku;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdGoodsRevision;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.mapper.GoodsMappers.SkuMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** 草稿 vs 线上的字段级差异：商家发布确认页与运营审核抽屉共用 —— 两边看的必须是同一份。 */
@Component
public class PublishPreviewBuilder {

    private final GoodsCommands commands;
    private final SpecBaker baker;
    private final SkuMapper skus;
    private final GoodsSkuStock stock;
    private final GoodsRevisionService revisions;

    public PublishPreviewBuilder(GoodsCommands commands, SpecBaker baker, SkuMapper skus, GoodsSkuStock stock,
                                 GoodsRevisionService revisions) {
        this.commands = commands;
        this.baker = baker;
        this.skus = skus;
        this.stock = stock;
        this.revisions = revisions;
    }

    public PublishPreviewVO build(PrdGoods live, PrdGoodsRevision draft) {
        SaveCommand cmd = commands.parse(draft.getPayload());
        if (cmd == null) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        boolean stale = draft.getBaseGoodsVersion() != null && !draft.getBaseGoodsVersion().equals(live.getVersion());
        // dry-run 固化草稿的规格：与真发布同一套规则，否则预览会说谎
        String groups = commands.specGroupsJson(cmd.specGroups());
        BakedSpecs baked = groups.isBlank() ? null : baker.bake(live.getEntityNo(), cmd.categoryNo(), groups);
        List<String> blocked = baked == null ? List.of() : baked.unresolved().stream().distinct().toList();
        String bakedGroups = baked == null ? groups : baked.specGroupsJson();
        List<DiffRow> rows = new ArrayList<>();
        GoodsDiffs.row(rows, "title", "标题", live.getTitle(), cmd.title());
        GoodsDiffs.row(rows, "subtitle", "副标题", live.getSubtitle(), cmd.subtitle());
        GoodsDiffs.row(rows, "cover", "封面", live.getCover(), cmd.cover());
        GoodsDiffs.row(rows, "spec", "规格", GoodsDiffs.renderGroups(live.getSpecGroups()), GoodsDiffs.renderGroups(bakedGroups));
        GoodsDiffs.row(rows, "params", "参数", GoodsDiffs.renderParams(live.getParams()),
                GoodsDiffs.renderParams(cmd.params() == null ? live.getParams() : commands.write(cmd.params())));
        skuRows(rows, live, cmd.skus() == null ? List.of() : cmd.skus());
        List<DiffRow> overwrites = List.of();
        String staleBy = null;
        if (stale) {
            var now = revisions.onlineSnapshot(live.getGoodsNo());
            var base = revisions.pendingBaseSnapshot(live.getGoodsNo());
            if (now != null) {
                staleBy = now.publishedBy();
                // 基版与线上是同一版 = 中间没人发过布，没有「会被覆盖」的东西
                if (base != null && base.revisionNo() != now.revisionNo()) {
                    overwrites = GoodsDiffs.between(commands.parse(now.payload()), commands.parse(base.payload()));
                }
            }
        }
        return new PublishPreviewVO(rows, blocked, stale, live.getVersion(), overwrites, staleBy);
    }

    /** SKU 按位次比价格与库存（档位文案差异已含在「规格」一行里）；库存取默认可售量 */
    private void skuRows(List<DiffRow> rows, PrdGoods live, List<Sku> next) {
        List<PrdSku> current = DataScopeContext.executeWithoutScope(() -> skus.selectList(Wrappers.<PrdSku>lambdaQuery()
                .eq(PrdSku::getGoodsNo, live.getGoodsNo()).orderByAsc(PrdSku::getId)));
        Map<String, Integer> available = stock.defaultAvailable(live, current);
        for (int i = 0; i < Math.max(current.size(), next.size()); i++) {
            String before = i < current.size() ? current.get(i).getSpec() + " ¥" + current.get(i).getPrice()
                    + " 库存" + available.getOrDefault(current.get(i).getSkuNo(), 0) : null;
            String after = i < next.size() ? String.join(" · ", next.get(i).optionValues() == null ? List.of()
                    : next.get(i).optionValues()) + " ¥" + next.get(i).price() + " 库存" + next.get(i).stock() : null;
            GoodsDiffs.row(rows, "sku" + i, "第 " + (i + 1) + " 档", before, after);
        }
    }
}
