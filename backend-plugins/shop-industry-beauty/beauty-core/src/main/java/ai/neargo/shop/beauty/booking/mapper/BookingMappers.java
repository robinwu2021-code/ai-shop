package ai.neargo.shop.beauty.booking.mapper;

import ai.neargo.shop.beauty.booking.entity.RsvBooking;
import ai.neargo.shop.beauty.booking.entity.RsvBookingSegment;
import ai.neargo.shop.beauty.booking.entity.RsvBookingUnit;
import ai.neargo.shop.beauty.booking.entity.RsvPersonnelSkill;
import ai.neargo.shop.beauty.booking.entity.RsvResource;
import ai.neargo.shop.beauty.booking.entity.RsvResourceBucket;
import ai.neargo.shop.beauty.booking.entity.RsvScheduleRule;
import ai.neargo.shop.common.config.IndustryTableMapper;
import ai.neargo.shop.common.config.ModuleDataSources;
import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.MapKey;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 美业预约引擎在行业库 {@code rsv_*} 上的读写（SQL 照搬平台 {@code RsvCreateOrConfirm}/{@code RsvHoldRelease}/
 * {@code RsvResourceCapacityRead}，去掉库名前缀）。
 *
 * <p>范围由引擎显式带上（租户、主体、门店），不走数据权限拦截器。读一律刷一级缓存：同一事务里锁后重读必须看到最新行。
 */
public final class BookingMappers {
    private static final int SPAN_BATCH = 256;

    private BookingMappers() {
    }

    /** 只在本次行业库快照内复用，避免按占用单元重复装载同一预约、资源或项目。 */
    private static <T, V> Map<String, V> index(List<T> rows, Function<T, String> key,
            Function<List<String>, Map<String, V>> load) {
        var numbers = rows.stream().map(key).filter(Objects::nonNull).distinct().toList();
        var result = new HashMap<String, V>();
        for (int start = 0; start < numbers.size(); start += SPAN_BATCH) {
            result.putAll(load.apply(numbers.subList(start, Math.min(start + SPAN_BATCH, numbers.size()))));
        }
        return result;
    }

    @InterceptorIgnore(dataPermission = "true")
    public interface ResourceMapper extends IndustryTableMapper<RsvResource> {
        /** 按编号取在用资源；主体、门店、任职条件由 RsvPlatformJoin 补。 */
        @Select("""
                <script>
                SELECT * FROM rsv_resource
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND deleted=0 AND status='${@ai.neargo.shop.beauty.booking.entity.RsvResource@ACTIVE}'
                AND resource_type IN ('STAFF','ROOM','SEAT','DEVICE')
                AND resource_no IN
                <foreach collection="resourceNos" item="resource" open="(" separator="," close=")">#{resource}</foreach>
                ORDER BY resource_no LIMIT 201
                </script>
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<RsvResource> selectActiveByNos(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("resourceNos") Collection<String> resourceNos);

        /** 主体的全部 STAFF 与本店实体资源；STAFF 由 RsvPlatformJoin 按任职筛。 */
        @Select("""
                SELECT * FROM rsv_resource
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND deleted=0 AND status='${@ai.neargo.shop.beauty.booking.entity.RsvResource@ACTIVE}'
                  AND (resource_type='STAFF' OR (resource_type IN ('ROOM','SEAT','DEVICE') AND store_no=#{store}))
                ORDER BY resource_no LIMIT 5001
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<RsvResource> selectCandidateRows(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("store") String store);

        /** 本店约得到的资源：主体的技师，加上本店的房间、座位、设备；停用的也算，它们身上可能还有预约。 */
        @Select("""
                SELECT * FROM rsv_resource
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND deleted=0
                  AND (resource_type='${@ai.neargo.shop.beauty.booking.BeautyBooking$Type@STAFF}' OR store_no=#{store})
                ORDER BY resource_no
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<RsvResource> selectAllOfStore(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("store") String store);

        /** 从 {@code from} 起在本店占过时段的技师的人员号，含现在停用的；放掉的占用也算，单据上还看得到。 */
        @Select("""
                SELECT DISTINCT r.personnel_no FROM rsv_resource r
                JOIN rsv_booking_unit u ON u.tenant_no=r.tenant_no AND u.entity_no=r.entity_no
                  AND u.resource_no=r.resource_no AND u.deleted=0
                WHERE r.tenant_no=#{tenant} AND r.entity_no=#{entity} AND r.deleted=0
                  AND r.resource_type='${@ai.neargo.shop.beauty.booking.BeautyBooking$Type@STAFF}'
                  AND u.store_no=#{store} AND u.start_at>=#{from}
                """)
        List<String> selectBookedPersonnel(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("store") String store, @Param("from") java.time.LocalDateTime from);

        /** 资源根锁：调用方按编号排序逐个调用；在用与否由引擎判断（新占用要 ACTIVE 且无未结束占用）。 */
        @Select("""
                SELECT * FROM rsv_resource
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND resource_no=#{resource} AND deleted=0
                  AND (resource_type='STAFF' OR store_no=#{store})
                FOR UPDATE
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<RsvResource> lockScoped(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("store") String store, @Param("resource") String resource);
    }

    @InterceptorIgnore(dataPermission = "true")
    public interface ScheduleRuleMapper extends IndustryTableMapper<RsvScheduleRule> {
        /** 在用周规则连同在用资源（平台用读路由把 mch_schedule_rule 换成同样条件的子查询）。 */
        @Select("""
                <script>
                SELECT w.rule_no, r.resource_no, w.store_no AS rule_store_no, r.resource_type,
                r.store_no AS resource_store_no, r.personnel_no, w.timezone, w.weekday_mask, w.start_minute,
                w.end_minute, w.end_day_offset, w.valid_from, w.valid_to
                FROM rsv_schedule_rule w
                JOIN rsv_resource r ON r.tenant_no=w.tenant_no AND r.entity_no=w.entity_no
                AND r.resource_no=w.resource_no
                WHERE w.tenant_no=#{tenant} AND w.entity_no=#{entity} AND w.deleted=0 AND w.status='${@ai.neargo.shop.beauty.booking.entity.RsvScheduleRule@ACTIVE}'
                AND w.local_date IS NULL AND w.weekday_mask IS NOT NULL
                AND r.deleted=0 AND r.status='${@ai.neargo.shop.beauty.booking.entity.RsvResource@ACTIVE}' AND r.resource_type IN ('STAFF','ROOM','SEAT','DEVICE')
                AND w.valid_from &lt;= #{lastAnchor} AND (w.valid_to IS NULL OR w.valid_to>=#{firstAnchor})
                AND r.resource_no IN
                <foreach collection="resourceNos" item="resource" open="(" separator="," close=")">#{resource}</foreach>
                ORDER BY r.resource_no, w.rule_no LIMIT 2001
                </script>
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<ScheduleRuleResourceRow> selectWindowRuleRows(@Param("tenant") String tenant,
                @Param("entity") String entity, @Param("resourceNos") Collection<String> resourceNos,
                @Param("firstAnchor") LocalDate firstAnchor, @Param("lastAnchor") LocalDate lastAnchor);

        /** 本店在用的请假（有资源号）与停约（资源号为空），首末日与给定的日期相交。 */
        @Select("""
                SELECT * FROM rsv_schedule_rule
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND store_no=#{store} AND deleted=0
                AND status='${@ai.neargo.shop.beauty.booking.entity.RsvScheduleRule@ACTIVE}'
                AND rule_type IN ('${@ai.neargo.shop.beauty.booking.entity.RsvScheduleRule@LEAVE}',
                  '${@ai.neargo.shop.beauty.booking.entity.RsvScheduleRule@CLOSED}')
                AND valid_to>=#{first} AND valid_from<=#{last}
                ORDER BY valid_from, id
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<RsvScheduleRule> selectExceptions(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("store") String store, @Param("first") LocalDate first, @Param("last") LocalDate last);
    }

    @InterceptorIgnore(dataPermission = "true")
    public interface PersonnelSkillMapper extends IndustryTableMapper<RsvPersonnelSkill> {
        @Select("""
                SELECT COUNT(*) FROM rsv_personnel_skill
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND personnel_no=#{personnel}
                  AND status='${@ai.neargo.shop.beauty.booking.entity.RsvPersonnelSkill@VERIFIED}' AND deleted=0 AND (store_no IS NULL OR store_no=#{store})
                  AND goods_no=#{goods} AND (sku_no IS NULL OR sku_no=#{sku})
                  AND valid_from<=#{from} AND (valid_to IS NULL OR valid_to>=#{until})
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        int countVerified(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("store") String store, @Param("personnel") String personnel, @Param("goods") String goods,
                @Param("sku") String sku, @Param("from") LocalDateTime from, @Param("until") LocalDateTime until);

        /** 这些人员在本店（或主体级）已核验、{@code at} 时还没失效的技能；匹配再按具体时段筛。 */
        @Select("""
                <script>
                SELECT * FROM rsv_personnel_skill
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND status='${@ai.neargo.shop.beauty.booking.entity.RsvPersonnelSkill@VERIFIED}' AND deleted=0
                  AND (store_no IS NULL OR store_no=#{store}) AND (valid_to IS NULL OR valid_to>#{at})
                  AND personnel_no IN
                <foreach collection="personnelNos" item="personnel" open="(" separator="," close=")">#{personnel}</foreach>
                ORDER BY personnel_no, skill_no LIMIT 2001
                </script>
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<RsvPersonnelSkill> selectEffective(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("store") String store, @Param("personnelNos") Collection<String> personnelNos,
                @Param("at") LocalDateTime at);
    }

    @InterceptorIgnore(dataPermission = "true")
    public interface BucketMapper extends IndustryTableMapper<RsvResourceBucket> {
        @Select("""
                <script>
                SELECT * FROM rsv_resource_bucket WHERE tenant_no=#{tenant} AND entity_no=#{entity}
                   AND resource_no IN
                   <foreach collection="resources" item="resource" open="(" separator="," close=")">#{resource}</foreach>
                   AND deleted=0 AND start_at &lt; #{end} AND end_at &gt; #{start}
                LIMIT 10001
                </script>
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<RsvResourceBucket> selectWindow(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("resources") Collection<String> resources, @Param("start") LocalDateTime start,
                @Param("end") LocalDateTime end);

        @Select("""
                SELECT * FROM rsv_resource_bucket WHERE tenant_no=#{tenant} AND entity_no=#{entity}
                    AND resource_no=#{resource} AND start_at=#{from} AND deleted=0
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<RsvResourceBucket> selectSlot(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("resource") String resource, @Param("from") LocalDateTime from);

        @Insert("""
                INSERT INTO rsv_resource_bucket (tenant_no,entity_no,store_no,resource_no,bucket_no,start_at,end_at,
                    capacity,status,unit)
                VALUES (#{b.tenantNo},#{b.entityNo},#{b.storeNo},#{b.resourceNo},#{b.bucketNo},#{b.startAt},#{b.endAt},
                    #{b.capacity},'${@ai.neargo.shop.beauty.booking.entity.RsvResourceBucket@OPEN}','SLOT')
                """)
        int insertBucket(@Param("b") RsvResourceBucket bucket);

        /**
         * 新占用计入桶。容量已在资源根锁后核过；这里再以「计数 + 本次 ≤ 容量」做条件更新，
         * 调用方事务若在加锁前做过一致性读而读到旧快照，更新落空即失败，不会超卖。
         */
        @Update("""
                UPDATE rsv_resource_bucket SET held_qty=held_qty+#{quantity},version=version+1
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND resource_no=#{resource} AND bucket_no=#{bucket}
                  AND status='${@ai.neargo.shop.beauty.booking.entity.RsvResourceBucket@OPEN}' AND deleted=0 AND held_qty+confirmed_qty+#{quantity}<=capacity
                """)
        int addHeld(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("resource") String resource, @Param("bucket") String bucket, @Param("quantity") int quantity);

        @Update("""
                UPDATE rsv_resource_bucket SET confirmed_qty=confirmed_qty+#{quantity},version=version+1
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND resource_no=#{resource} AND bucket_no=#{bucket}
                  AND status='${@ai.neargo.shop.beauty.booking.entity.RsvResourceBucket@OPEN}' AND deleted=0 AND held_qty+confirmed_qty+#{quantity}<=capacity
                """)
        int addConfirmed(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("resource") String resource, @Param("bucket") String bucket, @Param("quantity") int quantity);

        @Update("""
                UPDATE rsv_resource_bucket SET held_qty=held_qty-#{quantity},
                    confirmed_qty=confirmed_qty+#{quantity},version=version+1
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND resource_no=#{resource} AND bucket_no=#{bucket}
                  AND held_qty>=#{quantity} AND status='${@ai.neargo.shop.beauty.booking.entity.RsvResourceBucket@OPEN}' AND deleted=0
                """)
        int heldToConfirmed(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("resource") String resource, @Param("bucket") String bucket, @Param("quantity") int quantity);

        @Update("""
                UPDATE rsv_resource_bucket SET confirmed_qty=confirmed_qty-#{quantity},version=version+1
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND resource_no=#{resource} AND start_at=#{from}
                  AND confirmed_qty>=#{quantity} AND status='${@ai.neargo.shop.beauty.booking.entity.RsvResourceBucket@OPEN}' AND deleted=0
                """)
        int consumeConfirmed(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("resource") String resource, @Param("from") LocalDateTime from,
                @Param("quantity") int quantity);

        /** {@code since} 之后各格已约份数（预留与确认）的最大值；没有为 0。 */
        @Select("""
                SELECT COALESCE(MAX(held_qty+confirmed_qty),0) FROM rsv_resource_bucket
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND resource_no=#{resource} AND end_at>#{since}
                  AND deleted=0
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        int peakReserved(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("resource") String resource, @Param("since") LocalDateTime since);

        /** 资源改容量时，{@code since} 之后已建的格子一起改：引擎要求两者相等。 */
        @Update("""
                UPDATE rsv_resource_bucket SET capacity=#{capacity},version=version+1
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND resource_no=#{resource} AND end_at>#{since}
                  AND deleted=0
                """)
        int resize(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("resource") String resource, @Param("capacity") int capacity,
                @Param("since") LocalDateTime since);

        /** 释放：计数必须等于桶内同状态未释放单元的合计才扣（平台同款自证）；使用中的占用里没开始的项目仍是确认单元。 */
        @Update("""
                <script>
                UPDATE rsv_resource_bucket b SET
                <choose><when test="held">b.held_qty=b.held_qty-#{quantity}</when>
                <otherwise>b.confirmed_qty=b.confirmed_qty-#{quantity}</otherwise></choose>,b.version=b.version+1
                WHERE b.tenant_no=#{tenant} AND b.entity_no=#{entity} AND b.resource_no=#{resource}
                  AND b.bucket_no=#{bucket} AND b.deleted=0
                  AND <choose><when test="held">b.held_qty</when><otherwise>b.confirmed_qty</otherwise></choose>&gt;=#{quantity}
                  AND <choose><when test="held">b.held_qty</when><otherwise>b.confirmed_qty</otherwise></choose>=(
                     SELECT COALESCE(SUM(u.qty),0) FROM rsv_booking_unit u
                     JOIN rsv_booking h ON h.tenant_no=u.tenant_no AND h.entity_no=u.entity_no
                       AND h.store_no=u.store_no AND h.hold_no=u.hold_no AND h.deleted=0
                     WHERE u.tenant_no=b.tenant_no AND u.entity_no=b.entity_no AND u.resource_no=b.resource_no
                       AND u.bucket_no=b.bucket_no AND u.deleted=0 AND u.status=#{status}
                       AND (h.status=#{status} OR u.status='${@ai.neargo.shop.beauty.booking.entity.RsvBookingUnit@CONFIRMED}' AND h.status='${@ai.neargo.shop.beauty.booking.entity.RsvBooking@IN_USE}')
                       AND u.released_at IS NULL AND u.consumed_at IS NULL AND u.qty&gt;0)
                </script>
                """)
        int release(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("resource") String resource, @Param("bucket") String bucket, @Param("quantity") long quantity,
                @Param("held") boolean held, @Param("status") String status);
    }

    @InterceptorIgnore(dataPermission = "true")
    public interface BookingMapper extends IndustryTableMapper<RsvBooking> {
        @Select("""
                SELECT * FROM rsv_booking
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND store_no=#{store} AND hold_no=#{hold}
                  AND deleted=0
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        RsvBooking selectHold(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("store") String store, @Param("hold") String hold);

        /** 按来源与占用号锁占用行；状态与版本由引擎核对。 */
        @Select("""
                SELECT * FROM rsv_booking
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND store_no=#{store} AND source_type=#{sourceType}
                  AND source_no=#{sourceNo} AND hold_no=#{hold} AND deleted=0
                FOR UPDATE
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<RsvBooking> lockSourceHold(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("store") String store, @Param("sourceType") String sourceType,
                @Param("sourceNo") String sourceNo, @Param("hold") String hold);

        @Select("""
                SELECT hold_no FROM rsv_booking WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND store_no=#{store}
                  AND source_type=#{sourceType} AND current_key=#{sourceNo} AND deleted=0
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<String> selectCurrentHoldNos(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("store") String store, @Param("sourceType") String sourceType,
                @Param("sourceNo") String sourceNo);

        /** 改约试算记回自己的量：只认当前、已确认、未开始、版本相符的占用。 */
        @Select("""
                SELECT hold_no FROM rsv_booking
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND store_no=#{store} AND hold_no=#{hold}
                  AND version=#{version} AND is_current=1 AND status='${@ai.neargo.shop.beauty.booking.entity.RsvBooking@CONFIRMED}' AND execution_started_at IS NULL
                  AND deleted=0
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<String> selectCreditable(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("store") String store, @Param("hold") String hold, @Param("version") long version);

        @Insert("""
                INSERT INTO rsv_booking (tenant_no,entity_no,store_no,source_type,source_no,hold_no,
                    is_current,status,version,expires_at,expiration_policy,replaces_hold_no,deleted)
                VALUES (#{h.tenantNo},#{h.entityNo},#{h.storeNo},#{h.sourceType},#{h.sourceNo},#{h.holdNo},1,
                    #{h.status},1,#{h.expiresAt},'${@ai.neargo.shop.beauty.booking.entity.RsvBooking@SOURCE_COORDINATED}',#{h.replacesHoldNo},0)
                """)
        int insertHold(@Param("h") RsvBooking hold);

        @Update("""
                UPDATE rsv_booking SET status='${@ai.neargo.shop.beauty.booking.entity.RsvBooking@CONFIRMED}',version=#{version}+1
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND store_no=#{store} AND hold_no=#{hold}
                   AND source_type=#{sourceType} AND source_no=#{sourceNo} AND is_current=1 AND status='${@ai.neargo.shop.beauty.booking.entity.RsvBooking@HELD}'
                   AND version=#{version} AND deleted=0
                """)
        int confirm(@Param("tenant") String tenant, @Param("entity") String entity, @Param("store") String store,
                @Param("sourceType") String sourceType, @Param("sourceNo") String sourceNo,
                @Param("hold") String hold, @Param("version") long version);

        @Update("""
                UPDATE rsv_booking SET status='${@ai.neargo.shop.beauty.booking.entity.RsvBooking@IN_USE}',version=#{version}+1,execution_started_at=#{at}
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND store_no=#{store} AND hold_no=#{hold}
                  AND status='${@ai.neargo.shop.beauty.booking.entity.RsvBooking@CONFIRMED}' AND version=#{version} AND is_current=1 AND deleted=0
                  AND execution_started_at IS NULL
                """)
        int start(@Param("tenant") String tenant, @Param("entity") String entity, @Param("store") String store,
                @Param("hold") String hold, @Param("version") long version, @Param("at") LocalDateTime at);

        @Update("""
                UPDATE rsv_booking SET status='${@ai.neargo.shop.beauty.booking.entity.RsvBooking@FINISHED}',version=#{version}+1,is_current=0,ended_at=#{at}
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND store_no=#{store} AND hold_no=#{hold}
                  AND status='${@ai.neargo.shop.beauty.booking.entity.RsvBooking@IN_USE}' AND version=#{version} AND is_current=1 AND deleted=0 AND ended_at IS NULL
                """)
        int end(@Param("tenant") String tenant, @Param("entity") String entity, @Param("store") String store,
                @Param("hold") String hold, @Param("version") long version, @Param("at") LocalDateTime at);

        /** 释放/过期：占用退出当前，记终止原因；改约时记后继占用号。 */
        @Update("""
                UPDATE rsv_booking SET status=#{nextStatus},is_current=0,version=#{version}+1,
                    termination_reason=#{reason},terminated_at=#{at},replaced_by_hold_no=#{successor}
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND store_no=#{store} AND source_type=#{sourceType}
                    AND source_no=#{sourceNo} AND hold_no=#{hold} AND status=#{status}
                    AND is_current=1 AND execution_started_at IS NULL AND version=#{version} AND deleted=0
                """)
        int terminate(@Param("tenant") String tenant, @Param("entity") String entity, @Param("store") String store,
                @Param("sourceType") String sourceType, @Param("sourceNo") String sourceNo,
                @Param("hold") String hold, @Param("status") String status, @Param("version") long version,
                @Param("nextStatus") String nextStatus, @Param("reason") String reason,
                @Param("at") LocalDateTime at, @Param("successor") String successor);
    }

    @InterceptorIgnore(dataPermission = "true")
    public interface UnitMapper extends IndustryTableMapper<RsvBookingUnit> {
        @Select("""
                <script>
                SELECT u.resource_no,u.bucket_no,u.start_at,u.end_at,u.status,u.qty,u.hold_no,
                       u.released_at,u.consumed_at,h.status AS booking_status
                FROM rsv_booking_unit u LEFT JOIN rsv_booking h
                  ON h.tenant_no=u.tenant_no AND h.entity_no=u.entity_no AND h.hold_no=u.hold_no
                  AND h.store_no=u.store_no AND h.deleted=0
                WHERE u.tenant_no=#{tenant} AND u.entity_no=#{entity} AND u.resource_no IN
                  <foreach collection="resources" item="resource" open="(" separator="," close=")">#{resource}</foreach>
                  AND u.deleted=0 AND u.start_at &lt; #{end} AND u.end_at &gt; #{start}
                LIMIT 10001
                </script>
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<UnitUsageRow> selectUsage(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("resources") Collection<String> resources, @Param("start") LocalDateTime start,
                @Param("end") LocalDateTime end);

        @Select("""
                SELECT * FROM rsv_booking_unit
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND store_no=#{store} AND hold_no=#{hold} AND deleted=0
                LIMIT 10001
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<RsvBookingUnit> selectByHold(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("store") String store, @Param("hold") String hold);

        /** 本店未完成的预约在这个资源上占着的格子（开始时刻，升序去重）。 */
        @Select("""
                SELECT DISTINCT start_at FROM rsv_booking_unit
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND store_no=#{store} AND resource_no=#{resource}
                  AND status IN ('${@ai.neargo.shop.beauty.booking.entity.RsvBookingUnit@HELD}','${@ai.neargo.shop.beauty.booking.entity.RsvBookingUnit@CONFIRMED}') AND end_at>#{since} AND deleted=0
                ORDER BY start_at
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<LocalDateTime> liveSlots(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("store") String store, @Param("resource") String resource,
                @Param("since") LocalDateTime since);

        /**
         * 还没开工的各项服务在本店占着的各段：一项服务要的一个资源一行，已用掉、已放掉的不算。
         * 服务中的预约也看：前一项开了工，后一项可能还没开。
         *
         * <p>从占用单元出发、按资源与时段走索引，只读到这一段里的单元。预约单没有占用号索引，经占用行拿到预约号再取。
         * 单元都是五分钟一格，所以开始时刻早于 {@code from} 五分钟以上的不用看。
         */
        @Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER,
                readOnly = true, isolation = Isolation.REPEATABLE_READ)
        default List<HeldSpanRow> selectHeldSpans(String tenant, String entity, String store,
                Collection<String> resources, LocalDateTime from, LocalDateTime to) {
            var units = heldUnits(tenant, entity, store, resources, from, to);
            var appointments = index(units, HeldUnit::appointmentNo,
                    ids -> heldAppointments(tenant, entity, store, ids));
            var staff = index(units, HeldUnit::resourceNo, ids -> heldResources(tenant, entity, ids));
            var spans = new ArrayList<HeldSpanRow>(units.size());
            for (var u : units) {
                var a = appointments.get(u.appointmentNo());
                var r = staff.get(u.resourceNo());
                if (a != null && r != null && u.holdNo().equals(a.holdNo())) {
                    spans.add(new HeldSpanRow(a.appointmentNo(), a.workOrderNo(), a.status(), a.startAt(), a.endAt(),
                            r.resourceNo(), r.personnelNo(), u.startAt(), u.endAt(), u.skuNo(), u.qty()));
                }
            }
            return spans;
        }

        /** 按来源行、资源和项目聚合；项目不存在也保留占用。 */
        record HeldUnit(String appointmentNo, String holdNo, String resourceNo, LocalDateTime startAt,
                LocalDateTime endAt, String skuNo, int qty) {}

        @Select("""
                <script>
                SELECT b.source_no AS appointment_no, b.hold_no, u.resource_no, MIN(u.start_at) AS start_at,
                       MAX(u.end_at) AS end_at, i.sku_no, MAX(u.qty) AS qty
                FROM rsv_booking_unit u
                JOIN rsv_booking b ON b.tenant_no=u.tenant_no AND b.entity_no=u.entity_no AND b.hold_no=u.hold_no
                  AND b.source_type='${@ai.neargo.shop.beauty.booking.BeautyBooking@SOURCE_APPOINTMENT}'
                LEFT JOIN bty_appointment_item i ON i.tenant_no=u.tenant_no AND i.entity_no=u.entity_no
                  AND i.appointment_item_no=SUBSTRING_INDEX(u.source_line_ref,':',1) AND i.deleted=0
                WHERE u.tenant_no=#{tenant} AND u.entity_no=#{entity} AND u.store_no=#{store} AND u.deleted=0
                  AND u.resource_no IN
                  <foreach collection="resources" item="resource" open="(" separator="," close=")">#{resource}</foreach>
                  AND u.start_at &gt; #{from} - INTERVAL 5 MINUTE AND u.start_at &lt; #{to} AND u.end_at &gt; #{from}
                  AND u.released_at IS NULL AND u.consumed_at IS NULL
                GROUP BY b.id, u.source_line_ref, u.resource_no, i.id
                </script>
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<HeldUnit> heldUnits(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("store") String store, @Param("resources") Collection<String> resources,
                @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

        record HeldAppointment(String appointmentNo, String holdNo, String workOrderNo, String status,
                LocalDateTime startAt, LocalDateTime endAt) {}

        @Select("""
                <script>
                SELECT appointment_no, hold_no, work_order_no, status, start_at, end_at FROM bty_appointment
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND store_no=#{store} AND deleted=0
                  AND status IN ('${@ai.neargo.shop.beauty.entity.BtyAppointment@CONFIRMED}',
                    '${@ai.neargo.shop.beauty.entity.BtyAppointment@ARRIVED}',
                    '${@ai.neargo.shop.beauty.entity.BtyAppointment@IN_SERVICE}')
                  AND appointment_no IN
                  <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
                </script>
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        @MapKey("appointmentNo")
        Map<String, HeldAppointment> heldAppointments(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("store") String store, @Param("ids") List<String> ids);

        /** 资源停用后仍可能有在途预约，与原占用查询一样按资源号读。 */
        record HeldResource(String resourceNo, String personnelNo) {}

        @Select("""
                <script>
                SELECT resource_no, personnel_no FROM rsv_resource
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND resource_no IN
                  <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
                </script>
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        @MapKey("resourceNo")
        Map<String, HeldResource> heldResources(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("ids") List<String> ids);

        @Insert("""
                INSERT INTO rsv_booking_unit (tenant_no,entity_no,store_no,resource_no,bucket_no,hold_no,
                     unit_no,start_at,end_at,qty,status,source_line_ref)
                VALUES (#{u.tenantNo},#{u.entityNo},#{u.storeNo},#{u.resourceNo},#{u.bucketNo},#{u.holdNo},
                     #{u.unitNo},#{u.startAt},#{u.endAt},#{u.qty},#{u.status},#{u.sourceLineRef})
                """)
        int insertUnit(@Param("u") RsvBookingUnit unit);

        @Update("""
                UPDATE rsv_booking_unit SET status='${@ai.neargo.shop.beauty.booking.entity.RsvBookingUnit@CONFIRMED}',version=version+1
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND store_no=#{store} AND hold_no=#{hold}
                   AND status='${@ai.neargo.shop.beauty.booking.entity.RsvBookingUnit@HELD}' AND released_at IS NULL AND consumed_at IS NULL AND deleted=0
                """)
        int confirm(@Param("tenant") String tenant, @Param("entity") String entity, @Param("store") String store,
                @Param("hold") String hold);

        @Update("""
                <script>
                UPDATE rsv_booking_unit SET status='${@ai.neargo.shop.beauty.booking.entity.RsvBookingUnit@CONSUMED}',consumed_at=#{at},version=version+1
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND store_no=#{store} AND hold_no=#{hold}
                  AND source_line_ref IN
                  <foreach collection="lines" item="line" open="(" separator="," close=")">#{line}</foreach>
                  AND status='${@ai.neargo.shop.beauty.booking.entity.RsvBookingUnit@CONFIRMED}' AND released_at IS NULL AND consumed_at IS NULL AND deleted=0
                </script>
                """)
        int consume(@Param("tenant") String tenant, @Param("entity") String entity, @Param("store") String store,
                @Param("hold") String hold, @Param("lines") Collection<String> lines, @Param("at") LocalDateTime at);

        @Update("""
                <script>
                UPDATE rsv_booking_unit SET status='${@ai.neargo.shop.beauty.booking.entity.RsvBookingUnit@RELEASED}', released_at=#{at}, version=version+1
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND store_no=#{store} AND hold_no=#{hold}
                    AND source_line_ref IN
                    <foreach collection="lines" item="line" open="(" separator="," close=")">#{line}</foreach>
                    AND status=#{status} AND released_at IS NULL AND consumed_at IS NULL AND deleted=0
                </script>
                """)
        int release(@Param("tenant") String tenant, @Param("entity") String entity, @Param("store") String store,
                @Param("hold") String hold, @Param("lines") Collection<String> lines, @Param("status") String status,
                @Param("at") LocalDateTime at);
    }

    @InterceptorIgnore(dataPermission = "true")
    public interface SegmentMapper extends IndustryTableMapper<RsvBookingSegment> {
        @Select("""
                <script>
                SELECT s.resource_no,s.qty,s.actual_start_at,s.actual_end_at,s.expected_end_at,s.cleaning_from,
                       s.cleaning_completed_at,s.occupation_no AS hold_no,h.status AS booking_status
                FROM rsv_booking_segment s LEFT JOIN rsv_booking h
                  ON h.tenant_no=s.tenant_no AND h.entity_no=s.entity_no
                  AND h.hold_no=s.occupation_no AND h.deleted=0
                WHERE s.tenant_no=#{tenant} AND s.entity_no=#{entity} AND s.resource_no IN
                  <foreach collection="resources" item="resource" open="(" separator="," close=")">#{resource}</foreach>
                  AND s.deleted=0 AND
                   ((s.actual_start_at &lt; #{end} AND (s.actual_end_at IS NULL OR s.actual_end_at &gt; #{start}))
                    OR (s.cleaning_from &lt; #{end} AND
                        (s.cleaning_completed_at IS NULL OR s.cleaning_completed_at &gt; #{start})))
                LIMIT 10001
                </script>
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<SegmentUsageRow> selectUsage(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("resources") Collection<String> resources, @Param("start") LocalDateTime start,
                @Param("end") LocalDateTime end);

        /** 各店技师还没做完、预计结束落在 {@code (from, to]}（UTC）的各段，拖得最短的在前。 */
        @Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER,
                readOnly = true, isolation = Isolation.REPEATABLE_READ)
        default List<OverdueSpanRow> selectOverdueSpans(String tenant, LocalDateTime from, LocalDateTime to,
                int limit) {
            var spans = new ArrayList<OverdueSpanRow>();
            OverdueCandidate cursor = null;
            while (spans.size() < limit) {
                int size = Math.min(SPAN_BATCH, Math.max(64, limit));
                var page = overdueCandidates(tenant, from, to, cursor, size);
                if (page.isEmpty()) {
                    break;
                }
                var facts = overdueFacts(tenant, page);
                for (var row : page) {
                    var fact = facts.get(row.id());
                    if (fact != null) {
                        spans.add(new OverdueSpanRow(fact.entityNo(), fact.storeNo(), fact.appointmentNo(),
                                row.itemNo(), row.goodsNo(), row.personnelNo(), row.expectedEndAt()));
                        if (spans.size() == limit) {
                            break;
                        }
                    }
                }
                if (page.size() < size) {
                    break;
                }
                cursor = page.getLast();
            }
            return spans;
        }

        /** 以原排序键续查，先筛有效技师和项目，缺失的预约不占提醒名额。 */
        record OverdueCandidate(long id, String itemNo, String goodsNo, String personnelNo,
                LocalDateTime expectedEndAt) {}

        @Select("""
                <script>
                SELECT s.id, i.appointment_item_no AS item_no,
                       JSON_UNQUOTE(JSON_EXTRACT(i.execution_snapshot,'$.goodsNo')) AS goods_no, r.personnel_no,
                       s.expected_end_at
                FROM rsv_booking_segment s
                JOIN rsv_resource r ON r.tenant_no=s.tenant_no AND r.entity_no=s.entity_no
                  AND r.resource_no=s.resource_no AND r.personnel_no IS NOT NULL AND r.deleted=0
                JOIN bty_appointment_item i ON i.tenant_no=s.tenant_no AND i.entity_no=s.entity_no
                  AND i.appointment_item_no=SUBSTRING_INDEX(s.source_group_ref,':',1) AND i.deleted=0
                WHERE s.tenant_no=#{tenant} AND s.deleted=0 AND s.actual_start_at IS NOT NULL AND s.actual_end_at IS NULL
                  AND s.expected_end_at>#{from} AND s.expected_end_at &lt;= #{to}
                  <if test="cursor != null">
                    AND (s.expected_end_at &lt; #{cursor.expectedEndAt}
                      OR (s.expected_end_at=#{cursor.expectedEndAt} AND s.id>#{cursor.id}))
                  </if>
                ORDER BY s.expected_end_at DESC, s.id LIMIT #{limit}
                </script>
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<OverdueCandidate> overdueCandidates(@Param("tenant") String tenant, @Param("from") LocalDateTime from,
                @Param("to") LocalDateTime to, @Param("cursor") OverdueCandidate cursor, @Param("limit") int limit);

        /** 按段主键核对来源预约，主体和门店取自预约单。 */
        record OverdueFact(long id, String entityNo, String storeNo, String appointmentNo) {}

        @Select("""
                <script>
                SELECT s.id, a.entity_no, a.store_no, a.appointment_no
                FROM rsv_booking_segment s
                JOIN rsv_booking b ON b.tenant_no=s.tenant_no AND b.entity_no=s.entity_no AND b.hold_no=s.occupation_no
                  AND b.deleted=0 AND b.source_type='${@ai.neargo.shop.beauty.booking.BeautyBooking@SOURCE_APPOINTMENT}'
                JOIN bty_appointment a ON a.tenant_no=b.tenant_no AND a.entity_no=b.entity_no
                  AND a.appointment_no=b.source_no AND a.deleted=0
                WHERE s.tenant_no=#{tenant} AND s.id IN
                <foreach collection="rows" item="s" open="(" separator="," close=")">#{s.id}</foreach>
                </script>
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        @MapKey("id")
        Map<Long, OverdueFact> overdueFacts(@Param("tenant") String tenant,
                @Param("rows") List<OverdueCandidate> rows);

        /** 一位技师还没做完的一段；{@code itemNo} 是预约项目号。 */
        record OverdueSpanRow(String entityNo, String storeNo, String appointmentNo, String itemNo, String goodsNo,
                String personnelNo, LocalDateTime expectedEndAt) { }

        /** 本店开了工的各段，与 {@code [from, to)} 相交的；还没做完的不看预计结束，由调用方算占到哪里。 */
        @Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER,
                readOnly = true, isolation = Isolation.REPEATABLE_READ)
        default List<UsedSpanRow> selectUsedSpans(String tenant, String entity, String store,
                Collection<String> resources, LocalDateTime from, LocalDateTime to) {
            var segments = usedSegments(tenant, entity, store, resources, from, to);
            var items = index(segments, UsedSegment::itemNo, ids -> usedItems(tenant, entity, ids));
            var spans = new ArrayList<UsedSpanRow>(segments.size());
            for (var s : segments) {
                var item = items.get(s.itemNo());
                spans.add(new UsedSpanRow(s.appointmentNo(), s.workOrderNo(), s.resourceNo(),
                        item == null ? null : item.skuNo(), s.qty(), s.actualStartAt(), s.expectedEndAt(),
                        s.actualEndAt()));
            }
            return spans;
        }

        record UsedSegment(String itemNo, String appointmentNo, String workOrderNo, String resourceNo, int qty,
                LocalDateTime actualStartAt, LocalDateTime expectedEndAt, LocalDateTime actualEndAt) {}

        @Select("""
                <script>
                SELECT SUBSTRING_INDEX(s.source_group_ref,':',1) AS item_no, a.appointment_no,
                       a.work_order_no, s.resource_no, s.qty, s.actual_start_at,
                       s.expected_end_at, s.actual_end_at
                FROM rsv_booking_segment s
                JOIN rsv_booking b ON b.tenant_no=s.tenant_no AND b.entity_no=s.entity_no AND b.hold_no=s.occupation_no
                  AND b.store_no=#{store} AND b.deleted=0
                  AND b.source_type='${@ai.neargo.shop.beauty.booking.BeautyBooking@SOURCE_APPOINTMENT}'
                JOIN bty_appointment a ON a.tenant_no=b.tenant_no AND a.entity_no=b.entity_no
                  AND a.appointment_no=b.source_no AND a.deleted=0
                WHERE s.tenant_no=#{tenant} AND s.entity_no=#{entity} AND s.deleted=0
                  AND s.resource_no IN
                  <foreach collection="resources" item="resource" open="(" separator="," close=")">#{resource}</foreach>
                  AND s.actual_start_at &lt; #{to} AND (s.actual_end_at IS NULL OR s.actual_end_at &gt; #{from})
                </script>
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<UsedSegment> usedSegments(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("store") String store, @Param("resources") Collection<String> resources,
                @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

        record UsedItem(String itemNo, String skuNo) {}

        @Select("""
                <script>
                SELECT appointment_item_no AS item_no, sku_no FROM bty_appointment_item
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND deleted=0 AND appointment_item_no IN
                  <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
                </script>
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        @MapKey("itemNo")
        Map<String, UsedItem> usedItems(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("ids") List<String> ids);

        @Select("""
                SELECT * FROM rsv_booking_segment
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND occupation_no=#{hold} AND deleted=0
                LIMIT 10001 FOR UPDATE
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<RsvBookingSegment> lockByOccupation(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("hold") String hold);

        /** 同 {@link #lockByOccupation}，不加锁。 */
        @Select("""
                SELECT * FROM rsv_booking_segment
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND occupation_no=#{hold} AND deleted=0
                LIMIT 10001
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<RsvBookingSegment> selectByOccupation(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("hold") String hold);

        /** 此刻还开着的使用段份数合计。 */
        @Select("""
                SELECT COALESCE(SUM(qty),0) FROM rsv_booking_segment
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND resource_no=#{resource}
                  AND actual_end_at IS NULL AND deleted=0
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        int openQuantity(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("resource") String resource);

        @Insert("""
                INSERT INTO rsv_booking_segment (tenant_no,entity_no,occupation_no,segment_no,
                    logical_demand_no,previous_segment_no,resource_no,personnel_no,source_group_ref,role_slot,qty,
                    qualification_json,change_reason,actual_start_at,expected_end_at,deleted)
                VALUES (#{s.tenantNo},#{s.entityNo},#{s.occupationNo},#{s.segmentNo},#{s.logicalDemandNo},
                    #{s.previousSegmentNo},#{s.resourceNo},#{s.personnelNo},#{s.sourceGroupRef},#{s.roleSlot},
                    #{s.qty},#{s.qualificationJson},#{s.changeReason},#{s.actualStartAt},#{s.expectedEndAt},0)
                """)
        int insertSegment(@Param("s") RsvBookingSegment segment);

        @Update("""
                <script>
                UPDATE rsv_booking_segment SET actual_end_at=#{at},version=version+1
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND occupation_no=#{hold}
                  AND segment_no IN
                  <foreach collection="segments" item="segment" open="(" separator="," close=")">#{segment}</foreach>
                  AND deleted=0 AND actual_end_at IS NULL AND actual_start_at &lt;= #{at}
                </script>
                """)
        int finish(@Param("tenant") String tenant, @Param("entity") String entity, @Param("hold") String hold,
                @Param("segments") Collection<String> segments, @Param("at") LocalDateTime at);

        /** 还没结束的一段改预计结束。 */
        @Update("""
                UPDATE rsv_booking_segment SET expected_end_at=#{endAt},version=version+1
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND occupation_no=#{hold} AND segment_no=#{segment}
                  AND deleted=0 AND actual_end_at IS NULL
                """)
        int changeExpectedEnd(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("hold") String hold, @Param("segment") String segment, @Param("endAt") LocalDateTime endAt);
    }
}
