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
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Lang;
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
    public static final int INSERT_BATCH_SIZE = 128;
    private static final int SPAN_BATCH = 256;

    // MySQL 9 在 SYSTEM 时区逐行转换 ON UPDATE 时间。无表聚合让同一语句只转换一次，
    // 时间来源、会话时区和毫秒精度与原 CURRENT_TIMESTAMP(3) 一致。批量插入先写创建时间，再复用本行值。
    private static final String BATCH_UPDATED_AT = ",updated_at=(SELECT MAX(CURRENT_TIMESTAMP(3))) ";

    private BookingMappers() {
    }

    /** 同一范围的预约和已用时段共用一个行业库快照。 */
    public record BoardSpans(List<HeldSpanRow> held, List<UsedSpanRow> used) {}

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

        default List<RsvScheduleRule> selectExceptions(String tenant, String entity, String store,
                LocalDate first, LocalDate last) {
            return selectScopedExceptions(tenant, entity, store, first, last, null);
        }

        /** 本店在用的请假（有资源号）与停约（资源号为空），首末日与给定的日期相交。 */
        @Select("""
                <script>
                SELECT * FROM rsv_schedule_rule
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND store_no=#{store} AND deleted=0
                AND status='${@ai.neargo.shop.beauty.booking.entity.RsvScheduleRule@ACTIVE}'
                AND rule_type IN ('${@ai.neargo.shop.beauty.booking.entity.RsvScheduleRule@LEAVE}',
                  '${@ai.neargo.shop.beauty.booking.entity.RsvScheduleRule@CLOSED}')
                AND valid_to>=#{first} AND valid_from&lt;=#{last}
                <if test="resources != null and !resources.isEmpty()">
                  AND (resource_no IS NULL OR resource_no IN
                       <foreach collection="resources" item="r" open="(" separator="," close=")">#{r}</foreach>)
                </if>
                ORDER BY valid_from, id
                </script>
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<RsvScheduleRule> selectScopedExceptions(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("store") String store, @Param("first") LocalDate first, @Param("last") LocalDate last,
                @Param("resources") Collection<String> resources);
    }

    @InterceptorIgnore(dataPermission = "true")
    public interface PersonnelSkillMapper extends IndustryTableMapper<RsvPersonnelSkill> {
        @Select("""
                SELECT valid_from,valid_to FROM rsv_personnel_skill
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND personnel_no=#{personnel}
                  AND status='${@ai.neargo.shop.beauty.booking.entity.RsvPersonnelSkill@VERIFIED}' AND deleted=0 AND (store_no IS NULL OR store_no=#{store})
                  AND goods_no=#{goods} AND (sku_no IS NULL OR sku_no=#{sku})
                  AND valid_from<=#{from} AND (valid_to IS NULL OR valid_to>=#{until}) LIMIT 1
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        RsvPersonnelSkill coveringSkill(@Param("tenant") String tenant, @Param("entity") String entity,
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
                SELECT id,resource_no,bucket_no,start_at,end_at,status,capacity,held_qty,confirmed_qty,
                       occupied_qty,cleaning_qty
                FROM rsv_resource_bucket WHERE tenant_no=#{tenant} AND entity_no=#{entity}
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

        // 首次占用直接写入数量和版本，唯一键冲突使整个预约回滚。
        @Lang(BookingBatchInsertDriver.class)
        @Insert("""
                INSERT INTO rsv_resource_bucket (tenant_no,entity_no,store_no,resource_no,bucket_no,start_at,end_at,
                    capacity,status,unit,held_qty,confirmed_qty,version,created_at,updated_at) VALUES
                    (#{rows[0].tenantNo},#{rows[0].entityNo},#{rows[0].storeNo},#{rows[0].resourceNo},
                     #{rows[0].bucketNo},#{rows[0].startAt},#{rows[0].endAt},#{rows[0].capacity},
                """ + "'" + RsvResourceBucket.OPEN + "','SLOT'," + """
                     #{rows[0].heldQty},#{rows[0].confirmedQty},1,CURRENT_TIMESTAMP(3),created_at)
                """)
        int insertBuckets(@Param("rows") List<RsvResourceBucket> buckets);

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

        String OPEN_SCOPE = """
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND resource_no=#{resource}
                  AND status='${@ai.neargo.shop.beauty.booking.entity.RsvResourceBucket@OPEN}' AND deleted=0
                """;
        String OPEN_SLOTS = OPEN_SCOPE + """
                  AND id IN
                  <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
                """;

        String CONFIRM_COUNTS = """
                 SET held_qty=held_qty-#{quantity},confirmed_qty=confirmed_qty+#{quantity},version=version+1
                """ + BATCH_UPDATED_AT;

        @Update("UPDATE rsv_resource_bucket FORCE INDEX (PRIMARY)" + CONFIRM_COUNTS + OPEN_SCOPE
                + " AND id BETWEEN #{lo} AND #{hi} AND held_qty >= #{quantity}")
        int heldToConfirmedRange(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("resource") String resource, @Param("lo") long lo, @Param("hi") long hi,
                @Param("quantity") int quantity);

        @Update("<script>UPDATE rsv_resource_bucket" + CONFIRM_COUNTS + OPEN_SLOTS
                + " AND held_qty &gt;= #{quantity}</script>")
        int heldToConfirmed(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("resource") String resource, @Param("ids") List<Long> ids,
                @Param("quantity") int quantity);

        @Update("""
                <script>
                UPDATE rsv_resource_bucket SET confirmed_qty=confirmed_qty-#{quantity},version=version+1
                """ + BATCH_UPDATED_AT + OPEN_SLOTS + " AND confirmed_qty &gt;= #{quantity}</script>")
        int consumeConfirmed(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("resource") String resource, @Param("ids") List<Long> ids,
                @Param("quantity") int quantity);

        @Update("""
                UPDATE rsv_resource_bucket FORCE INDEX (PRIMARY) SET confirmed_qty=confirmed_qty-#{quantity},version=version+1
                """ + BATCH_UPDATED_AT + OPEN_SCOPE + " AND id BETWEEN #{lo} AND #{hi} AND confirmed_qty >= #{quantity}")
        int consumeRange(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("resource") String resource, @Param("lo") long lo, @Param("hi") long hi,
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
                SELECT hold_no,source_type,source_no,status,version,is_current,expires_at,execution_started_at,ended_at
                FROM rsv_booking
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
        /** 看板一次读取两类占用，避免两次查询之间发生开工或释放。 */
        @Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER,
                isolation = Isolation.REPEATABLE_READ)
        default BoardSpans selectBoardSpans(String tenant, String entity, String store, Map<String, String> staff,
                LocalDateTime from, LocalDateTime to) {
            return spans(tenant, entity, store, staff.keySet(), from, to, staff);
        }

        /** 排班异常可能只提供资源编号，需从同一快照补齐技师。 */
        @Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER,
                isolation = Isolation.REPEATABLE_READ)
        default List<HeldSpanRow> selectHeldForExceptions(String tenant, String entity, String store,
                Collection<String> resources, LocalDateTime from, LocalDateTime to) {
            return spans(tenant, entity, store, resources, from, to, null).held();
        }

        private BoardSpans spans(String tenant, String entity, String store, Collection<String> resources,
                LocalDateTime from, LocalDateTime to, Map<String, String> staff) {
            boolean board = staff != null;
            if (resources.isEmpty()) return new BoardSpans(List.of(), List.of());
            var rows = board ? boardRows(tenant, entity, store, List.copyOf(resources), from, to)
                    : exceptionRows(tenant, entity, store, resources, from, to);
            var holds = rows.stream().map(Occupation::holdNo).distinct().toList();
            List<String> items = board ? rows.stream().map(Occupation::itemNo).filter(Objects::nonNull).distinct().toList()
                    : List.of();
            var bookings = new HashMap<String, SpanSource>();
            var skus = new HashMap<String, String>();
            for (int start = 0; start < Math.max(holds.size(), items.size()); start += SPAN_BATCH) {
                for (var fact : spanSources(tenant, entity, store, batch(holds, start), batch(items, start))) {
                    if (fact.appointmentNo() == null) {
                        skus.put(fact.number(), fact.skuNo());
                    } else {
                        bookings.put(fact.number(), fact);
                    }
                }
            }
            var booked = new ArrayList<HeldSpanRow>();
            var started = new ArrayList<UsedSpanRow>();
            for (var row : rows) {
                var a = bookings.get(row.holdNo());
                if (a == null) {
                    continue;
                }
                var sku = skus.get(row.itemNo());
                if (row.held() && a.canHold()) {
                    var span = new HeldSpanRow(a.appointmentNo(), a.workOrderNo(), a.status(), a.startAt(),
                            a.endAt(), row.resourceNo(), board ? staff.get(row.resourceNo()) : row.personnelNo(),
                            row.startAt(), row.endAt(), sku, row.qty());
                    for (int i = 0; i < row.copies(); i++) {
                        booked.add(span);
                    }
                } else if (!row.held() && a.canUse()) {
                    var span = new UsedSpanRow(a.appointmentNo(), a.workOrderNo(), row.resourceNo(), sku,
                            row.qty(), row.startAt(), row.expectedEndAt(), row.endAt());
                    for (int i = 0; i < row.copies(); i++) {
                        started.add(span);
                    }
                }
            }
            return new BoardSpans(booked, started);
        }

        private static List<String> batch(List<String> numbers, int start) {
            return numbers.subList(Math.min(start, numbers.size()), Math.min(start + SPAN_BATCH, numbers.size()));
        }

        /** 同一资源上的相同投影只传一次，按份数恢复原有行数，不能把多段折成一段。 */
        record Occupation(boolean held, String holdNo, String resourceNo, String personnelNo, String itemNo,
                LocalDateTime startAt, LocalDateTime endAt, LocalDateTime expectedEndAt, int qty, int copies) {}

        // 同一来源跨多个时段先合并，再按相同投影计数，避免把 400 份相同的占用传回应用。
        String HELD_SPANS = """
                    SELECT u.hold_no,
                           <if test="!board or resources.size() != 1">u.resource_no,</if>
                           <choose><when test="board">SUBSTRING_INDEX(u.source_line_ref,':',1) COLLATE utf8mb4_bin</when>
                           <otherwise>NULL</otherwise></choose> AS item_no,
                           MIN(u.start_at) AS start_at, MAX(u.end_at) AS end_at, MAX(u.qty) AS qty
                    FROM rsv_booking_unit u
                    WHERE u.tenant_no=#{tenant} AND u.entity_no=#{entity} AND u.store_no=#{store} AND u.deleted=0
                      AND u.resource_no IN
                      <foreach collection="resources" item="r" open="(" separator="," close=")">#{r}</foreach>
                      AND u.start_at &gt; #{from} - INTERVAL 5 MINUTE AND u.start_at &lt; #{to} AND u.end_at &gt; #{from}
                      AND u.released_at IS NULL AND u.consumed_at IS NULL
                    GROUP BY u.hold_no, item_no, u.source_line_ref
                      <if test="!board or resources.size() != 1">, u.resource_no</if>
                """;

        String HELD_GROUPS = """
                  SELECT hold_no, resource_no, item_no, start_at, end_at, qty, COUNT(*) AS copies
                  FROM (
                """ + HELD_SPANS + """
                  ) g
                  GROUP BY hold_no, resource_no, item_no, start_at, end_at, qty
                """;

        record NextGroup(String appointmentNo, String workOrderNo, String status, LocalDateTime appointmentStartAt,
                LocalDateTime appointmentEndAt, String resourceNo, LocalDateTime startAt, LocalDateTime endAt,
                int qty, int copies) {}

        @Select("""
                <script>
                <bind name="board" value="false"/>
                SELECT a.appointment_no,a.work_order_no,a.status,a.start_at AS appointment_start_at,
                       a.end_at AS appointment_end_at,h.resource_no,h.start_at,h.end_at,h.qty,h.copies
                FROM (
                """ + HELD_GROUPS + """
                ) h
                JOIN rsv_booking b ON b.tenant_no=#{tenant} AND b.entity_no=#{entity} AND b.hold_no=h.hold_no
                  AND b.source_type='${@ai.neargo.shop.beauty.booking.BeautyBooking@SOURCE_APPOINTMENT}'
                JOIN bty_appointment a ON a.tenant_no=b.tenant_no AND a.entity_no=b.entity_no
                  AND a.appointment_no=b.source_no AND a.deleted=0 AND a.store_no=#{store} AND a.hold_no=b.hold_no
                  AND a.status IN ('${@ai.neargo.shop.beauty.entity.BtyAppointment@CONFIRMED}',
                     '${@ai.neargo.shop.beauty.entity.BtyAppointment@ARRIVED}',
                     '${@ai.neargo.shop.beauty.entity.BtyAppointment@IN_SERVICE}')
                </script>
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<NextGroup> nextGroups(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("store") String store, @Param("resources") Collection<String> resources,
                @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

        /** 延时计算已读过本店资源。技师与容量取自同一份资源，不再分两次查占用与预约。 */
        default List<HeldSpanRow> selectHeldForOverrun(String tenant, String entity, String store,
                Map<String, String> staff, LocalDateTime from, LocalDateTime to) {
            if (staff.isEmpty()) return List.of();
            var held = new ArrayList<HeldSpanRow>();
            for (var row : nextGroups(tenant, entity, store, staff.keySet(), from, to)) {
                var span = new HeldSpanRow(row.appointmentNo(), row.workOrderNo(), row.status(),
                        row.appointmentStartAt(), row.appointmentEndAt(), row.resourceNo(), staff.get(row.resourceNo()),
                        row.startAt(), row.endAt(), null, row.qty());
                for (int i = 0; i < row.copies(); i++) held.add(span);
            }
            return held;
        }

        @Select("""
                <script>
                <bind name="board" value="false"/>
                SELECT 1 AS held, h.hold_no, r.resource_no, r.personnel_no, h.item_no, h.start_at, h.end_at,
                       NULL AS expected_end_at, h.qty, h.copies
                FROM (
                """ + HELD_GROUPS + """
                ) h
                JOIN rsv_resource r ON r.tenant_no=#{tenant} AND r.entity_no=#{entity} AND r.resource_no=h.resource_no
                </script>
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<Occupation> exceptionRows(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("store") String store, @Param("resources") Collection<String> resources,
                @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

        // 看板已读本店资源。直接合并来源跨度和使用段，不再为查人员而物化第二层派生表。
        // 只有一个资源时编号是常量，三次分组都无需在临时表中比较它。
        @Select("""
                <script>
                <bind name="board" value="true"/>
                <bind name="single" value="resources.size() == 1"/>
                SELECT 1 AS held, hold_no,
                       <choose><when test="single">#{resources[0]} AS resource_no</when>
                          <otherwise>resource_no</otherwise></choose>,
                       NULL AS personnel_no, item_no, start_at, end_at,
                       NULL AS expected_end_at, qty, COUNT(*) AS copies
                FROM (
                """ + HELD_SPANS + """
                ) h
                GROUP BY hold_no, <if test="!single">resource_no,</if> item_no, start_at, end_at, qty
                UNION ALL
                SELECT 0 AS held, s.occupation_no AS hold_no,
                       <choose><when test="single">#{resources[0]} AS resource_no</when>
                          <otherwise>s.resource_no</otherwise></choose>, NULL AS personnel_no,
                       SUBSTRING_INDEX(s.source_group_ref,':',1) COLLATE utf8mb4_bin AS item_no,
                       s.actual_start_at AS start_at, s.actual_end_at AS end_at, s.expected_end_at, s.qty,
                       COUNT(*) AS copies
                FROM rsv_booking_segment s
                WHERE s.tenant_no=#{tenant} AND s.entity_no=#{entity} AND s.deleted=0 AND s.resource_no IN
                  <foreach collection="resources" item="r" open="(" separator="," close=")">#{r}</foreach>
                  AND s.actual_start_at &lt; #{to} AND (s.actual_end_at IS NULL OR s.actual_end_at &gt; #{from})
                  AND (s.actual_end_at IS NOT NULL OR s.source_appointment_no IS NOT NULL)
                GROUP BY s.occupation_no, <if test="!single">s.resource_no,</if> item_no, s.actual_start_at, s.actual_end_at,
                         s.expected_end_at, s.qty
                </script>
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<Occupation> boardRows(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("store") String store, @Param("resources") List<String> resources,
                @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

        /** 占用按预约当前占用号校验，已经发生的段按原占用来源校验。项目可以缺失。 */
        record SpanSource(String number, String appointmentNo, String workOrderNo, String status,
                LocalDateTime startAt, LocalDateTime endAt, boolean canHold, boolean canUse, String skuNo) {}

        @Select("""
                <script>
                <if test="!holds.isEmpty()">
                SELECT b.hold_no AS number, a.appointment_no, a.work_order_no, a.status, a.start_at, a.end_at,
                       IF(a.hold_no=b.hold_no AND a.store_no=#{store}
                         AND a.status IN ('${@ai.neargo.shop.beauty.entity.BtyAppointment@CONFIRMED}',
                           '${@ai.neargo.shop.beauty.entity.BtyAppointment@ARRIVED}',
                           '${@ai.neargo.shop.beauty.entity.BtyAppointment@IN_SERVICE}'),1,0) AS can_hold,
                       (b.deleted=0 AND b.store_no=#{store}) AS can_use, NULL AS sku_no
                FROM rsv_booking b JOIN bty_appointment a ON a.tenant_no=b.tenant_no AND a.entity_no=b.entity_no
                  AND a.appointment_no=b.source_no AND a.deleted=0
                WHERE b.tenant_no=#{tenant} AND b.entity_no=#{entity}
                  AND b.source_type='${@ai.neargo.shop.beauty.booking.BeautyBooking@SOURCE_APPOINTMENT}'
                  AND b.hold_no IN
                  <foreach collection="holds" item="h" open="(" separator="," close=")">#{h}</foreach>
                </if>
                <if test="!holds.isEmpty() and !items.isEmpty()">UNION ALL</if>
                <if test="!items.isEmpty()">
                SELECT appointment_item_no AS number, NULL AS appointment_no, NULL AS work_order_no,
                       NULL AS status, NULL AS start_at, NULL AS end_at, 0 AS can_hold, 0 AS can_use, sku_no
                FROM bty_appointment_item
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND deleted=0 AND appointment_item_no IN
                  <foreach collection="items" item="i" open="(" separator="," close=")">#{i}</foreach>
                </if>
                </script>
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<SpanSource> spanSources(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("store") String store, @Param("holds") List<String> holds, @Param("items") List<String> items);

        // 占用单元固定五分钟。同看板按起点双向限界，实际使用段和清洁仍按完整区间查。
        @Select("""
                <script>
                SELECT u.resource_no,u.bucket_no,u.start_at,u.end_at,u.status,u.qty,u.hold_no,
                       u.released_at,u.consumed_at,h.status AS booking_status,u.store_no,u.source_line_ref
                FROM rsv_booking_unit u LEFT JOIN rsv_booking h
                  ON h.tenant_no=u.tenant_no AND h.entity_no=u.entity_no AND h.hold_no=u.hold_no
                  AND h.store_no=u.store_no AND h.deleted=0
                WHERE u.tenant_no=#{tenant} AND u.entity_no=#{entity} AND u.resource_no IN
                  <foreach collection="resources" item="resource" open="(" separator="," close=")">#{resource}</foreach>
                  AND u.deleted=0 AND u.start_at &gt; #{start} - INTERVAL 5 MINUTE
                  AND u.start_at &lt; #{end} AND u.end_at &gt; #{start}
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

        @Lang(BookingBatchInsertDriver.class)
        @Insert("""
                INSERT INTO rsv_booking_unit (tenant_no,entity_no,store_no,resource_no,bucket_no,hold_no,
                     unit_no,start_at,end_at,qty,status,source_line_ref,created_at,updated_at) VALUES
                    (#{rows[0].tenantNo},#{rows[0].entityNo},#{rows[0].storeNo},#{rows[0].resourceNo},
                     #{rows[0].bucketNo},#{rows[0].holdNo},
                     #{rows[0].unitNo},#{rows[0].startAt},#{rows[0].endAt},#{rows[0].qty},
                     #{rows[0].status},#{rows[0].sourceLineRef},CURRENT_TIMESTAMP(3),created_at)
                """)
        int insertUnits(@Param("rows") List<RsvBookingUnit> units);

        record PlannedUnit(String resourceNo, String sourceLineRef, LocalDateTime startAt, LocalDateTime endAt,
                           int qty, String status, Long bucketId, boolean wrongBucket, long unitId) {}

        // 即使缺格也保留占用行，区分计划不符与容量不可用。按时段唯一键联查。
        @Select("""
                SELECT u.resource_no,u.source_line_ref,u.start_at,u.end_at,u.qty,u.status,
                       b.id AS bucket_id,IF(b.bucket_no<>u.bucket_no,1,0) AS wrong_bucket,u.id AS unit_id
                FROM rsv_booking_unit u LEFT JOIN rsv_resource_bucket b
                  ON b.tenant_no=u.tenant_no AND b.entity_no=u.entity_no AND b.resource_no=u.resource_no
                  AND b.start_at=u.start_at AND b.deleted=0
                  AND b.status='${@ai.neargo.shop.beauty.booking.entity.RsvResourceBucket@OPEN}'
                WHERE u.tenant_no=#{tenant} AND u.entity_no=#{entity} AND u.store_no=#{store}
                  AND u.hold_no=#{hold} AND u.deleted=0 AND u.released_at IS NULL AND u.consumed_at IS NULL
                LIMIT 10001
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<PlannedUnit> plannedUnits(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("store") String store, @Param("hold") String hold);

        @Update("""
                UPDATE rsv_booking_unit SET status='${@ai.neargo.shop.beauty.booking.entity.RsvBookingUnit@CONFIRMED}',version=version+1
                """ + BATCH_UPDATED_AT + """
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND store_no=#{store} AND hold_no=#{hold}
                   AND status='${@ai.neargo.shop.beauty.booking.entity.RsvBookingUnit@HELD}' AND released_at IS NULL AND consumed_at IS NULL AND deleted=0
                """)
        int confirm(@Param("tenant") String tenant, @Param("entity") String entity, @Param("store") String store,
                @Param("hold") String hold);

        String CONSUME_UNITS = """
                 SET status='${@ai.neargo.shop.beauty.booking.entity.RsvBookingUnit@CONSUMED}',consumed_at=#{at},version=version+1
                """ + BATCH_UPDATED_AT + """
                WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND store_no=#{store} AND hold_no=#{hold}
                  AND status='${@ai.neargo.shop.beauty.booking.entity.RsvBookingUnit@CONFIRMED}' AND released_at IS NULL AND consumed_at IS NULL AND deleted=0
                """;

        // 连续主键已逐行核验，避免 MySQL 对占用索引和主键做 index_merge。
        @Update("UPDATE rsv_booking_unit FORCE INDEX (PRIMARY) " + CONSUME_UNITS
                + " AND source_line_ref=#{line} AND id BETWEEN #{lo} AND #{hi}")
        int consumeRange(@Param("tenant") String tenant, @Param("entity") String entity, @Param("store") String store,
                @Param("hold") String hold, @Param("line") String line, @Param("lo") long lo,
                @Param("hi") long hi, @Param("at") LocalDateTime at);

        @Update("<script>UPDATE rsv_booking_unit " + CONSUME_UNITS + """
                  AND source_line_ref IN
                  <foreach collection="lines" item="line" open="(" separator="," close=")">#{line}</foreach>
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
        /** 同一占用、资源和时间的使用段先合计份数，再核对预约来源与门店。 */
        record RunningSpan(String appointmentNo, String resourceNo, int qty, LocalDateTime actualStartAt,
                LocalDateTime expectedEndAt) {}

        @Select("""
                <script>
                SELECT a.appointment_no,s.resource_no,s.qty,s.actual_start_at,s.expected_end_at,s.copies
                FROM (
                    SELECT s.occupation_no,s.resource_no,s.qty,s.actual_start_at,s.expected_end_at,COUNT(*) AS copies
                    FROM rsv_booking_segment s
                    WHERE s.tenant_no=#{tenant} AND s.entity_no=#{entity} AND s.deleted=0 AND s.resource_no IN
                      <foreach collection="resources" item="resource" open="(" separator="," close=")">#{resource}</foreach>
                      AND s.actual_start_at &lt; #{now} AND (s.actual_end_at IS NULL OR s.actual_end_at &gt; #{now})
                    GROUP BY s.occupation_no,s.resource_no,s.qty,s.actual_start_at,s.expected_end_at
                ) s
                JOIN rsv_booking b ON b.tenant_no=#{tenant} AND b.entity_no=#{entity} AND b.hold_no=s.occupation_no
                  AND b.store_no=#{store} AND b.deleted=0
                  AND b.source_type='${@ai.neargo.shop.beauty.booking.BeautyBooking@SOURCE_APPOINTMENT}'
                JOIN bty_appointment a ON a.tenant_no=b.tenant_no AND a.entity_no=b.entity_no
                  AND a.appointment_no=b.source_no AND a.deleted=0
                </script>
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<RunningGroup> runningGroups(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("store") String store, @Param("resources") Collection<String> resources,
                @Param("now") LocalDateTime now);

        record RunningGroup(String appointmentNo, String resourceNo, int qty, LocalDateTime actualStartAt,
                LocalDateTime expectedEndAt, int copies) {}

        default List<RunningSpan> selectRunning(String tenant, String entity, String store, Collection<String> resources,
                LocalDateTime now) {
            if (resources.isEmpty()) return List.of();
            var result = new ArrayList<RunningSpan>();
            for (var row : runningGroups(tenant, entity, store, resources, now)) {
                var span = new RunningSpan(row.appointmentNo(), row.resourceNo(), row.qty(), row.actualStartAt(),
                        row.expectedEndAt());
                for (int i = 0; i < row.copies(); i++) result.add(span);
            }
            return result;
        }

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
        @Select("""
                SELECT /*+ SET_VAR(optimizer_switch='use_invisible_indexes=on')
                           JOIN_FIXED_ORDER() INDEX(s idx_rcs_overdue) */
                       a.entity_no, a.store_no, a.appointment_no, i.appointment_item_no AS item_no,
                       JSON_UNQUOTE(JSON_EXTRACT(i.execution_snapshot,'$.goodsNo')) AS goods_no,
                       s.resource_personnel_no AS personnel_no, s.expected_end_at
                FROM rsv_booking_segment s
                JOIN bty_appointment_item i ON i.tenant_no=s.tenant_no AND i.entity_no=s.entity_no
                  AND i.appointment_item_no=SUBSTRING_INDEX(s.source_group_ref,':',1) AND i.deleted=0
                JOIN bty_appointment a ON a.tenant_no=s.tenant_no AND a.entity_no=s.entity_no
                  AND a.appointment_no=s.source_appointment_no AND a.deleted=0
                WHERE s.tenant_no=#{tenant} AND s.deleted=0 AND s.actual_end_at IS NULL
                  AND s.expected_end_at>#{from} AND s.expected_end_at<=#{to}
                  AND s.resource_personnel_no IS NOT NULL AND s.source_appointment_no IS NOT NULL
                ORDER BY s.expected_end_at DESC, s.id LIMIT #{limit}
                """)
        @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
        List<OverdueSpanRow> selectOverdueSpans(@Param("tenant") String tenant, @Param("from") LocalDateTime from,
                @Param("to") LocalDateTime to, @Param("limit") int limit);

        /** 一位技师还没做完的一段；{@code itemNo} 是预约项目号。 */
        record OverdueSpanRow(String entityNo, String storeNo, String appointmentNo, String itemNo, String goodsNo,
                String personnelNo, LocalDateTime expectedEndAt) { }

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
