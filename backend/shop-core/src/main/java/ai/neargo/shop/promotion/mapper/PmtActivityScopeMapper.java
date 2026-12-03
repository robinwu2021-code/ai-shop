package ai.neargo.shop.promotion.mapper;

import ai.neargo.shop.common.config.MemberMarketingTableMapper;
import ai.neargo.shop.promotion.entity.MerchantScopeRow;
import ai.neargo.shop.promotion.entity.PmtActivityScope;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** Core persistence adapter for pmt_activity_scope. */
public interface PmtActivityScopeMapper extends MemberMarketingTableMapper<PmtActivityScope> {
    @Select("""
            <script>
            <choose>
            <when test="revision != null">
            SELECT ref_no FROM pmt_activity_scope
            WHERE tenant_no=#{tenant} AND owner_type='ENROLLMENT' AND owner_no=#{enrollment}
              AND version_no=#{revision} AND scope_dimension='TARGET' AND scope_kind='GOODS' AND deleted=0
            ORDER BY sort_no, id
            </when>
            <otherwise>
            SELECT goods_no FROM pmt_enrollment_goods
            WHERE tenant_no=#{tenant} AND enrollment_no=#{enrollment} AND deleted=0 ORDER BY id
            </otherwise>
            </choose>
            </script>
            """)
    List<String> enrollmentGoods(@Param("tenant") String tenant, @Param("enrollment") String enrollment,
                                 @Param("revision") String revision);

    /**
     * 商家活动（{@code draft_snapshot} 为空）<b>当前发布版本</b>的范围行（TDD-会员营销库收敛 P6-R2）。
     * 只认 {@code version_no = pmt_activity.current_version_no}，历史版本行留作对账、不参与判断。
     * 参数为 null 表示不按该项过滤；集合参数传空集合的调用方应自己先短路。
     */
    @Select("""
            <script>
            SELECT s.id, s.tenant_no, s.owner_no, a.entity_no, s.scope_dimension, s.scope_kind, s.ref_no,
                   s.rule_snapshot, s.sort_no
            FROM pmt_activity_scope s
            JOIN pmt_activity a ON a.tenant_no = s.tenant_no AND a.activity_no = s.owner_no
                 AND a.current_version_no = s.version_no AND a.deleted = 0 AND a.draft_snapshot IS NULL
            WHERE s.owner_type = 'ACTIVITY' AND s.deleted = 0 AND s.scope_dimension = #{dimension}
            <if test="activityNos != null"> AND s.owner_no IN
              <foreach collection="activityNos" item="x" open="(" separator="," close=")">#{x}</foreach></if>
            <if test="kind != null"> AND s.scope_kind = #{kind}</if>
            <if test="refs != null"> AND s.ref_no IN
              <foreach collection="refs" item="x" open="(" separator="," close=")">#{x}</foreach></if>
            <if test="entityNo != null"> AND a.entity_no = #{entityNo}</if>
            ORDER BY s.owner_no, s.sort_no, s.id
            </script>
            """)
    List<MerchantScopeRow> currentMerchantScopes(@Param("dimension") String dimension,
                                                 @Param("activityNos") Collection<String> activityNos,
                                                 @Param("kind") String kind,
                                                 @Param("refs") Collection<String> refs,
                                                 @Param("entityNo") String entityNo);
}
