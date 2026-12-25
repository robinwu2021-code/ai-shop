package ai.neargo.shop.member.mapper;

import ai.neargo.shop.common.config.MemberMarketingTableMapper;
import ai.neargo.shop.member.entity.MbrMember;
import ai.neargo.shop.member.entity.MbrMemberSource;
import ai.neargo.shop.member.entity.MbrMemberStore;
import ai.neargo.shop.member.entity.MbrReachLog;
import ai.neargo.shop.member.entity.MbrSetting;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 会员域的 Mapper 集合（嵌套接口，与 {@code UserMappers} / {@code MerchantMappers} 同一写法）。
 *
 * <p>Mapper 只做单表 CRUD 与条件组合 —— 一旦这里出现业务分支，数据域拦截器就会被绕过。
 */
public final class MemberMappers {

    private MemberMappers() {
    }

    public interface MemberMapper extends MemberMarketingTableMapper<MbrMember> {
        @org.apache.ibatis.annotations.Select("""
                SELECT m.person_no FROM mbr_member m
                WHERE m.""" + MemberRows.ENTITY_SQL + """
                 AND m.tenant_no=#{tenant} AND m.entity_no=#{entity} AND m.member_no=#{member}
                AND m.deleted=0 AND m.status='ACTIVE' AND (m.first_store_no=#{store} OR EXISTS (
                    SELECT 1 FROM mbr_store_profile p WHERE p.tenant_no=m.tenant_no AND p.customer_no=m.person_no
                    AND p.store_no=#{store} AND p.deleted=0))
                """)
        String posMemberPerson(@Param("tenant") String tenant, @Param("entity") String entity,
                               @Param("store") String store, @Param("member") String member);

        /** 结账能选的会员：比上面多一种，店员在柜台加的、本人还没有顾客账号的（线索）。拉黑的仍不能选 */
        @org.apache.ibatis.annotations.Select("SELECT m.person_no FROM mbr_member m WHERE m." + MemberRows.ENTITY_SQL + """
                 AND m.tenant_no=#{tenant} AND m.entity_no=#{entity} AND m.member_no=#{member} AND m.deleted=0
                AND m.status IN ('""" + MbrMember.ACTIVE + "','" + MbrMember.LEAD + """
                ') AND (m.first_store_no=#{store} OR EXISTS (
                    SELECT 1 FROM mbr_store_profile p WHERE p.tenant_no=m.tenant_no AND p.customer_no=m.person_no
                    AND p.store_no=#{store} AND p.deleted=0))
                """)
        String checkoutPerson(String tenant, String entity, String store, String member);

        /** 门店离线快照的一行（范围同 {@link #posMemberPerson}：首店是本店或在本店有档案）。 */
        record SnapshotRow(String memberNo, String personNo, String remark, String level, String status,
                           Integer deleted, LocalDateTime updatedAt) {}

        /**
         * 收银机离线快照：按 {@code (updated_at, member_no)} 键集翻页。
         * {@code since} 为空 = 全量，只要在册会员；不为空 = 增量，含已删除 / 停用（端上据此移除）。
         */
        @Select("""
                <script>
                SELECT m.member_no, m.person_no, m.remark, m.level, m.status, m.deleted, m.updated_at FROM mbr_member m
                WHERE m.""" + MemberRows.ENTITY_SQL + """
                 AND m.tenant_no=#{tenant} AND m.entity_no=#{entity} AND (m.first_store_no=#{store} OR EXISTS (
                    SELECT 1 FROM mbr_store_profile p WHERE p.tenant_no=m.tenant_no AND p.customer_no=m.person_no
                    AND p.store_no=#{store} AND p.deleted=0))
                <if test="since == null"> AND m.deleted=0 AND m.status='ACTIVE'</if>
                <if test="since != null"> AND m.updated_at &gt;= #{since}</if>
                <if test="afterAt != null"> AND (m.updated_at &gt; #{afterAt} OR (m.updated_at = #{afterAt} AND m.member_no &gt; #{afterKey}))</if>
                ORDER BY m.updated_at, m.member_no LIMIT #{limit}
                </script>
                """)
        java.util.List<SnapshotRow> snapshot(@Param("tenant") String tenant, @Param("entity") String entity,
                                             @Param("store") String store, @Param("since") LocalDateTime since,
                                             @Param("afterAt") LocalDateTime afterAt, @Param("afterKey") String afterKey,
                                             @Param("limit") int limit);

    }

    /** 门店维度。**单店主体没有行** —— 读不到就回落主表 */
    public interface MemberStoreMapper extends MemberMarketingTableMapper<MbrMemberStore> {
    }

    /** 来源明细。每一次来源一行，不覆盖 */
    public interface MemberSourceMapper extends MemberMarketingTableMapper<MbrMemberSource> {
    }

    public interface SettingMapper extends MemberMarketingTableMapper<MbrSetting> {
    }

    /** 标签字典。改名只动这里一行 */
    public interface TagMapper extends MemberMarketingTableMapper<ai.neargo.shop.member.entity.MbrTag> {
    }

    /** 标签关系。合并时整批改指目标（唯一键会挡住重复） */
    public interface MemberTagMapper extends MemberMarketingTableMapper<ai.neargo.shop.member.entity.MbrMemberTag> {

        /**
         * <b>物理删一个人身上的一个标签。</b>唯一键 {@code uk_mbr_member_tag(tenant_no, member_no, tag_no)}
         * 不含 {@code deleted}：逻辑删之后旧行仍占着那个组合，<b>去掉再打回去就撞键</b> ——
         * 活动商品表与受众表是同一个坑（见 {@code PromotionMappers}）。关系行是派生数据，
         * 谁打的、何时打的只对「现在有没有」有意义，没有独立的历史价值。
         */
        @org.apache.ibatis.annotations.Delete(
                "DELETE FROM mbr_member_tag WHERE member_no = #{memberNo} AND tag_no = #{tagNo}")
        int hardDelete(@org.apache.ibatis.annotations.Param("memberNo") String memberNo,
                       @org.apache.ibatis.annotations.Param("tagNo") String tagNo);

        /** 物理删一行（合并时两个标签都有的人删掉源那一条）。理由同上 */
        @org.apache.ibatis.annotations.Delete("DELETE FROM mbr_member_tag WHERE id = #{id}")
        int hardDeleteById(@org.apache.ibatis.annotations.Param("id") Long id);
    }

    /** 人群：一组条件。发券、活动受众、触达都引用它 */
    public interface SegmentMapper extends MemberMarketingTableMapper<ai.neargo.shop.member.entity.MbrSegment> {

        /** 按版本读，含已删除的人群：冻结引用不能因为商家删了人群就失效 */
        @Select("SELECT * FROM mbr_segment WHERE entity_no=#{entityNo} AND segment_no=#{segmentNo} "
                + "AND version_no=#{versionNo}")
        ai.neargo.shop.member.entity.MbrSegment findVersion(@Param("entityNo") String entityNo,
                @Param("segmentNo") String segmentNo, @Param("versionNo") int versionNo);

        /** 退为历史版本。MyBatis-Plus 的 updateById 不会把字段置空，所以单独一条 */
        @org.apache.ibatis.annotations.Update("UPDATE mbr_segment SET is_current=NULL WHERE id=#{id}")
        int retire(@Param("id") Long id);
    }

    /** 触达记录。频次闸与效果回看都读它 */
    public interface ReachLogMapper
            extends MemberMarketingTableMapper<ai.neargo.shop.member.entity.MbrReachLog> {

        /** 一批任务的效果：进店人数、下单人数、成交额（分）。只数真正发出去的行 */
        @org.apache.ibatis.annotations.Select("<script>SELECT task_no AS \"taskNo\", COUNT(opened_at) AS \"opened\", "
                + "COUNT(ordered_at) AS \"ordered\", COALESCE(SUM(ordered_amount),0) AS \"amount\" "
                + "FROM mbr_reach_log WHERE outcome='SENT' AND deleted=0 AND task_no IN "
                + "<foreach collection='taskNos' item='n' open='(' separator=',' close=')'>#{n}</foreach> "
                + "GROUP BY task_no</script>")
        java.util.List<java.util.Map<String, Object>> taskStats(
                @org.apache.ibatis.annotations.Param("taskNos") java.util.List<String> taskNos);

        /**
         * 「没来的」：发出去了，没点开，到统计截止也没在这家商家买过。人数和名单都用这一段，两边才对得上。
         * 没点推送、直接来店里买的也算来了；那一单后来整单退掉的，等于没买（冲减行记的是原单的付款时间）。
         */
        String ABSENT_SQL = " FROM mbr_reach_log r JOIN mbr_reach_task t ON t.task_no=r.task_no AND t.deleted=0 "
                + "WHERE r.deleted=0 AND r.outcome='" + MbrReachLog.SENT + "' "
                + "AND r.opened_at IS NULL AND r.ordered_at IS NULL "
                + "AND (SELECT COALESCE(SUM(CASE s.source_type WHEN '"
                + MbrMember.SOURCE_ORDER + "' THEN 1 ELSE -1 END),0) "
                + "FROM mbr_member_source s WHERE s.member_no=r.member_no AND s.entity_no=r.entity_no AND s.deleted=0 "
                + "AND s.source_type IN ('" + MbrMember.SOURCE_ORDER + "','"
                + MbrMemberSource.ORDER_VOID + "') "
                + "AND s.occurred_at BETWEEN r.sent_at AND t.stats_until) <= 0 ";

        /** 每一批没来的人数；一个都没有的批次不在结果里 */
        @Select("<script>SELECT r.task_no AS \"taskNo\", COUNT(*) AS \"absent\""
                + "<![CDATA[" + ABSENT_SQL + "]]> AND r.task_no IN "
                + "<foreach collection='taskNos' item='n' open='(' separator=',' close=')'>#{n}</foreach> "
                + "GROUP BY r.task_no</script>")
        List<Map<String, Object>> absentCounts(
                @Param("taskNos") List<String> taskNos);

        /** 这一批没来的会员号 */
        @Select("SELECT DISTINCT r.member_no" + ABSENT_SQL
                + "AND r.entity_no=#{entityNo} AND r.task_no=#{taskNo}")
        List<String> absentMembers(@Param("entityNo") String entityNo,
                @Param("taskNo") String taskNo);
    }

    /** 触达批次头。进店 / 下单数不落在头上，按发送记录现算 */
    public interface ReachTaskMapper
            extends MemberMarketingTableMapper<ai.neargo.shop.member.entity.MbrReachTask> {
    }

}
