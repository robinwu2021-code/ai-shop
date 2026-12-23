package ai.neargo.shop.product.mapper;

import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.store.entity.PrdStockLock;
import java.math.BigDecimal;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 小数占用量单独读写：{@code claim_qty} 是待批准的加列，没有它时只影响小数数量。 */
public interface SalesQuotaSqlMapper extends ProductTableMapper<PrdStockLock> {
    @Update("UPDATE prd_stock_lock SET claim_qty=#{quantity} WHERE tenant_no='MAIN' AND claim_no=#{claim}")
    int writeFraction(@Param("claim") String claim, @Param("quantity") BigDecimal quantity);

    @Select("SELECT claim_qty FROM prd_stock_lock WHERE tenant_no='MAIN' AND claim_no=#{claim}")
    BigDecimal readFraction(@Param("claim") String claim);
}
