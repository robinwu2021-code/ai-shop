package ai.neargo.shop.realtime.core;

import ai.neargo.shop.event.broker.BrokerSubscription;
import ai.neargo.shop.realtime.RealtimeBrokerSource;
import ai.neargo.shop.realtime.RealtimeMessages;
import ai.neargo.shop.realtime.RealtimeNotice;

import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 从 MQ 接收（本期唯一的接收方式）：每个实例一条广播订阅 {@code realtime-fanout}，收到交给 {@link RealtimeIngest}。
 * 模块没开不订阅；开了没配真 MQ 时订进程内替身（只支持单实例），见 {@link RealtimeBrokerSource}。
 */
@Component
public class RealtimeMqReceiver implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(RealtimeMqReceiver.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final RealtimeBrokerSource source;
    private final RealtimeIngest ingest;

    public RealtimeMqReceiver(RealtimeBrokerSource source, RealtimeIngest ingest) {
        this.source = source;
        this.ingest = ingest;
    }

    @Override
    public void afterSingletonsInstantiated() {
        var mq = source.broker().orElse(null);
        if (mq == null) return;
        if (source.inProcess())
            log.warn("realtime notices use the in-process MQ stand-in: single instance only (shop.events.transport != rabbitmq)");
        mq.subscribe(BrokerSubscription.broadcast(RealtimeMessages.SUBSCRIPTION, Set.of(RealtimeMessages.EVENT_TYPE)),
                message -> handle(message.payload()));
    }

    void handle(String payload) {
        RealtimeNotice notice;
        try {
            notice = JSON.readValue(payload, RealtimeNotice.class);
        } catch (JacksonException malformed) {
            log.warn("realtime notice unreadable: {}", malformed.getClass().getSimpleName());
            return;
        }
        ingest.receive(notice);
    }
}
