package ai.neargo.shop.food.scenario;

import ai.neargo.shop.common.AuditMetaObjectHandler;
import ai.neargo.shop.realtime.RealtimeNotice;
import ai.neargo.shop.realtime.RealtimeSubscriber;
import ai.neargo.shop.realtime.core.RealtimeInboxAccess;
import ai.neargo.shop.realtime.core.RealtimeProperties;
import ai.neargo.shop.realtime.core.inbox.RealtimeInbox;
import ai.neargo.shop.realtime.core.mapper.RtInboxMapper;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.h2.jdbcx.JdbcDataSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

/** 真实的通用收件箱，单独一个 H2 库（线上它在服务库，和行业库不是一个）；广播出去的通知记在 {@link #sent}。 */
final class InboxFixture {
    final List<RealtimeNotice> sent = new ArrayList<>();
    final RealtimeProperties properties = new RealtimeProperties();
    final RealtimeInboxAccess port;
    final JdbcTemplate sql;

    InboxFixture(Clock clock) {
        var source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:inbox_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        sql = new JdbcTemplate(source);
        sql.execute("""
                CREATE TABLE rt_inbox (
                  id bigint NOT NULL AUTO_INCREMENT PRIMARY KEY, tenant_no varchar(32) NOT NULL DEFAULT 'MAIN',
                  inbox_no varchar(32) NOT NULL, notice_id varchar(64) NOT NULL, target_key varchar(80) NOT NULL,
                  biz_code varchar(32) NOT NULL, entity_no varchar(32) NOT NULL, store_no varchar(32) NOT NULL,
                  target_kind varchar(16) NOT NULL, target_ref varchar(64), client_codes varchar(200) NOT NULL,
                  payload varchar(4096) NOT NULL, level varchar(8) NOT NULL, occurred_at datetime(3) NOT NULL,
                  status varchar(16) NOT NULL, delivered_to varchar(64), lease_until datetime(3),
                  attempts int NOT NULL DEFAULT 0, result varchar(16), acked_at datetime(3),
                  expires_at datetime(3) NOT NULL, deleted tinyint NOT NULL DEFAULT 0, version int NOT NULL DEFAULT 0,
                  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP, created_by varchar(32),
                  updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP, updated_by varchar(32),
                  UNIQUE (inbox_no), UNIQUE (notice_id, target_key))""");
        properties.setEnabled(true);
        port = new RealtimeInboxAccess(new RealtimeInbox(mapper(source), local(clock)), sent::add, properties);
    }

    private static RtInboxMapper mapper(JdbcDataSource source) {
        try {
            var factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(source);
            var global = GlobalConfigUtils.defaults();
            global.setMetaObjectHandler(new AuditMetaObjectHandler());
            factory.setGlobalConfig(global);
            var sessions = factory.getObject();
            sessions.getConfiguration().addMapper(RtInboxMapper.class);
            return new SqlSessionTemplate(sessions).getMapper(RtInboxMapper.class);
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    /** 收件箱按系统时区记时间 */
    private static Clock local(Clock clock) {
        return new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneId.systemDefault();
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return clock.instant();
            }
        };
    }

    /** 换了版的端：连不上推送时来拉，内容与推送帧相同 */
    List<Map<String, Object>> pull(String client, String device, String biz, String... stations) {
        return port.pull(new RealtimeSubscriber(client, "E", "S", "U1", device, Set.of(stations)), Set.of(biz));
    }

    /** 换了版的端播完确认 */
    void played(Map<String, Object> message) {
        String no = (String) message.get("inboxNo");
        var row = port.find("E", "S", no).orElseThrow();
        if (!port.ack("E", "S", no, row.leaseToken(), "PLAYED")) throw new AssertionError("not acked " + no);
    }

    List<String> statuses() {
        return sql.queryForList("SELECT status FROM rt_inbox ORDER BY id", String.class);
    }
}
