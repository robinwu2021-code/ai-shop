package ai.neargo.shop.product.service.impl;

import static ai.neargo.shop.product.policy.GoodsKinds.TYPE_SERVICE;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.product.service.InvManagedService;
import ai.neargo.shop.spi.fulfillment.FreightPort;
import ai.neargo.shop.spi.platform.PlatformSwitchPort;
import ai.neargo.shop.spi.product.ProductEvents.SkuUpserted;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** 保存引擎的几件周边事：新商品默认值、运费模板、服务时长直写、SKU 变更事件、审核开关。 */
@Component
public class GoodsSaveSupport {

    private final GoodsMapper goods;
    private final MerchantQueryPort merchants;
    private final ObjectProvider<FreightPort> freight;
    private final PlatformSwitchPort switches;
    private final InvManagedService invManaged;
    private final OutboxEventBus events;
    private final GoodsCommands commands;
    private final GoodsFieldApplier applier;

    public GoodsSaveSupport(GoodsMapper goods, MerchantQueryPort merchants, ObjectProvider<FreightPort> freight,
                            PlatformSwitchPort switches, InvManagedService invManaged, OutboxEventBus events,
                            GoodsCommands commands, GoodsFieldApplier applier) {
        this.goods = goods;
        this.merchants = merchants;
        this.freight = freight;
        this.switches = switches;
        this.invManaged = invManaged;
        this.events = events;
        this.commands = commands;
        this.applier = applier;
    }

    /** 新商品：归属门店 = 这次请求作用的店（取不到回落主体默认店，不留空）；履约默认实物类全支持，由商家收窄 */
    public PrdGoods newGoods(String merchantNo) {
        PrdGoods g = new PrdGoods();
        g.setGoodsNo(BizKey.next(BizKey.GOODS));
        g.setEntityNo(merchantNo);
        g.setStoreNo(homeStore(merchantNo));
        g.setRating(50);
        g.setRatingCount(0);
        g.setSales(0);
        g.setLimitPerUser(0);
        g.setFulfillments(commands.write(new ArrayList<>(Fulfillments.PHYSICAL)));
        return g;
    }

    /** 新商品归属的门店 */
    public String homeStore(String merchantNo) {
        String store = BizContext.current().currentStoreNo();
        return store != null && !store.isBlank() ? store : merchants.defaultStoreNo(merchantNo).orElse(null);
    }

    /** 运费模板是物流设置不是买家看的内容：放在草稿分支之前直接落主行；不传不改、空串清空、只能选平台在用的 */
    public void applyFreightTemplate(PrdGoods g, boolean isNew, String requested) {
        if (requested == null) {
            return;
        }
        String no = requested.isBlank() ? null : requested.trim();
        FreightPort port = freight.getIfAvailable();
        if (no != null && (port == null || !port.active(no))) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        g.setFreightTemplateNo(no);
        if (!isNew) {
            // 清空要显式 set null：updateById 跳过空字段
            DataScopeContext.executeWithoutScope(() -> goods.update(null, Wrappers.<PrdGoods>lambdaUpdate()
                    .eq(PrdGoods::getGoodsNo, g.getGoodsNo()).set(PrdGoods::getFreightTemplateNo, no)));
        }
    }

    /** 服务时长单独直写一列（没有服务定义时）：updateById 之外再写一次，保证与定义镜像同一口径 */
    public void writeDuration(PrdGoods g) {
        if (!TYPE_SERVICE.equals(g.getType()) || g.getDurationMin() == null || applier.durationOwnedByDefinition(g)) {
            return;
        }
        DataScopeContext.executeWithoutScope(() -> goods.update(null, Wrappers.<PrdGoods>lambdaUpdate()
                .set(PrdGoods::getDurationMin, g.getDurationMin())
                .eq(PrdGoods::getEntityNo, g.getEntityNo()).eq(PrdGoods::getGoodsNo, g.getGoodsNo())));
    }

    /** 进销存等下游按 SKU 跟随；SKU 行按市场多行，一个 SKU 只发一次 */
    public void publishSkuUpserted(String merchantNo, PrdGoods g, GoodsSkuWriter.Saved saved) {
        if (saved.rows().isEmpty()) {
            return;
        }
        boolean managed = invManaged.isManaged(g.getEntityNo(), g.getCategoryNo(), g.getInvMode());
        Set<String> sent = new HashSet<>();
        for (PrdSku row : saved.rows()) {
            if (row.getSkuNo() != null && sent.add(row.getSkuNo())) {
                events.publish(new SkuUpserted(row.getSkuNo(), merchantNo, g.getGoodsNo(), g.getTitle(), row.getSpec(),
                        row.getBarcode(), row.getMerchantSkuCode(), row.getSaleUnit(), managed,
                        saved.initialStock().get(row.getSkuNo()), g.getStoreNo()));
            }
        }
    }

    /** 商品审核开关（运营在界面上定）：关着时保存 / 提交即过审 */
    public boolean auditRequired() {
        return switches.bool("goods.audit", true);
    }
}
