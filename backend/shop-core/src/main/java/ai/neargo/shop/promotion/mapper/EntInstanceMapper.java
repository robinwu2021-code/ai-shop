package ai.neargo.shop.promotion.mapper;

import ai.neargo.shop.common.config.MemberMarketingTableMapper;
import ai.neargo.shop.promotion.entity.EntInstance;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 顾客持有的卡券（会员营销库）。 */
public interface EntInstanceMapper extends MemberMarketingTableMapper<EntInstance> {

    /** 这个人用同一个请求键领到的那张；没有返回空 */
    @Select("SELECT i.* FROM ent_instance i JOIN ent_grant g ON g.tenant_no = i.tenant_no AND g.grant_no = i.grant_no "
            + "WHERE i.tenant_no = #{tenant} AND i.user_no = #{user} AND g.source_type = 'CLAIM' "
            + "AND g.source_no = #{source} AND i.deleted = 0 LIMIT 1")
    EntInstance claimed(@Param("tenant") String tenant, @Param("user") String user, @Param("source") String source);
}
