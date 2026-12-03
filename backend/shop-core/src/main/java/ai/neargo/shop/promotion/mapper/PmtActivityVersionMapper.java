package ai.neargo.shop.promotion.mapper;

import ai.neargo.shop.common.config.MemberMarketingTableMapper;
import ai.neargo.shop.promotion.entity.PmtActivityVersion;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

/** Core persistence adapter for pmt_activity_version. */
public interface PmtActivityVersionMapper extends MemberMarketingTableMapper<PmtActivityVersion> {
    @org.apache.ibatis.annotations.Select("SELECT COALESCE(MAX(version_index),0) FROM pmt_activity_version "
            + "WHERE tenant_no=#{tenant} AND activity_no=#{activity} AND deleted=0")
    int lastIndex(@org.apache.ibatis.annotations.Param("tenant") String tenant,
                  @org.apache.ibatis.annotations.Param("activity") String activity);

    /** 商家活动当前发布版本的规则集（P6-R2）；活动不存在、是统一活动或还没有版本时为 null */
    @org.apache.ibatis.annotations.Select("SELECT v.rule_snapshot FROM pmt_activity_version v "
            + "JOIN pmt_activity a ON a.tenant_no = v.tenant_no AND a.current_version_no = v.version_no "
            + "AND a.activity_no = v.activity_no AND a.deleted = 0 AND a.draft_snapshot IS NULL "
            + "WHERE a.activity_no = #{activity} AND v.deleted = 0")
    String currentMerchantRules(@org.apache.ibatis.annotations.Param("activity") String activity);
}
