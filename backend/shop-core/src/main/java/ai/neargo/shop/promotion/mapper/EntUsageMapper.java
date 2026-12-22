package ai.neargo.shop.promotion.mapper;

import ai.neargo.shop.common.config.MemberMarketingTableMapper;
import ai.neargo.shop.promotion.entity.EntUsage;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 使用记录（会员营销库）。
 *
 * <p>一单用一个活动可能是两行（平台出一份、商家出一份），数次数时按 {@code operation_no} 去重。
 */
public interface EntUsageMapper extends MemberMarketingTableMapper<EntUsage> {

    /** 用掉几次、减了多少；已退回的不算 */
    record Used(String no, int times, long amountMinor) {
        public static final Used NONE = new Used(null, 0, 0L);
    }

    @Select("""
            <script>
            SELECT t.template_no AS no, CAST(SUM(u.units) AS SIGNED) AS times, CAST(SUM(u.amount_minor) AS SIGNED) AS amount_minor
            FROM ent_usage u
            JOIN ent_instance i ON i.tenant_no=u.tenant_no AND i.instance_no=u.instance_no
            JOIN ent_template t ON t.tenant_no=i.tenant_no AND t.version_no=i.template_version_no
            WHERE u.tenant_no=#{tenant} AND u.entity_no IN
            <foreach collection="entities" item="entity" open="(" separator="," close=")">#{entity}</foreach>
            AND u.usage_type='USE' AND u.status='COMMITTED' AND u.deleted=0 AND t.template_no IN
            <foreach collection="nos" item="no" open="(" separator="," close=")">#{no}</foreach> GROUP BY t.template_no
            </script>
            """)
    List<Used> byTemplate(@Param("tenant") String tenant, @Param("entities") List<String> entities, @Param("nos") List<String> nos);

    @Select("""
            <script>
            SELECT g.batch_no AS no, CAST(SUM(u.units) AS SIGNED) AS times, CAST(SUM(u.amount_minor) AS SIGNED) AS amount_minor
            FROM ent_usage u
            JOIN ent_instance i ON i.tenant_no=u.tenant_no AND i.instance_no=u.instance_no
            JOIN ent_grant g ON g.tenant_no=i.tenant_no AND g.grant_no=i.grant_no
            WHERE u.tenant_no=#{tenant} AND u.entity_no=#{entity} AND u.usage_type='USE' AND u.status='COMMITTED'
            AND u.deleted=0 AND g.batch_no IN
            <foreach collection="nos" item="no" open="(" separator="," close=")">#{no}</foreach> GROUP BY g.batch_no
            </script>
            """)
    List<Used> byBatch(@Param("tenant") String tenant, @Param("entity") String entity, @Param("nos") List<String> nos);

    /** 活动这段时间减了多少、多少单；已退回的不算 */
    record Discounted(String currency, long amountMinor, long orders) {}

    @Select("""
            <script>
            SELECT currency, CAST(SUM(amount_minor) AS SIGNED) AS amount_minor, COUNT(DISTINCT operation_no) AS orders
            FROM ent_usage
            WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND promo_type='ACTIVITY' AND usage_type='USE'
            AND status='COMMITTED' AND amount_minor &gt; 0 AND deleted=0
            AND occurred_at &gt;= #{from} AND occurred_at &lt; #{to}
            <if test='activity != null'> AND activity_no=#{activity}</if>
            <if test='stores != null'> AND store_no IN
            <foreach collection='stores' item='store' open='(' separator=',' close=')'>#{store}</foreach></if>
            GROUP BY currency ORDER BY currency
            </script>
            """)
    List<Discounted> activityDiscounts(@Param("tenant") String tenant, @Param("entity") String entity,
            @Param("stores") List<String> stores, @Param("activity") String activity,
            @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** 活动送出的券用掉几次、减了多少；已退回的不算 */
    record CouponUsed(String currency, long amountMinor, long discounts, long units, long uses) {}

    /**
     * 券归哪个活动看发放来源：活动送的券，发放记录的来源号就是活动号。
     * 下单抵扣的那一行没有记门店，按门店查时只有到店核销的算得进来。
     */
    @Select("""
            <script>
            SELECT u.currency, CAST(SUM(u.amount_minor) AS SIGNED) AS amount_minor,
            COUNT(CASE WHEN u.amount_minor &gt; 0 THEN 1 END) AS discounts,
            CAST(SUM(u.units) AS SIGNED) AS units, COUNT(*) AS uses
            FROM ent_usage u
            JOIN ent_instance i ON i.tenant_no=u.tenant_no AND i.instance_no=u.instance_no
            JOIN ent_grant g ON g.tenant_no=i.tenant_no AND g.grant_no=i.grant_no
            WHERE u.tenant_no=#{tenant} AND u.entity_no=#{entity} AND u.promo_type='ENTITLEMENT' AND u.usage_type='USE'
            AND u.status='COMMITTED' AND u.deleted=0 AND g.source_type='ACTIVITY'
            AND u.occurred_at &gt;= #{from} AND u.occurred_at &lt; #{to}
            <if test='activity != null'> AND g.source_no=#{activity}</if>
            <if test='stores != null'> AND u.store_no IN
            <foreach collection='stores' item='store' open='(' separator=',' close=')'>#{store}</foreach></if>
            GROUP BY u.currency ORDER BY u.currency
            </script>
            """)
    List<CouponUsed> activityCoupons(@Param("tenant") String tenant, @Param("entity") String entity,
            @Param("stores") List<String> stores, @Param("activity") String activity,
            @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** 这个活动有几单取消退回了：运营据此知道「已用」里有几份是没成交的 */
    @Select("SELECT COUNT(DISTINCT operation_no) FROM ent_usage WHERE activity_no=#{activity} AND promo_type='ACTIVITY' "
            + "AND usage_type='USE' AND status='REVERTED' AND deleted=0")
    int returnedOrders(@Param("activity") String activity);

    /** 订单没成，这次占用从没成立过：真删，不留账 */
    @Delete("DELETE FROM ent_usage WHERE tenant_no=#{tenant} AND source_order_no=#{order} AND operation_no=#{operation}")
    int discard(@Param("tenant") String tenant, @Param("order") String order, @Param("operation") String operation);
}
