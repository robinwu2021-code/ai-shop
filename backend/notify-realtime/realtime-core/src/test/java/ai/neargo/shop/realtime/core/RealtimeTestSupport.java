package ai.neargo.shop.realtime.core;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.realtime.RealtimeAuthorizer;
import ai.neargo.shop.realtime.RealtimeBiz;
import ai.neargo.shop.realtime.RealtimeDeviceVerifier;
import ai.neargo.shop.realtime.RealtimeSessionVerifier;
import ai.neargo.shop.realtime.RealtimeSubscriber;
import ai.neargo.shop.realtime.core.inbox.RealtimeInbox;
import ai.neargo.shop.realtime.core.mapper.RtInboxMapper;

import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;

import java.io.IOException;
import java.sql.Connection;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import org.h2.jdbcx.JdbcDataSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** 核心测试的共用件：记帧的 emitter、可控的鉴权、H2 上的收件箱。 */
final class RealtimeTestSupport {

    private RealtimeTestSupport() {
    }

    /** 记下写出的每一帧；{@link #block} 可让写出卡住（测队满与写超时） */
    static final class CapturingEmitter extends SseEmitter {
        final List<String> names = new CopyOnWriteArrayList<>();
        final List<Object> data = new CopyOnWriteArrayList<>();
        volatile boolean completed;
        volatile CountDownLatch block;

        CapturingEmitter() {
            super(0L);
        }

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            var latch = block;
            if (latch != null) {
                try {
                    latch.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException(e);
                }
            }
            String name = null;
            Object payload = null;
            for (var part : builder.build()) {
                String text = String.valueOf(part.getData());
                for (String line : text.split("\n"))
                    if (line.startsWith("event:")) name = line.substring(6).trim();
                if (!(part.getData() instanceof String)) payload = part.getData();
            }
            names.add(name == null ? "heartbeat" : name);
            data.add(payload);
        }

        @Override
        public synchronized void complete() {
            completed = true;
        }

        @Override
        public synchronized void completeWithError(Throwable ex) {
            completed = true;
        }

        long count(String name) {
            return names.stream().filter(name::equals).count();
        }

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> frames(String name) {
            List<Map<String, Object>> out = new java.util.ArrayList<>();
            for (int i = 0; i < names.size(); i++)
                if (name.equals(names.get(i))) out.add((Map<String, Object>) data.get(i));
            return out;
        }
    }

    /** 鉴权替身：餐饮业务全给；{@link #valid} 控制重核结果 */
    static final class StubAccess extends RealtimeAccess {
        volatile boolean valid = true;

        StubAccess() {
            super(null, null, provider(RealtimeAuthorizer.class, new AllowFood()),
                    provider(RealtimeDeviceVerifier.class, null), provider(RealtimeSessionVerifier.class, null));
        }

        @Override
        public java.util.Optional<RealtimeSubscriber> revalidate(LoginUser user, String bearer, RealtimeSubscriber s) {
            return valid ? java.util.Optional.of(s) : java.util.Optional.empty();
        }
    }

    static final class AllowFood implements RealtimeAuthorizer {
        @Override
        public Set<String> bizCodes() {
            return Set.of(RealtimeBiz.FOOD_KITCHEN, RealtimeBiz.FOOD_STATION, RealtimeBiz.FOOD_QUEUE,
                    RealtimeBiz.FOOD_TABLE, RealtimeBiz.FOOD_NOTICE, RealtimeBiz.FOOD_VOICE,
                    RealtimeBiz.FOOD_REMINDER, RealtimeBiz.FOOD_STATION_CALL, RealtimeBiz.FOOD_PICKUP_CALL);
        }

        @Override
        public boolean allow(RealtimeSubscriber subscriber, String bizCode) {
            return true;
        }
    }

    static <T> org.springframework.beans.factory.ObjectProvider<T> provider(Class<T> type, T bean) {
        var beans = new DefaultListableBeanFactory();
        if (bean != null) beans.registerSingleton("bean", bean);
        return beans.getBeanProvider(type);
    }

    static RealtimeProperties properties() {
        var p = new RealtimeProperties();
        p.setEnabled(true);
        p.setHeartbeatSeconds(3600);
        p.setFallbackSeconds(3600);
        return p;
    }

    static LoginUser user(String userNo) {
        return LoginUser.merchantByUser(userNo, userNo);
    }

    static RealtimeSubscriber subscriber(String client, String store, String user, String device,
                                         Set<String> stations) {
        return new RealtimeSubscriber(client, "E1", store, user, device, stations);
    }

    /** H2（MySQL 模式）上建 rt_inbox，经 MyBatis-Plus 拿到真的 Mapper */
    static RtInboxMapper inboxMapper() throws Exception {
        var ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:rt" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        try (Connection c = ds.getConnection(); var st = c.createStatement()) {
            st.execute("""
                    CREATE TABLE rt_inbox (
                      id bigint NOT NULL AUTO_INCREMENT PRIMARY KEY,
                      tenant_no varchar(32) NOT NULL DEFAULT 'MAIN',
                      inbox_no varchar(32) NOT NULL, notice_id varchar(64) NOT NULL, target_key varchar(80) NOT NULL,
                      biz_code varchar(32) NOT NULL, entity_no varchar(32) NOT NULL, store_no varchar(32) NOT NULL,
                      target_kind varchar(16) NOT NULL, target_ref varchar(64), client_codes varchar(200) NOT NULL DEFAULT '',
                      payload varchar(4096) NOT NULL, level varchar(8) NOT NULL DEFAULT 'NORMAL',
                      occurred_at datetime(3) NOT NULL, status varchar(16) NOT NULL, delivered_to varchar(64),
                      lease_until datetime(3), attempts int NOT NULL DEFAULT 0, result varchar(16), acked_at datetime(3),
                      expires_at datetime(3) NOT NULL, deleted tinyint NOT NULL DEFAULT 0, version int NOT NULL DEFAULT 0,
                      created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP, created_by varchar(32),
                      updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP, updated_by varchar(32),
                      CONSTRAINT uk_rt_inbox_no UNIQUE (inbox_no),
                      CONSTRAINT uk_rt_inbox_target UNIQUE (notice_id, target_key))""");
        }
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(ds);
        var global = com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils.defaults();
        global.setMetaObjectHandler(new ai.neargo.shop.common.AuditMetaObjectHandler());
        factory.setGlobalConfig(global);
        var sessions = factory.getObject();
        sessions.getConfiguration().addMapper(RtInboxMapper.class);
        return new SqlSessionTemplate(sessions).getMapper(RtInboxMapper.class);
    }

    static RealtimeInbox inbox() throws Exception {
        return new RealtimeInbox(inboxMapper());
    }

    static void await(BooleanSupplier condition) throws InterruptedException {
        long end = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > end) throw new AssertionError("condition not met in time");
            Thread.sleep(10);
        }
    }

    /** 等一小会儿，确认「没有」发生 */
    static void settle() throws InterruptedException {
        Thread.sleep(150);
    }
}
