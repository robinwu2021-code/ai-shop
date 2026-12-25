package ai.neargo.shop.member.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/** 预约触达的逐人进度：和发送记录同一张表 {@code mbr_reach_log}，一人一行 */
@Mapper
public interface ReachRecipientMapper extends ai.neargo.shop.common.config.MemberMarketingSqlMapper {
    @Insert("""
        <script>INSERT INTO mbr_reach_log(entity_no, member_no, task_no, scene, channel, outcome, tenant_no,
            created_at, updated_at, version, deleted)
        VALUES
        <foreach collection="members" item="member" separator=",">(#{entityNo}, #{member}, #{taskNo}, #{scene},
            'INBOX', 'PENDING', 'MAIN', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)</foreach></script>
        """)
    void insertCandidates(@Param("entityNo") String entityNo, @Param("taskNo") String taskNo,
                          @Param("scene") String scene, @Param("members") List<String> members);

    @Select("""
        SELECT member_no FROM mbr_reach_log
        WHERE task_no=#{taskNo} AND outcome='PENDING' AND deleted=0 ORDER BY member_no LIMIT 1
        """)
    String next(String taskNo);

    /** 跳过：只改结果 */
    @Update("""
        UPDATE mbr_reach_log SET outcome=#{outcome}, updated_at=CURRENT_TIMESTAMP
        WHERE task_no=#{taskNo} AND member_no=#{memberNo} AND outcome='PENDING'
        """)
    void skip(@Param("taskNo") String taskNo, @Param("memberNo") String memberNo,
              @Param("outcome") String outcome);

    /** 已发：补上触达号、通道与发送时刻 */
    @Update("""
        UPDATE mbr_reach_log SET outcome='SENT', reach_no=#{reachNo}, channel=#{channel}, sent_at=#{sentAt},
            updated_at=CURRENT_TIMESTAMP
        WHERE task_no=#{taskNo} AND member_no=#{memberNo} AND outcome='PENDING'
        """)
    void sent(@Param("taskNo") String taskNo, @Param("memberNo") String memberNo,
              @Param("reachNo") String reachNo, @Param("channel") String channel,
              @Param("sentAt") LocalDateTime sentAt);
}
