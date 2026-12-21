package ai.neargo.shop.realtime;

import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.event.AfterCommit;
import ai.neargo.shop.event.broker.BrokerMessage;
import ai.neargo.shop.event.broker.MessageBroker;

import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import tools.jackson.databind.json.JsonMapper;

/**
 * 统一发送工具：经消息中间件发（TDD-实时通知模块SSE §2.2，本期唯一的投递方式）。
 *
 * <p>用哪条 MQ 由 {@link RealtimeBrokerSource} 定：模块没开（默认）就什么也不发；
 * 开了但没配真 MQ（本机、测试）走进程内替身。
 */
@Component
public class MqRealtimeNotifier implements RealtimeNotifier {

    private static final Logger log = LoggerFactory.getLogger(MqRealtimeNotifier.class);
    static final JsonMapper JSON = JsonMapper.builder().build();

    private final RealtimeBrokerSource source;
    private final RealtimeNoticeRules rules = new RealtimeNoticeRules(RealtimeRegistry.standard());

    public MqRealtimeNotifier(RealtimeBrokerSource source) {
        this.source = source;
    }

    @Override
    public void send(RealtimeNotice notice) {
        if (!source.enabled()) return;
        try {
            RealtimeNotice n = rules.normalize(notice);
            var rejected = rules.check(n, Instant.now());
            if (rejected.isPresent()) {
                log.warn("realtime notice dropped biz={} noticeId={} reason={}", n.bizCode(), n.noticeId(),
                        rejected.get());
                return;
            }
            String payload = JSON.writeValueAsString(n);
            AfterCommit.run("realtime.send " + n.bizCode(), () -> publish(n, payload));
        } catch (RuntimeException e) {
            log.warn("realtime notice not sent biz={} cause={}", notice == null ? null : notice.bizCode(),
                    e.getClass().getSimpleName());
        }
    }

    private void publish(RealtimeNotice n, String payload) {
        MessageBroker mq = source.broker().orElse(null);
        if (mq == null) return;
        mq.publish(new BrokerMessage(BizKey.next(BizKey.EVENT), RealtimeMessages.AGGREGATE_TYPE, n.storeNo(),
                RealtimeMessages.EVENT_TYPE, payload));
    }
}
