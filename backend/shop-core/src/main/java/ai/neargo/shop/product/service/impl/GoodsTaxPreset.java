package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.pricing.TaxClass;
import ai.neargo.shop.product.service.MerchantGoodsService.SaveCommand;
import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 新规格要带的门店预设税别（TDD-建商品带门店预设税别）。
 *
 * <p>发票设定在另一个库：要在商品事务开始之前读，不然会握着商品库连接再等一条。
 */
@Component
public class GoodsTaxPreset {

    private static final Logger log = LoggerFactory.getLogger(GoodsTaxPreset.class);

    private final ObjectProvider<InvoicePort> invoices;
    private final GoodsMapper goods;
    private final GoodsSaveSupport support;

    public GoodsTaxPreset(ObjectProvider<InvoicePort> invoices, GoodsMapper goods, GoodsSaveSupport support) {
        this.invoices = invoices;
        this.goods = goods;
        this.support = support;
    }

    /** @return 空 = 没有新规格、门店没设预设，或读不到 */
    public TaxClass forSave(String merchantNo, SaveCommand cmd) {
        if (cmd.skus() == null || cmd.skus().stream().noneMatch(GoodsSkuWriter::isNew)) {
            return null;
        }
        return cmd.goodsNo() == null || cmd.goodsNo().isBlank() ? read(merchantNo, support.homeStore(merchantNo))
                : forGoods(cmd.goodsNo());
    }

    /** 已有商品看它自己的归属门店，不看当前操作人在哪家店 */
    public TaxClass forGoods(String goodsNo) {
        PrdGoods row = DataScopeContext.executeWithoutScope(() -> goods.selectOne(Wrappers.<PrdGoods>lambdaQuery()
                .select(PrdGoods::getEntityNo, PrdGoods::getStoreNo).eq(PrdGoods::getGoodsNo, goodsNo)));
        return row == null ? null : read(row.getEntityNo(), row.getStoreNo());
    }

    private TaxClass read(String entityNo, String storeNo) {
        InvoicePort port = invoices.getIfAvailable();
        if (port == null || storeNo == null) {
            return null;
        }
        try {
            return TaxClass.ofTaxType(port.storeSettings(new InvoicePort.Scope("MAIN", entityNo, storeNo, "SYSTEM"))
                    .defaultTaxType());
        } catch (RuntimeException e) {
            // 发票设定读不到不该挡住建商品：税别留空，由老板补
            log.warn("[建商品] 读不到门店预设税别，新规格的税别留空：store={}", storeNo, e);
            return null;
        }
    }
}
