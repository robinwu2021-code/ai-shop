package ai.neargo.shop.product.mapper;

import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.store.entity.PrdStockLock;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 小数占用量单独读写：{@code claim_qty} 是待批准的加列，没有它时只影响小数数量。 */
public interface SalesQuotaSqlMapper extends ProductTableMapper<PrdStockLock> {
    /**
     * 只有批次号没有索引可走，会整表加锁、把零售下单也卡住；所以带上规则号，并固定走（规则号，批次号）唯一键 ——
     * 表小的时候优化器也会选全表扫描。
     */
    @Select("""
            <script>
            SELECT /*+ INDEX(prd_stock_lock uk_prd_stock_lock_restriction__batch_no) */ * FROM prd_stock_lock
             WHERE restriction_no IN <foreach collection="restrictions" item="no" open="(" separator="," close=")">#{no}</foreach>
               AND batch_no=#{batch} AND tenant_no='MAIN' AND entity_no=#{entity} AND lock_type='QUOTA'
             ORDER BY restriction_no FOR UPDATE
            </script>""")
    List<PrdStockLock> lockClaims(@Param("entity") String entity,
            @Param("restrictions") Collection<String> restrictions, @Param("batch") String batch);

    @Update("UPDATE prd_stock_lock SET claim_qty=#{quantity} WHERE tenant_no='MAIN' AND claim_no=#{claim}")
    int writeFraction(@Param("claim") String claim, @Param("quantity") BigDecimal quantity);

    @Select("SELECT claim_qty FROM prd_stock_lock WHERE tenant_no='MAIN' AND claim_no=#{claim}")
    BigDecimal readFraction(@Param("claim") String claim);
}
