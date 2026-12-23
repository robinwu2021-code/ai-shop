package ai.neargo.shop.product.mapper;

import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.store.entity.PrdStoreSku;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 门店 SKU 的特例写法（生成的 {@code CatalogMappers.StoreSkuMapper} 之外）：主体池与店级库存的原子加减、加锁读，以及
 * {@code uk_store_sku_market} 不含 deleted，取消过的门店价行逻辑删除后仍占着唯一键，
 * 再定价时只能把那一行复活 —— MyBatis-Plus 的条件更新会自动加 deleted = 0，碰不到它。
 */
public interface StoreSkuSqlMapper extends ProductTableMapper<PrdStoreSku> {

    /** 复活一条已取消、没有库存也没有锁定量的门店价行，只写价，不碰数量；返回 1 表示复活成功 */
    @Update("""
            UPDATE prd_store_sku
               SET deleted=0, price=#{row.price}, origin_price=#{row.originPrice}, on_sale=NULL,
                   version=version+1, updated_at=CURRENT_TIMESTAMP
             WHERE tenant_no='MAIN' AND entity_no=#{row.entityNo} AND store_no=#{row.storeNo}
               AND sku_no=#{row.skuNo} AND market=#{row.market} AND deleted=1
               AND sellable_qty IS NULL AND COALESCE(locked_qty, 0)=0
            """)
    int restoreCancelledPrice(@Param("row") PrdStoreSku row);

    /** 一个 SKU 的各店库存行（含逻辑删），按 id 加锁 */
    @Select("SELECT * FROM prd_store_sku WHERE tenant_no='MAIN' AND sku_no=#{skuNo} AND sellable_qty IS NOT NULL"
            + " AND deleted = 0 ORDER BY id FOR UPDATE")
    List<PrdStoreSku> lockSkuStoresCurrent(@Param("skuNo") String skuNo);

    /** 在已有的行上开库存：只设过门店价的行从 0 开始；返回 0 表示没有行，或者已经有库存 */
    @Update("""
            UPDATE prd_store_sku SET sellable_qty = 0, locked_qty = COALESCE(locked_qty, 0), version = version + 1
            WHERE store_no = #{storeNo} AND sku_no = #{skuNo} AND market = #{market} AND deleted = 0
              AND sellable_qty IS NULL
            """)
    int startStock(@Param("storeNo") String storeNo, @Param("skuNo") String skuNo, @Param("market") String market);

    // ---- 主体池库存（store_no 为空串）：条件写在 WHERE 里、靠影响行数判断，绝不先查后改 ----

    /**
     * 原子锁定：**条件写在 WHERE 里**，靠影响行数判断成功与否。
     * 先查后改在并发下必然超卖（两个请求都查到「还有 1 件」），这是唯一正确的写法。
     *
     * @return 1=锁定成功，0=可售不足
     */
    @Update("""
            UPDATE prd_store_sku SET locked_qty = locked_qty + #{qty}, version = version + 1
            WHERE store_no='' AND sellable_qty IS NOT NULL AND sku_no = #{skuNo} AND deleted = 0 AND sellable_qty - locked_qty >= #{qty}
            """)
    int lockPool(@Param("skuNo") String skuNo, @Param("qty") int qty);

    /** 释放：锁定量减回去，总量不动。{@code >= qty} 防止并发重复释放把 locked 减成负数。 */
    @Update("""
            UPDATE prd_store_sku SET locked_qty = locked_qty - #{qty}, version = version + 1
            WHERE store_no='' AND sellable_qty IS NOT NULL AND sku_no = #{skuNo} AND deleted = 0 AND locked_qty >= #{qty}
            """)
    int releasePool(@Param("skuNo") String skuNo, @Param("qty") int qty);

    /** 确认扣减：总量与锁定量同时减 —— 支付成功后这批货真正卖掉了。 */
    @Update("""
            UPDATE prd_store_sku SET sellable_qty = sellable_qty - #{qty}, locked_qty = locked_qty - #{qty},
                               version = version + 1
            WHERE store_no='' AND sellable_qty IS NOT NULL AND sku_no = #{skuNo} AND deleted = 0 AND locked_qty >= #{qty} AND sellable_qty >= #{qty}
            """)
    int confirmPool(@Param("skuNo") String skuNo, @Param("qty") int qty);

    /**
     * 退货入库：**只加 stock，不碰 locked_stock**。
     *
     * <p>这一笔的锁早在支付时就转成实扣了（confirm 把两个数一起减掉），
     * 现在货回来只是实存变多 —— 去动 locked_stock 会让它变成负数，
     * 而那个数一旦为负，之后每一次下单的「够不够」都算错。
     */
    @Update("""
            UPDATE prd_store_sku SET sellable_qty = sellable_qty + #{qty}, version = version + 1
             WHERE store_no='' AND sellable_qty IS NOT NULL AND sku_no = #{skuNo} AND deleted = 0
            """)
    int restorePool(@Param("skuNo") String skuNo, @Param("qty") int qty);

    /**
     * 手改库存：**设成这个数**。
     *
     * <p>`locked_stock` 不动 —— 已经被下单占住的量不属于「我数出来有多少」，
     * 把它一起清掉的话，那些单在支付时会扣到负数。
     */
    /*
     * {@code locked_stock <= #{stock}}：改到锁定量以下 = 已经锁给买家的货在账上没了，
     * 那几单付款确认时 {@link #confirmPool} 扣不动。0 行由调用方区分「不存在」与「低于锁定量」。
     */
    @Update("""
            UPDATE prd_store_sku SET sellable_qty = #{stock}, version = version + 1
            WHERE store_no='' AND sellable_qty IS NOT NULL AND sku_no = #{skuNo} AND deleted = 0 AND #{stock} >= 0
              AND #{stock} >= COALESCE(locked_qty, 0)
            """)
    int setPool(@Param("skuNo") String skuNo, @Param("stock") int stock);

    /** 写回，主体级库存那一档（没有按店库存行、主体只有一家店时）。口径同 {@link #syncSellable} */
    @Update("""
            UPDATE prd_store_sku SET sellable_qty = #{target} + locked_qty, version = version + 1
            WHERE store_no='' AND sellable_qty IS NOT NULL AND sku_no = #{skuNo} AND deleted = 0 AND #{target} >= 0
            """)
    int syncPool(@Param("skuNo") String skuNo, @Param("target") int target);

    /** 手动规则的写回，主体级那一档：只降不升 */
    @Update("""
            UPDATE prd_store_sku SET sellable_qty = #{cap} + locked_qty, version = version + 1
            WHERE store_no='' AND sellable_qty IS NOT NULL AND sku_no = #{skuNo} AND deleted = 0 AND #{cap} >= 0 AND sellable_qty - locked_qty > #{cap}
            """)
    int capPool(@Param("skuNo") String skuNo, @Param("cap") int cap);

    // ---- 店级库存：与主体池逐字同构，只多了 store_no；每条带 sellable_qty IS NOT NULL，只设过门店价的行不能冒充扣减成功 ----

    @Update("""
            UPDATE prd_store_sku SET locked_qty = locked_qty + #{qty}, version = version + 1
            WHERE store_no = #{storeNo} AND sku_no = #{skuNo} AND deleted = 0 AND sellable_qty IS NOT NULL
              AND sellable_qty - locked_qty >= #{qty}
            """)
    int lockStock(@Param("storeNo") String storeNo, @Param("skuNo") String skuNo,
                  @Param("qty") int qty);

    @Update("""
            UPDATE prd_store_sku SET locked_qty = locked_qty - #{qty}, version = version + 1
            WHERE store_no = #{storeNo} AND sku_no = #{skuNo} AND deleted = 0 AND sellable_qty IS NOT NULL
              AND locked_qty >= #{qty}
            """)
    int releaseStock(@Param("storeNo") String storeNo, @Param("skuNo") String skuNo,
                     @Param("qty") int qty);

    @Update("""
            UPDATE prd_store_sku SET sellable_qty = sellable_qty - #{qty}, locked_qty = locked_qty - #{qty},
                                     version = version + 1
            WHERE store_no = #{storeNo} AND sku_no = #{skuNo} AND deleted = 0 AND sellable_qty IS NOT NULL
              AND locked_qty >= #{qty} AND sellable_qty >= #{qty}
            """)
    int confirmStock(@Param("storeNo") String storeNo, @Param("skuNo") String skuNo,
                     @Param("qty") int qty);

    /** 店级退货入库。理由与 {@link #restorePool} 相同：只加总量。 */
    @Update("""
            UPDATE prd_store_sku SET sellable_qty = sellable_qty + #{qty}, version = version + 1
             WHERE store_no = #{storeNo} AND sku_no = #{skuNo} AND deleted = 0 AND sellable_qty IS NOT NULL
            """)
    int restoreStock(@Param("storeNo") String storeNo, @Param("skuNo") String skuNo,
                     @Param("qty") int qty);

    /** 手改门店库存：设成这个数，{@code locked_qty} 不动；与主体级 {@link #setPool} 同一条：不许改到锁定量以下。 */
    @Update("""
            UPDATE prd_store_sku SET sellable_qty = #{stock}, locked_qty = COALESCE(locked_qty, 0),
                                     version = version + 1
            WHERE store_no = #{storeNo} AND sku_no = #{skuNo} AND deleted = 0 AND sellable_qty IS NOT NULL
              AND #{stock} >= 0 AND #{stock} >= COALESCE(locked_qty, 0)
            """)
    int setStock(@Param("storeNo") String storeNo, @Param("skuNo") String skuNo,
                 @Param("stock") int stock);

    /**
     * 写回（TDD §18.1）：让线上可卖 = {@code target}。<b>一条 SQL 里用当下的 locked_qty 算</b>，
     * 不先读后写 —— 读与写之间有订单锁定的话，先读后写会把那笔锁定算丢。
     * 不走 {@link #setStock}：那条路被 {@code StockPort.setOnHand} 用，会发镜像回进销存。
     */
    @Update("""
            UPDATE prd_store_sku SET sellable_qty = #{target} + locked_qty, version = version + 1
            WHERE store_no = #{storeNo} AND sku_no = #{skuNo} AND deleted = 0 AND sellable_qty IS NOT NULL
              AND #{target} >= 0
            """)
    int syncSellable(@Param("storeNo") String storeNo, @Param("skuNo") String skuNo,
                     @Param("target") int target);

    /** 手动规则的写回：线上可卖超过 {@code cap} 才压到 cap，否则不动（只降不升） */
    @Update("""
            UPDATE prd_store_sku SET sellable_qty = #{cap} + locked_qty, version = version + 1
            WHERE store_no = #{storeNo} AND sku_no = #{skuNo} AND deleted = 0 AND sellable_qty IS NOT NULL
              AND #{cap} >= 0 AND sellable_qty - locked_qty > #{cap}
            """)
    int capSellable(@Param("storeNo") String storeNo, @Param("skuNo") String skuNo,
                    @Param("cap") int cap);
}
