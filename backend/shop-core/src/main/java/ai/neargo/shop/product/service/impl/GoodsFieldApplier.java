package ai.neargo.shop.product.service.impl;

import static ai.neargo.shop.product.policy.GoodsKinds.SALE_ACTIVITY_ONLY;
import static ai.neargo.shop.product.policy.GoodsKinds.SALE_NORMAL;
import static ai.neargo.shop.product.policy.GoodsKinds.TYPE_FRESH;
import static ai.neargo.shop.product.policy.GoodsKinds.TYPE_SERVICE;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.product.service.CategoryService;
import ai.neargo.shop.product.service.MerchantGoodsService.GoodsParam;
import ai.neargo.shop.product.service.MerchantGoodsService.SaveCommand;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdServiceDefinition;
import ai.neargo.shop.store.mapper.GoodsMappers.ServiceDefinitionMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/** 把保存命令落到商品行上（与旧 {@code save} 的字段段、{@code applyOptional} 同口径）；只改对象，不写库。 */
@Component
public class GoodsFieldApplier {

    private final CategoryService categories;
    private final MerchantQueryPort merchants;
    private final ServiceDefinitionMapper definitions;
    private final GoodsCommands commands;

    public GoodsFieldApplier(CategoryService categories, MerchantQueryPort merchants, ServiceDefinitionMapper definitions,
                             GoodsCommands commands) {
        this.categories = categories;
        this.merchants = merchants;
        this.definitions = definitions;
        this.commands = commands;
    }

    public void apply(String merchantNo, PrdGoods g, SaveCommand cmd, boolean isNew) {
        g.setTitle(cmd.title());
        g.setSubtitle(cmd.subtitle());
        g.setTitleI18n(commands.writeMap(cmd.titleI18n()));
        g.setSubtitleI18n(commands.writeMap(cmd.subtitleI18n()));
        // 形态由类目决定；查无此类目不兜底成 NORMAL —— 那等于把一条错误数据静默转成合法数据
        String type = categories.categoryTypeOf(cmd.categoryNo());
        if (type == null) {
            throw BizException.of(ErrorCode.CATEGORY_NOT_FOUND);
        }
        // 归档类目不能被新选中；已经在里面的商品照旧能保存（否则运营归档一个类目会冻住底下所有商品）
        boolean categoryChanged = isNew || !cmd.categoryNo().equals(g.getCategoryNo());
        if (categoryChanged && !categories.isActive(cmd.categoryNo())) {
            throw BizException.of(ErrorCode.CATEGORY_NOT_FOUND);
        }
        g.setType(type);
        if (cmd.fulfillments() != null) {
            g.setFulfillments(commands.write(checkedFulfillments(merchantNo, cmd.fulfillments())));
        }
        g.setCategoryNo(cmd.categoryNo().isBlank() ? null : cmd.categoryNo());
        applyOptional(g, cmd);
        applyContent(g, cmd);
        g.setSpecGroups(commands.specGroupsJson(cmd.specGroups()));
        g.setStdNo(cmd.stdNo() == null || cmd.stdNo().isBlank() ? null : cmd.stdNo());
    }

    /** 服务类商品有服务定义时，时长由定义发布写并镜像过来 */
    public boolean durationOwnedByDefinition(PrdGoods g) {
        return g.getGoodsNo() != null && DataScopeContext.executeWithoutScope(() -> definitions.selectCount(
                Wrappers.<PrdServiceDefinition>lambdaQuery().eq(PrdServiceDefinition::getGoodsNo, g.getGoodsNo()))) > 0;
    }

    /** 不能为空、取值要认得；实物类要是商家开着的路（服务类两路是商品属性，不受店铺开关影响） */
    private List<String> checkedFulfillments(String merchantNo, List<String> ways) {
        if (ways.isEmpty() || ways.stream().anyMatch(f -> !Fulfillments.isValid(f))) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        Set<String> enabled = merchants.enabledFulfillments(merchantNo, null);
        if (!enabled.isEmpty() && ways.stream().anyMatch(f -> !Fulfillments.SERVICE_LIKE.contains(f) && !enabled.contains(f))) {
            throw BizException.of(ErrorCode.FULFILLMENT_NOT_SUPPORTED);
        }
        return ways;
    }

    private void applyContent(PrdGoods g, SaveCommand cmd) {
        g.setCover(cmd.cover() == null ? "" : cmd.cover());
        if (cmd.images() != null) {
            g.setImages(commands.write(cmd.images()));
        }
        if (cmd.detail() != null) {
            g.setDetail(cmd.detail().isBlank() ? null : cmd.detail());
        }
        if (cmd.params() != null) {
            List<GoodsParam> kept = cmd.params().stream().filter(x -> x != null && x.label() != null && !x.label().isBlank())
                    .toList();
            g.setParams(kept.isEmpty() ? null : commands.write(kept));
        }
        if (cmd.restrictedRegions() != null) {
            g.setRestrictedRegions(cmd.restrictedRegions().isEmpty() ? null : commands.write(cmd.restrictedRegions()));
        }
        if (cmd.detailImages() != null) {
            g.setDetailImages(cmd.detailImages().isEmpty() ? null : commands.write(cmd.detailImages()));
        }
    }

    private void applyOptional(PrdGoods g, SaveCommand cmd) {
        if (cmd.saleMode() != null) {
            // 只认两个值：拼错一个字母就是一件哪条闸都认不出的货
            if (!SALE_NORMAL.equals(cmd.saleMode()) && !SALE_ACTIVITY_ONLY.equals(cmd.saleMode())) {
                throw BizException.of(ErrorCode.BAD_REQUEST);
            }
            g.setSaleMode(cmd.saleMode());
        }
        if (cmd.limitPerUser() != null) {
            g.setLimitPerUser(Math.max(cmd.limitPerUser(), 0)); // 负数限购会让谁都买不了
        }
        if (cmd.fresh() != null && TYPE_FRESH.equals(g.getType())) {
            var f = cmd.fresh();
            if (f.cutoffAt() != null) {
                g.setCutoffAt(f.cutoffAt());
            }
            if (f.arrivalDesc() != null) {
                g.setArrivalDesc(f.arrivalDesc());
            }
            if (f.weighed() != null) {
                g.setWeighed(f.weighed() ? 1 : 0);
            }
            if (f.origin() != null) {
                g.setOrigin(f.origin());
            }
        }
        if (cmd.service() != null && TYPE_SERVICE.equals(g.getType())) {
            // 有服务定义的商品这里不写时长：草稿里的旧时长会在换版时盖回去
            if (cmd.service().durationMin() != null && !durationOwnedByDefinition(g)) {
                g.setDurationMin(cmd.service().durationMin());
            }
            if (cmd.service().storeName() != null) {
                g.setStoreName(cmd.service().storeName());
            }
        }
    }
}
