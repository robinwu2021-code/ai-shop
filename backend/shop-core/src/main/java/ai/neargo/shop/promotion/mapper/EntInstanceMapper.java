package ai.neargo.shop.promotion.mapper;

import ai.neargo.shop.common.config.MemberMarketingTableMapper;
import ai.neargo.shop.promotion.entity.EntInstance;
import ai.neargo.shop.promotion.entity.EntTemplate;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 顾客持有的卡券（会员营销库）。 */
public interface EntInstanceMapper extends MemberMarketingTableMapper<EntInstance> {

    /** 这个人用同一个请求键领到的那张；没有返回空 */
    @Select("SELECT i.* FROM ent_instance i JOIN ent_grant g ON g.tenant_no = i.tenant_no AND g.grant_no = i.grant_no "
            + "WHERE i.tenant_no = #{tenant} AND i.user_no = #{user} AND g.source_type = 'CLAIM' "
            + "AND g.source_no = #{source} AND i.deleted = 0 LIMIT 1")
    EntInstance claimed(@Param("tenant") String tenant, @Param("user") String user, @Param("source") String source);

    @Select("SELECT * FROM ent_instance WHERE tenant_no = #{tenant} AND grant_no = #{grant} AND deleted = 0 "
            + "ORDER BY id FOR UPDATE")
    List<EntInstance> lockGranted(@Param("tenant") String tenant, @Param("grant") String grant);

    /** 该在 {@code days} 这一档提醒的券：能用、在 [from, to) 到期、没提醒过这一档或更近的一档、没被别的批次占着 */
    String REMINDER_DUE = " tenant_no = #{tenant} AND status = '" + EntInstance.ACTIVE + "' AND kind IN ('"
            + EntTemplate.ORDER_COUPON + "', '" + EntTemplate.STORE_EXCHANGE + "', '" + EntTemplate.PAID_CARD + "') "
            + "AND remaining_units > reserved_units AND effective_from <= #{now} "
            + "AND effective_until >= #{from} AND effective_until < #{to} "
            + "AND expiry_remind_batch IS NULL AND (expiry_reminded_days IS NULL OR expiry_reminded_days > #{days}) "
            + "AND deleted = 0 ";

    /** 有券该提醒的主体，不含 {@code excluded}；时刻是 UTC */
    @Select("SELECT DISTINCT entity_no FROM ent_instance WHERE" + REMINDER_DUE
            + "AND entity_no <> #{excluded} ORDER BY entity_no")
    List<String> reminderEntities(@Param("tenant") String tenant, @Param("excluded") String excluded,
                                  @Param("days") int days, @Param("now") LocalDateTime now,
                                  @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Select("SELECT id FROM ent_instance WHERE" + REMINDER_DUE
            + "AND entity_no = #{entity} ORDER BY id LIMIT #{limit}")
    List<Long> reminderDue(@Param("tenant") String tenant, @Param("entity") String entity, @Param("days") int days,
                           @Param("now") LocalDateTime now, @Param("from") LocalDateTime from,
                           @Param("to") LocalDateTime to, @Param("limit") int limit);

    /** 占进一个批次，同时记下提醒到哪一档；已被别人占走的不动 */
    @Update("<script>UPDATE ent_instance SET expiry_remind_batch = #{batch}, expiry_reminded_days = #{days} "
            + "WHERE tenant_no = #{tenant} AND expiry_remind_batch IS NULL "
            + "AND (expiry_reminded_days IS NULL OR expiry_reminded_days > #{days}) AND id IN "
            + "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach></script>")
    int claimReminder(@Param("tenant") String tenant, @Param("ids") List<Long> ids, @Param("days") int days,
                      @Param("batch") String batch);

    @Select("SELECT DISTINCT expiry_remind_batch FROM ent_instance WHERE tenant_no = #{tenant} "
            + "AND expiry_remind_batch IS NOT NULL ORDER BY expiry_remind_batch LIMIT #{limit}")
    List<String> unfinishedReminders(@Param("tenant") String tenant, @Param("limit") int limit);

    @Select("SELECT * FROM ent_instance WHERE tenant_no = #{tenant} AND expiry_remind_batch = #{batch} ORDER BY id")
    List<EntInstance> reminderBatch(@Param("tenant") String tenant, @Param("batch") String batch);

    @Update("UPDATE ent_instance SET expiry_remind_batch = NULL "
            + "WHERE tenant_no = #{tenant} AND expiry_remind_batch = #{batch}")
    int finishReminder(@Param("tenant") String tenant, @Param("batch") String batch);
}
