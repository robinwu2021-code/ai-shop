package ai.neargo.shop.promotion.mapper;

import ai.neargo.shop.common.config.MemberMarketingTableMapper;
import ai.neargo.shop.promotion.entity.EntTemplate;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 卡券模板（会员营销库）。 */
public interface EntTemplateMapper extends MemberMarketingTableMapper<EntTemplate> {

    /** 每张券最新一版的主键，拼在 {@code id IN (…)} 里 */
    String LATEST_IDS = "SELECT MAX(id) FROM ent_template WHERE deleted = 0 GROUP BY tenant_no, template_no";

    /**
     * 一个主体的券或次卡，每张取最新一版，按新建先后倒序。
     *
     * @param kinds        要哪几类
     * @param templateNo   给了就只取这一张（含已结束、已归档）；为空取列表
     * @param includeEnded 列表要不要带已结束的
     */
    @Select("""
            <script>
            SELECT t.* FROM ent_template t
            JOIN (SELECT MIN(id) AS first_id, MAX(id) AS last_id FROM ent_template
                  WHERE tenant_no = #{tenant} AND entity_no = #{entity} AND deleted = 0
                    AND kind IN
                  <foreach collection="kinds" item="kind" open="(" separator="," close=")">#{kind}</foreach>
                  <if test="templateNo != null"> AND template_no = #{templateNo}</if>
                  GROUP BY template_no) v ON v.last_id = t.id
            <where>
              <if test="templateNo == null"> t.archived_at IS NULL
                <if test="!includeEnded"> AND t.status &lt;&gt; 'DISABLED'</if></if>
            </where>
            ORDER BY v.first_id DESC
            </script>
            """)
    List<EntTemplate> latestOf(@Param("tenant") String tenant, @Param("entity") String entity,
                               @Param("kinds") List<String> kinds, @Param("templateNo") String templateNo,
                               @Param("includeEnded") boolean includeEnded);

    /** 券，不含次卡、储值卡 */
    default List<EntTemplate> latest(String tenant, String entity, String templateNo, boolean includeEnded) {
        return latestOf(tenant, entity, List.of(EntTemplate.ORDER_COUPON, EntTemplate.STORE_EXCHANGE), templateNo,
                includeEnded);
    }

    /**
     * {@code at} 那一刻这个规格卖的是哪张次卡的哪一版；停售、结束的也给，由调用方判。没有返回空。
     * 订单时间只到秒，多放一秒，同一秒里先定义后下单的才对得上。
     */
    default EntTemplate cardSoldBy(String tenant, String entity, String skuNo, LocalDateTime at) {
        return cardOfSku(tenant, entity, skuNo, at.plusSeconds(1));
    }

    @Select("SELECT * FROM ent_template WHERE tenant_no = #{tenant} AND entity_no = #{entity} "
            + "AND sale_sku_no = #{sku} AND kind = 'PAID_CARD' AND effective_from <= #{at} AND deleted = 0 "
            + "ORDER BY id DESC LIMIT 1")
    EntTemplate cardOfSku(@Param("tenant") String tenant, @Param("entity") String entity, @Param("sku") String sku,
                          @Param("at") LocalDateTime at);

    /** 指定的那一版 */
    @Select("SELECT * FROM ent_template WHERE tenant_no = #{tenant} AND version_no = #{versionNo} AND deleted = 0")
    EntTemplate version(@Param("tenant") String tenant, @Param("versionNo") String versionNo);

    /** 一张券的最新一版，不限主体；没有返回空 */
    @Select("SELECT * FROM ent_template WHERE tenant_no = #{tenant} AND template_no = #{templateNo} AND deleted = 0 "
            + "AND kind IN ('ORDER_COUPON', 'STORE_EXCHANGE') ORDER BY id DESC LIMIT 1")
    EntTemplate current(@Param("tenant") String tenant, @Param("templateNo") String templateNo);
}
