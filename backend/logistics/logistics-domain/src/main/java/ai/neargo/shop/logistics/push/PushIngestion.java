package ai.neargo.shop.logistics.push;

import ai.neargo.shop.common.config.AbsentTables;
import ai.neargo.shop.common.config.PlatformJdbcConfiguration;
import org.springframework.beans.factory.annotation.Qualifier;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.logistics.capability.PushReceiver;
import ai.neargo.shop.logistics.domain.WaybillProgress;
import ai.neargo.shop.logistics.domain.WaybillStatus;
import ai.neargo.shop.logistics.entity.LgsWaybill;
import ai.neargo.shop.logistics.entity.LgsKd100SubAttempt;
import ai.neargo.shop.logistics.mapper.LogisticsMappers.WaybillMapper;
import ai.neargo.shop.logistics.registration.ChannelSubscriptionStore;
import ai.neargo.shop.logistics.registration.Kd100AttemptStore;
import ai.neargo.shop.logistics.routing.ChannelRouter;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import ai.neargo.shop.spi.logistics.ShipmentSourcePort;
import java.util.Objects;
import ai.neargo.shop.logistics.domain.WaybillSourceIdentity;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * 渠道推来的轨迹入库（TDD-物流模块 M4，AC3 / AC4）。
 *
 * <p>本类只管「这条推送属于哪张运单、渠道说了什么额外的事（纠正承运商、停止跟踪）」；
 * 节点、状态、事件、清手机号、判换 token 都在 {@link WaybillProgress} —— 与读时校正、补偿作业同一份规矩。
 */
@Component
public class PushIngestion {

    private static final Logger log = LoggerFactory.getLogger(PushIngestion.class);

    /** 每个渠道上线后的第一条<b>验签通过的</b>真推送原文整条落日志 —— 文档与真实报文对不上时，它就是改解析的依据 */
    private final Set<String> firstSeen = ConcurrentHashMap.newKeySet();

    public enum Outcome { ACCEPTED, REJECTED, UNKNOWN_WAYBILL }

    private final WaybillMapper waybills;
    private final ChannelRouter router;
    private final WaybillProgress progress;
    private final LongSupplier clock;
    private ShipmentSourcePort source;
    private Kd100AttemptStore kd100Attempts;
    private ChannelSubscriptionStore channelSubscriptions;
    private JdbcTemplate auditDb;

    @Autowired(required = false)
    public void setKd100Attempts(Kd100AttemptStore kd100Attempts) { this.kd100Attempts = kd100Attempts; }

    @Autowired(required = false)
    public void setChannelSubscriptions(ChannelSubscriptionStore channelSubscriptions) {
        this.channelSubscriptions = channelSubscriptions;
    }

    @Autowired(required = false)
    public void setAuditDb(@Qualifier(PlatformJdbcConfiguration.LOGISTICS_JDBC_TEMPLATE) JdbcTemplate auditDb) {
        // 推送留痕表没建时不留痕，推送照常处理
        this.auditDb = AbsentTables.present(auditDb, "lgs_push_event") ? auditDb : null;
    }

    @Autowired
    public void setShipmentSourcePort(ShipmentSourcePort source) { this.source = source; }

    @Autowired
    public PushIngestion(WaybillMapper waybills, ChannelRouter router, WaybillProgress progress) {
        this(waybills, router, progress, System::currentTimeMillis);
    }

    PushIngestion(WaybillMapper waybills, ChannelRouter router, WaybillProgress progress, LongSupplier clock) {
        this.waybills = waybills;
        this.router = router;
        this.progress = progress;
        this.clock = clock;
    }

    /**
     * 第一条<b>验签通过的</b>推送原文（截断）。2026-10-09 上线时第一条记录被我自己打的探测请求占掉了 ——
     * 所以只在验签通过后才记。
     */
    void logFirst(String channel, String raw) {
        if (firstSeen.add(channel)) {
            log.info("[lgs-push-first] {} 第一条推送原文：{}", channel,
                    raw == null ? "" : (raw.length() > 2000 ? raw.substring(0, 2000) + "…" : raw));
        }
    }

    @Transactional(transactionManager = ModuleDataSources.LOGISTICS_TX_MANAGER, isolation = Isolation.READ_COMMITTED)
    public Outcome ingest(String channel, PushReceiver.Parsed p, String raw) {
        if (!p.verified()) {
            log.warn("[lgs-push] {} 验签失败，丢弃", channel);
            return Outcome.REJECTED;
        }
        logFirst(channel, raw);
        String auditNo = audit(channel, p, raw);
        LgsKd100SubAttempt attempt = null;
        LgsWaybill w;
        if ("kuaidi100".equals(channel) && p.callbackId() != null && !p.callbackId().isBlank()) {
            attempt = kd100Attempts == null ? null : kd100Attempts.byCallbackId(p.callbackId()).orElse(null);
            w = attempt == null ? null : waybills.selectOne(Wrappers.<LgsWaybill>query()
                    .eq("shipment_no", attempt.getShipmentNo()).last("LIMIT 1"));
            if (w == null || !Objects.equals(attempt.getIdentityKey(), ChannelSubscriptionStore.identityKey(w))
                    || !Objects.equals(attempt.getWaybillNo(), p.waybillNo())
                    || !Objects.equals(w.getWaybillNo(), p.waybillNo()))
                return audited(auditNo, Outcome.UNKNOWN_WAYBILL, null);
        } else {
            w = waybills.selectOne(Wrappers.<LgsWaybill>query()
                    .eq("waybill_no", p.waybillNo()).eq("sub_channel", channel)
                    .ne("status", WaybillStatus.CANCELLED).orderByDesc("id").last("limit 1"));
            // New shipments always receive a callbackId. A bare legacy callback cannot claim a newer order.
            if (w != null && w.getSourceShipmentNo() != null && "kuaidi100".equals(channel)) {
                return audited(auditNo, Outcome.UNKNOWN_WAYBILL, null);
            }
        }
        if (w == null) {
            log.warn("[lgs-push] {} 推来的单号 {} 找不到（或不是在这家订阅的），丢弃", channel, p.waybillNo());
            return audited(auditNo, Outcome.UNKNOWN_WAYBILL, null);
        }
        if (w.getSourceShipmentNo() != null && (source == null
                || !WaybillSourceIdentity.matches(w, source.identityOf(w.getBizRef()).orElse(null)))) {
            return audited(auditNo, Outcome.UNKNOWN_WAYBILL, w);
        }
        String incomingCarrier = router.carrierOf(channel, p.channelCarrierCode()).orElse(null);
        if (incomingCarrier == null || !Objects.equals(incomingCarrier, w.getCarrier())) {
            String correctedFrom = p.correctedFrom() == null ? null
                    : router.carrierOf(channel, p.correctedFrom()).orElse(null);
            if (incomingCarrier == null || !Objects.equals(w.getCarrier(), correctedFrom)) {
                return audited(auditNo, Outcome.UNKNOWN_WAYBILL, w);
            }
        }
        LgsWaybill patch = LgsWaybill.patch(w.getId());
        if (p.correctedFrom() != null) {
            router.carrierOf(channel, p.channelCarrierCode()).filter(c -> !c.equals(w.getCarrier())).ifPresent(c -> {
                log.info("[lgs-push] {} 渠道把承运商从 {} 纠正为 {}", w.getShipmentNo(), w.getCarrier(), c);
                patch.setCarrierCorrectedFrom(w.getCarrierCorrectedFrom() == null
                        ? w.getCarrier() : w.getCarrierCorrectedFrom());
                patch.setCarrier(c);
            });
        }
        if (p.trackingEnded() && !LgsWaybill.SUB_ENDED.equals(w.getSubState())) {
            patch.setSubState(LgsWaybill.SUB_ENDED);
            if (attempt != null && kd100Attempts != null) kd100Attempts.markTerminal(attempt.getId(), clock.getAsLong());
        }
        progress.apply(w, p.trace(), channel, "PUSH", patch, clock.getAsLong());
        if (p.trackingEnded() && attempt != null && channelSubscriptions != null) {
            String identity = ChannelSubscriptionStore.identityKey(w);
            var row = channelSubscriptions.find(w.getShipmentNo(), identity, "kuaidi100");
            if (row != null) channelSubscriptions.mark(w.getShipmentNo(), identity, "kuaidi100",
                    "ENDED", row.getRef(), null);
        }
        return audited(auditNo, Outcome.ACCEPTED, w);
    }

    private String audit(String channel, PushReceiver.Parsed push, String raw) {
        if (auditDb == null) return null;
        String id = UUID.randomUUID().toString();
        auditDb.update("INSERT INTO lgs_push_event "
                        + "(event_no,channel,callback_id,push_status,waybill_no,payload,outcome,received_at) "
                        + "VALUES (?,?,?,?,?,?,'RECEIVED',CURRENT_TIMESTAMP)",
                id, channel, push.callbackId(), push.pushStatus(), push.waybillNo(), raw == null ? "" : raw);
        return id;
    }

    private Outcome audited(String auditNo, Outcome outcome, LgsWaybill waybill) {
        if (auditNo != null) auditDb.update("UPDATE lgs_push_event SET outcome=?,shipment_no=? WHERE event_no=?",
                outcome.name(), waybill == null ? null : waybill.getShipmentNo(), auditNo);
        return outcome;
    }
}
