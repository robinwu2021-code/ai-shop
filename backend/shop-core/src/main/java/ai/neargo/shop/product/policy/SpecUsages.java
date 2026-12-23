package ai.neargo.shop.product.policy;

import ai.neargo.shop.store.entity.PrdSpecUsage;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;

/**
 * 规格用量 {@code prd_spec_usage}：一张表装三种「在哪个范围用哪些维度 / 取值」——
 * 类目绑定（CATEGORY）、品类推荐（CATEGORY_TYPE）、商家在类目下的覆盖（MCH_CATEGORY）；
 * value_no 为空串是维度级行，非空是取值级行。取值常量与常用查询条件集中在这里（生成实体不带）；
 * 状态是 {@code prd_spec_usage.status}（启用 / 停用）。
 */
public final class SpecUsages {

    public static final String CATEGORY = "CATEGORY";
    public static final String MERCHANT_CATEGORY = "MCH_CATEGORY";
    public static final String CATEGORY_TYPE = "CATEGORY_TYPE";
    /** 品类推荐里「所有品类都用」 */
    public static final String ALL_TYPES = "*";
    public static final String MERCHANT = "MERCHANT";
    public static final String DIM_LEVEL = "";
    public static final String ACTIVE = "ACTIVE";
    public static final String DISABLED = "DISABLED";

    private SpecUsages() {
    }

    public static String merchantCategoryRef(String merchantNo, String categoryNo) {
        return merchantNo + "/" + categoryNo;
    }

    /** 覆盖行是否「用」：只有显式 DISABLED 才算不用，与旧表 enabled 为空即启用同义 */
    public static boolean enabled(PrdSpecUsage u) {
        return !DISABLED.equals(u.getStatus());
    }

    public static boolean dimLevel(PrdSpecUsage u) {
        return DIM_LEVEL.equals(u.getValueNo()) || u.getValueNo() == null;
    }

    /** 类目绑定的维度（原 prd_category_spec） */
    public static LambdaQueryWrapper<PrdSpecUsage> categoryDims() {
        return Wrappers.<PrdSpecUsage>lambdaQuery().eq(PrdSpecUsage::getScopeType, CATEGORY)
                .eq(PrdSpecUsage::getValueNo, DIM_LEVEL);
    }

    /** 类目裁出的取值子集（原 prd_category_spec_value） */
    public static LambdaQueryWrapper<PrdSpecUsage> categoryValues() {
        return Wrappers.<PrdSpecUsage>lambdaQuery().eq(PrdSpecUsage::getScopeType, CATEGORY)
                .ne(PrdSpecUsage::getValueNo, DIM_LEVEL);
    }

    /** 一个商家在一个类目下的全部覆盖（原 prd_merchant_spec_override），维度级与取值级都在 */
    public static LambdaQueryWrapper<PrdSpecUsage> overrides(String merchantNo, String categoryNo) {
        return Wrappers.<PrdSpecUsage>lambdaQuery().eq(PrdSpecUsage::getScopeType, MERCHANT_CATEGORY)
                .eq(PrdSpecUsage::getScopeRef, merchantCategoryRef(merchantNo, categoryNo));
    }
}
