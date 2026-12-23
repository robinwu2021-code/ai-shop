package ai.neargo.shop.beauty.entity;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.Set;
import lombok.Getter;
import lombok.Setter;
import tools.jackson.databind.ObjectMapper;

/**
 * 美业门店政策头，存在行业共用表 {@code ind_store_policy}（与餐饮同表，每店每行业一行；TDD-美业域迁移新库 B-2）。
 * 读一律经 {@link #beautyQuery()} 带上 {@code industry_code='BEAUTY'}，写入时行业码由字段默认值带上。
 */
@Getter
@Setter
@TableName("ind_store_policy")
public class BtyStorePolicy extends BaseEntity {
    public static final String INDUSTRY = "BEAUTY";
    /** 政策头状态：在用、停用。 */
    public static final String ACTIVE = "ACTIVE";
    public static final String INACTIVE = "INACTIVE";

    /** 共用表的 {@code tenant_no} 没有库默认值（美业自有表有默认租户），平台审计也不填它：在这里带上。 */
    public BtyStorePolicy() {
        setTenantNo(BeautyTenant.NO);
    }

    /** 主体数据域；由可信调用范围确定。 */
    private String entityNo;
    /** 政策号。 */
    private String policyNo;
    /** 门店。 */
    private String storeNo;
    /** 行业：美业固定为 BEAUTY；同店的餐饮行由 FNB 区分。 */
    private String industryCode = INDUSTRY;
    /** 当前版本。 */
    private String currentPolicyVersionNo;
    /** ACTIVE或INACTIVE。 */
    private String status;
    /** 门店开的能力码，JSON 数组；空 = 都没开。 */
    private String capabilities;

    public Set<String> capabilitySet(ObjectMapper json) {
        return capabilities == null ? Set.of() : Set.of(json.readValue(capabilities, String[].class));
    }

    /** 只看美业的行。 */
    public static LambdaQueryWrapper<BtyStorePolicy> beautyQuery() {
        return Wrappers.<BtyStorePolicy>lambdaQuery().eq(BtyStorePolicy::getIndustryCode, INDUSTRY);
    }
}
