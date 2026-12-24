package ai.neargo.shop.member.mapper;

import ai.neargo.shop.common.config.MemberMarketingTableMapper;
import ai.neargo.shop.member.entity.MbrLevelRule;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 会员等级规则，以及按规则给会员定级。 */
public interface MemberGradeMapper extends MemberMarketingTableMapper<MbrLevelRule> {

    /** 一级的门槛，{@code min} 是单数或消费额（分） */
    record Step(String code, long min) {
    }

    String ACTIVE_RULE = """
            SELECT * FROM mbr_level_rule
            WHERE tenant_no = #{tenantNo} AND entity_no = #{entityNo}
              AND scope_type = 'ENTITY' AND scope_no = #{entityNo} AND status = 'ACTIVE'
              AND effective_from <= #{now} AND (effective_to IS NULL OR effective_to > #{now})
            """;

    String GRADE = "CASE <foreach collection='steps' item='s'>WHEN "
            + "<choose><when test='bySpend'>total_spent_amount</when><otherwise>order_count</otherwise></choose>"
            + " >= #{s.min} THEN #{s.code} </foreach> ELSE NULL END";

    @Select(ACTIVE_RULE)
    MbrLevelRule active(@Param("tenantNo") String tenantNo, @Param("entityNo") String entityNo,
                        @Param("now") LocalDateTime now);

    /**
     * 锁住最新一份还没结束的规则，发布和停用都先走这里。
     *
     * <p>不能像上面那样要求「已经生效」：等锁的人拿的是自己开始时的时刻，比别人刚发布的那份还早几毫秒，
     * 按时刻找会看不见它，于是两份规则同时生效。
     */
    @Select("""
            SELECT * FROM mbr_level_rule
            WHERE tenant_no = #{tenantNo} AND entity_no = #{entityNo}
              AND scope_type = 'ENTITY' AND scope_no = #{entityNo} AND status = 'ACTIVE'
              AND (effective_to IS NULL OR effective_to > #{now})
            ORDER BY id DESC LIMIT 1 FOR UPDATE
            """)
    MbrLevelRule lockCurrent(@Param("tenantNo") String tenantNo, @Param("entityNo") String entityNo,
                            @Param("now") LocalDateTime now);

    /**
     * 一条语句给会员定级，只写变了的行。{@code steps} 从高到低；没到最低一级的等级为空。
     * 不动乐观锁版本号：会员的常规更新不写这两列，撞不上。
     *
     * @param memberNo 空 = 主体下全部会员
     */
    @Update("<script>UPDATE mbr_member SET grade_code = " + GRADE + ", level_rule_version_no = #{versionNo} WHERE "
            + MemberRows.ENTITY_SQL + " AND tenant_no = #{tenantNo} AND entity_no = #{entityNo} AND deleted = 0"
            + "<if test='memberNo != null'> AND member_no = #{memberNo}</if>"
            + " AND (COALESCE(level_rule_version_no, '') != #{versionNo} OR COALESCE(grade_code, '') != COALESCE("
            + GRADE + ", ''))</script>")
    int regrade(@Param("tenantNo") String tenantNo, @Param("entityNo") String entityNo,
                @Param("memberNo") String memberNo, @Param("versionNo") String versionNo,
                @Param("bySpend") boolean bySpend, @Param("steps") List<Step> steps);

    /** 停用规则后清掉全部会员的等级 */
    @Update("UPDATE mbr_member SET grade_code = NULL, level_rule_version_no = NULL WHERE "
            + MemberRows.ENTITY_SQL + " AND tenant_no = #{tenantNo} AND entity_no = #{entityNo}"
            + " AND level_rule_version_no IS NOT NULL")
    int clear(@Param("tenantNo") String tenantNo, @Param("entityNo") String entityNo);
}
