package ai.neargo.shop.product.policy;

import ai.neargo.shop.store.entity.PrdStoreCategory;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 主体按平台类目设置记不记库存（V345，TDD-商品纳入进销存开关 §3），放在 {@code prd_store_category} 的「主体级行」上：
 * 门店号与目录号存空串、{@code platform_category_no} 是平台类目、只用 {@code inv_managed}。
 * 同一张表里门店号非空的是商家的门店展示分类，不是这里的开关；读写一律从 {@link #entityLevel()} 起手。
 *
 * <p>{@code category_no}（全表唯一）用 {@link #keyOf} 按「主体 + 平台类目」算出来：同一个开关永远落同一行，
 * 两个人同时首次设置时撞唯一键而不是各插一行。
 *
 * <p><b>稀疏</b>：没有行 = 用平台默认（实物 / 生鲜记，服务 / 券 / 虚拟不记）。<b>行只改不删。</b>
 */
public final class CategoryInvSwitches {

    /** 主体级行的门店号与目录号 */
    public static final String ENTITY_LEVEL = "";

    /** 主体级行（门店号为空串） */
    public static LambdaQueryWrapper<PrdStoreCategory> entityLevel() {
        return Wrappers.<PrdStoreCategory>lambdaQuery().eq(PrdStoreCategory::getStoreNo, ENTITY_LEVEL);
    }

    /** 新的主体级开关行：租户、门店号、目录号按约定填好 */
    public static PrdStoreCategory newRow(String entityNo, String platformCategoryNo, int managed) {
        PrdStoreCategory row = new PrdStoreCategory();
        row.setTenantNo("MAIN");
        row.setEntityNo(entityNo);
        row.setStoreNo(ENTITY_LEVEL);
        row.setCatalogNo(ENTITY_LEVEL);
        row.setCategoryNo(keyOf(entityNo, platformCategoryNo));
        row.setPlatformCategoryNo(platformCategoryNo);
        row.setInvManaged(managed);
        return row;
    }

    /** 「主体 + 平台类目」→ 32 位以内的行编号 */
    public static String keyOf(String entityNo, String categoryNo) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256")
                    .digest((entityNo + "|" + categoryNo).getBytes(StandardCharsets.UTF_8));
            return "INV" + HexFormat.of().formatHex(d).substring(0, 29);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private CategoryInvSwitches() {
    }
}
