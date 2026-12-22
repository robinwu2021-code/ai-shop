package ai.neargo.shop.promotion.mapper;

import ai.neargo.shop.common.config.MemberMarketingTableMapper;
import ai.neargo.shop.promotion.entity.EntInstance;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 顾客持有的卡券（会员营销库）。 */
public interface EntInstanceMapper extends MemberMarketingTableMapper<EntInstance> {

    /** 这个人用同一个请求键领到的那张；没有返回空 */
    @Select("SELECT i.* FROM ent_instance i JOIN ent_grant g ON g.tenant_no = i.tenant_no AND g.grant_no = i.grant_no "
            + "WHERE i.tenant_no = #{tenant} AND i.user_no = #{user} AND g.source_type = 'CLAIM' "
            + "AND g.source_no = #{source} AND i.deleted = 0 LIMIT 1")
    EntInstance claimed(@Param("tenant") String tenant, @Param("user") String user, @Param("source") String source);

    /** 在 [from, to) 里有卡券到期的主体，不含 {@code excluded}；时刻是 UTC */
    @Select("SELECT DISTINCT entity_no FROM ent_instance WHERE tenant_no = #{tenant} AND status = '"
            + EntInstance.ACTIVE + "' AND effective_until >= #{from} AND effective_until < #{to} AND entity_no <> #{excluded} "
            + "AND deleted = 0 ORDER BY entity_no")
    List<String> entitiesWithExpiring(@Param("tenant") String tenant, @Param("excluded") String excluded,
                                      @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);
}
