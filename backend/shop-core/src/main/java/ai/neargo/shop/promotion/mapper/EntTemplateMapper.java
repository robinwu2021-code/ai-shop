package ai.neargo.shop.promotion.mapper;

import ai.neargo.shop.common.config.MemberMarketingTableMapper;
import ai.neargo.shop.promotion.entity.EntTemplate;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 卡券模板（会员营销库）。 */
public interface EntTemplateMapper extends MemberMarketingTableMapper<EntTemplate> {

    /** 每张券最新一版的主键，拼在 {@code id IN (…)} 里 */
    String LATEST_IDS = "SELECT MAX(id) FROM ent_template WHERE deleted = 0 GROUP BY tenant_no, template_no";

    /**
     * 一个主体的券，每张取最新一版，按建券先后倒序。次卡、储值卡不在内。
     *
     * @param templateNo   给了就只取这一张（含已结束、已归档）；为空取列表
     * @param includeEnded 列表要不要带已结束的
     */
    @Select("""
            <script>
            SELECT t.* FROM ent_template t
            JOIN (SELECT MIN(id) AS first_id, MAX(id) AS last_id FROM ent_template
                  WHERE tenant_no = #{tenant} AND entity_no = #{entity} AND deleted = 0
                    AND kind IN ('ORDER_COUPON', 'STORE_EXCHANGE')
                  <if test="templateNo != null"> AND template_no = #{templateNo}</if>
                  GROUP BY template_no) v ON v.last_id = t.id
            <where>
              <if test="templateNo == null"> t.archived_at IS NULL
                <if test="!includeEnded"> AND t.status &lt;&gt; 'DISABLED'</if></if>
            </where>
            ORDER BY v.first_id DESC
            </script>
            """)
    List<EntTemplate> latest(@Param("tenant") String tenant, @Param("entity") String entity,
                             @Param("templateNo") String templateNo, @Param("includeEnded") boolean includeEnded);

    /** 一张券的最新一版，不限主体；没有返回空 */
    @Select("SELECT * FROM ent_template WHERE tenant_no = #{tenant} AND template_no = #{templateNo} AND deleted = 0 "
            + "AND kind IN ('ORDER_COUPON', 'STORE_EXCHANGE') ORDER BY id DESC LIMIT 1")
    EntTemplate current(@Param("tenant") String tenant, @Param("templateNo") String templateNo);
}
