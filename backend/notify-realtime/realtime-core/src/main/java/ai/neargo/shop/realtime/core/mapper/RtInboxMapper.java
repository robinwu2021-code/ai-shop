package ai.neargo.shop.realtime.core.mapper;

import ai.neargo.shop.realtime.core.inbox.RtInbox;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/** 收件箱（服务库 {@code n_service}）。条件更新都是单行 CAS：0 行 = 别的实例或连接已经拿走 */
public interface RtInboxMapper extends BaseMapper<RtInbox> {

    /** 抢租约：待推，或已推但租约过期 */
    @Update("UPDATE rt_inbox SET status='DELIVERED', delivered_to=#{to}, lease_until=#{until},"
            + " attempts=attempts+1, version=version+1, updated_at=#{now}"
            + " WHERE id=#{id} AND deleted=0 AND expires_at>#{now}"
            + " AND (status='PENDING' OR (status='DELIVERED' AND lease_until<#{now}))")
    int claim(@Param("id") long id, @Param("to") String to, @Param("until") LocalDateTime until,
              @Param("now") LocalDateTime now);

    /** 端执行后确认；只认本主体本门店、还没终结的 */
    @Update("<script>UPDATE rt_inbox SET status='ACKED', result=#{result}, acked_at=#{now}, version=version+1,"
            + " updated_at=#{now} WHERE deleted=0 AND entity_no=#{entity} AND store_no=#{store}"
            + " AND target_kind &lt;&gt; 'STORE' AND status IN ('PENDING','DELIVERED') AND inbox_no IN"
            + " <foreach collection='inboxNos' item='n' open='(' separator=',' close=')'>#{n}</foreach></script>")
    int ack(@Param("entity") String entity, @Param("store") String store, @Param("inboxNos") List<String> inboxNos,
            @Param("result") String result, @Param("now") LocalDateTime now);

    /** 凭这一次领取确认：还是第 {@code attempts} 次领的、租约没过 */
    @Update("UPDATE rt_inbox SET status='ACKED', result=#{result}, acked_at=#{now}, version=version+1,"
            + " updated_at=#{now} WHERE id=#{id} AND deleted=0 AND status='DELIVERED' AND attempts=#{attempts}"
            + " AND lease_until>#{now}")
    int ackLease(@Param("id") long id, @Param("attempts") int attempts, @Param("result") String result,
                 @Param("now") LocalDateTime now);

    /** 过期作废，分批 */
    @Update("UPDATE rt_inbox SET status='EXPIRED', version=version+1, updated_at=#{now}"
            + " WHERE deleted=0 AND status IN ('PENDING','DELIVERED') AND expires_at<=#{now} LIMIT 500")
    int expire(@Param("now") LocalDateTime now);
}
