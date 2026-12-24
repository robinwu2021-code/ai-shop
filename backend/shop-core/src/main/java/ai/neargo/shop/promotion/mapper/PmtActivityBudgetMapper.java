package ai.neargo.shop.promotion.mapper;

import ai.neargo.shop.promotion.entity.PmtActivityBudget;
import ai.neargo.shop.common.config.MemberMarketingTableMapper;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** Budget deltas are conditional and must commit with the original reservation transition. */
public interface PmtActivityBudgetMapper extends MemberMarketingTableMapper<PmtActivityBudget> {
    @Select("SELECT * FROM pmt_quota WHERE tenant_no=#{tenant} AND target_type='ACTIVITY' AND target_no=#{activity} AND quota_dimension='TOTAL' AND user_no='' "
            + "AND deleted=0 FOR UPDATE")
    PmtActivityBudget lock(@Param("tenant") String tenant, @Param("activity") String activity);

    @Update("UPDATE pmt_quota SET quota_held=quota_held+#{quantity},"
            + "budget_held_amount=budget_held_amount+#{amount},version=version+1,updated_at=CURRENT_TIMESTAMP(3) "
            + "WHERE tenant_no=#{tenant} AND target_type='ACTIVITY' AND target_no=#{activity} AND quota_dimension='TOTAL' AND user_no='' AND deleted=0 "
            + "AND #{quantity}>0 AND #{amount}>=0 "
            + "AND (quota_limit IS NULL OR quota_limit-quota_used-quota_held>=#{quantity}) "
            + "AND (budget_limit_amount IS NULL "
            + "OR budget_limit_amount-budget_used_amount-budget_held_amount>=#{amount})")
    int reserve(@Param("tenant") String tenant, @Param("activity") String activity,
                @Param("quantity") int quantity, @Param("amount") long amount);

    @Update("UPDATE pmt_quota SET quota_held=quota_held-#{quantity},"
            + "budget_held_amount=budget_held_amount-#{amount},quota_used=quota_used+#{usedQuantity},"
            + "budget_used_amount=budget_used_amount+#{usedAmount},version=version+1,"
            + "updated_at=CURRENT_TIMESTAMP(3) WHERE tenant_no=#{tenant} AND target_type='ACTIVITY' AND target_no=#{activity} AND quota_dimension='TOTAL' AND user_no='' "
            + "AND deleted=0 AND #{quantity}>0 AND #{amount}>=0 "
            + "AND quota_held>=#{quantity} AND budget_held_amount>=#{amount} "
            + "AND ((#{usedQuantity}=0 AND #{usedAmount}=0) "
            + "OR (#{usedQuantity}=#{quantity} AND #{usedAmount}=#{amount}))")
    int settle(@Param("tenant") String tenant, @Param("activity") String activity,
               @Param("quantity") int quantity, @Param("amount") long amount,
               @Param("usedQuantity") int usedQuantity, @Param("usedAmount") long usedAmount);

    /**
     * 券模板的总量行。发放与改券都先锁它：同一张券的写入在这里排队。
     *
     * <p>唯一键的五列要写全：少了 {@code user_no}，MySQL 会连这一行前面的间隙一起锁，
     * 而顾客第一次领券正要往那里插「个人已领」行，两个人同时领就会死锁。
     */
    @Select("SELECT * FROM pmt_quota WHERE tenant_no=#{tenant} AND target_type='TEMPLATE' AND target_no=#{template} "
            + "AND quota_dimension='TOTAL' AND user_no='' AND deleted=0 FOR UPDATE")
    PmtActivityBudget lockTemplate(@Param("tenant") String tenant, @Param("template") String template);

    /** 每个人领了这张券几张。加锁读：要在总量行锁住之后读到别人刚提交的数 */
    @Select("""
            <script>
            SELECT * FROM pmt_quota WHERE tenant_no=#{tenant} AND target_type='TEMPLATE' AND target_no=#{template}
            AND quota_dimension='PER_USER' AND deleted=0 AND user_no IN
            <foreach collection="users" item="user" open="(" separator="," close=")">#{user}</foreach> FOR UPDATE
            </script>
            """)
    List<PmtActivityBudget> lockTemplateUsers(@Param("tenant") String tenant, @Param("template") String template,
                                              @Param("users") List<String> users);

    /** 记已发数与敞口：总量行与每人行同一句 */
    @Update("UPDATE pmt_quota SET quota_used=quota_used+#{count},budget_used_amount=budget_used_amount+#{amount},"
            + "version=version+1,updated_at=CURRENT_TIMESTAMP WHERE id=#{id}")
    int addUsed(@Param("id") Long id, @Param("count") int count, @Param("amount") long amount);

    /** 占住或放开几张：总量行与每人行同一句 */
    @Update("UPDATE pmt_quota SET quota_held=quota_held+#{count},version=version+1,updated_at=CURRENT_TIMESTAMP "
            + "WHERE id=#{id} AND quota_held+#{count}>=0")
    int addHeld(@Param("id") Long id, @Param("count") int count);

    /** 有没有人已经超过这个张数；没有返回空。加锁读的理由同 {@link #lockTemplateUsers} */
    @Select("SELECT id FROM pmt_quota WHERE tenant_no=#{tenant} AND target_type='TEMPLATE' AND target_no=#{template} "
            + "AND quota_dimension='PER_USER' AND deleted=0 AND quota_held+quota_used>#{limit} LIMIT 1 FOR UPDATE")
    Long userOver(@Param("tenant") String tenant, @Param("template") String template, @Param("limit") int limit);
}
