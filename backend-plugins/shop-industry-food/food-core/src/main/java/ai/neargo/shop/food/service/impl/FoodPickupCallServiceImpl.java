package ai.neargo.shop.food.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.food.dto.NoticeContracts;
import ai.neargo.shop.food.dto.PickupCallVO;
import ai.neargo.shop.food.entity.FnbCoreOrderBinding;
import ai.neargo.shop.food.entity.FnbNoticeRule;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.NoticeRuleMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.policy.OrderedSummary;
import ai.neargo.shop.food.service.FoodPickupCallService;
import ai.neargo.shop.food.service.support.NoticeTexts;
import ai.neargo.shop.food.service.support.PickupReadiness;
import ai.neargo.shop.food.service.support.PickupReadiness.State;
import ai.neargo.shop.realtime.RealtimeBiz;
import ai.neargo.shop.realtime.RealtimeClients;
import ai.neargo.shop.realtime.RealtimeMailbox;
import ai.neargo.shop.realtime.RealtimeNotice;
import ai.neargo.shop.realtime.RealtimeTarget;
import ai.neargo.shop.spi.product.CatalogPriceSourcePort;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import tools.jackson.databind.JsonNode;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * 外带叫号只投通用收件箱，不走旧的领取接口：没换版的端不会突然开始叫号。没有收件箱就不叫。
 */
public class FoodPickupCallServiceImpl implements FoodPickupCallService {
    /** 开始做、等叫、叫起、打包确认都不会让一单变得可取，也不会让它不用取 */
    private static final Set<String> IRRELEVANT = Set.of("START", "HOLD", "FIRE", "PACK_CONFIRMED");
    /** 忽略空格与横线后连着 5 位数字，当电话处理 */
    private static final Pattern PHONE = Pattern.compile("(?:\\d[\\s\\-－()（）+]*){5,}", Pattern.UNICODE_CHARACTER_CLASS);
    private static final int NAME_LIMIT = 32;

    /** 要读的几张表：批次、它对应的门店订单、叫号的规则 */
    public record Sources(OrderBatchMapper batches, CoreOrderBindingMapper bindings, NoticeRuleMapper rules) { }

    private final Sources sources;
    private final PickupReadiness readiness;
    private final Supplier<RealtimeMailbox> inbox;
    private final Supplier<CatalogPriceSourcePort> markets;
    private final Clock clock;

    public FoodPickupCallServiceImpl(Sources sources, PickupReadiness readiness, Supplier<RealtimeMailbox> inbox,
            Supplier<CatalogPriceSourcePort> markets, Clock clock) {
        this.sources = sources;
        this.readiness = readiness;
        this.inbox = inbox;
        this.markets = markets;
        this.clock = clock;
    }

    /** 出品、退菜有了动静：能取了就叫，取走或取消了就撤。失败抛出去由发件箱重试。 */
    void onEvent(OutboxEnvelope event, JsonNode payload) {
        boolean kitchen = "DINING_SERVICE_EVENT".equals(event.eventType());
        if (!kitchen && !"DINING_ORDER_CHANGED".equals(event.eventType())) return;
        String entity = text(payload, "entityNo"), store = text(payload, "storeNo"), no = text(payload, "batchNo");
        if (entity == null || store == null || no == null || !available()
                || kitchen && IRRELEVANT.contains(text(payload, "action"))) return;
        var batch = batch(entity, store, no);
        if (batch == null || !"PICKUP".equals(batch.getFulfillment())) return;
        var state = readiness.of(batch);
        if (state == State.COLLECTED || state == State.CANCELLED) withdraw(entity, store, no);
        // 店员已经手动叫过的不再自动叫；过了时效的事件由收件箱丢掉
        else if (state == State.READY && !inbox.get().exists(entity, store, prefix(no) + "M:"))
            for (var target : targets(entity, store, false))
                post(batch, target, prefix(no) + "A:", event.occurredAt() == null ? clock.instant() : event.occurredAt());
    }

    @Override
    public PickupCallVO call(String entity, String store, String batchNo, String key) {
        var batch = batch(entity, store, batchNo);
        if (batch == null) throw BizException.of(ErrorCode.NOT_FOUND);
        if (!"PICKUP".equals(batch.getFulfillment())) throw BizException.of(ErrorCode.CONFLICT);
        if (!available()) return result(batch, "INBOX_OFF");
        String call = prefix(batchNo) + "M:" + FoodCommandFingerprint.hash(key).substring(0, 8) + ":";
        if (inbox.get().exists(entity, store, call)) return result(batch, null);
        var state = readiness.of(batch);
        if (state != State.READY) return result(batch, state.name());
        // 前一次还没播的不要了，免得断线的设备连上后连叫两遍
        withdraw(entity, store, batchNo);
        for (var target : targets(entity, store, true)) post(batch, target, call, clock.instant());
        return result(batch, null);
    }

    @Override
    public void withdraw(String entity, String store, String batchNo) {
        if (available()) inbox.get().withdraw(entity, store, prefix(batchNo));
    }

    private boolean available() {
        var port = inbox.get();
        return port != null && port.enabled();
    }

    private record Target(RealtimeTarget to, String template, boolean voice) { }

    /**
     * 叫给谁：门店设过规则按启用的来；没设过给收银机、服务员机、叫号屏每一台。
     * 设过又全停用是不要自动叫，店员手动叫的照样叫给每一台。
     */
    private List<Target> targets(String entity, String store, boolean manual) {
        var saved = sources.rules().selectList(Wrappers.<FnbNoticeRule>lambdaQuery()
                .eq(FnbNoticeRule::getEntityNo, entity)
                .eq(FnbNoticeRule::getStoreNo, store)
                .eq(FnbNoticeRule::getEventType, NoticeContracts.PICKUP_CALL)
                .eq(FnbNoticeRule::getAction, "READY")
                .orderByAsc(FnbNoticeRule::getId));
        var enabled = saved.stream().filter(r -> Integer.valueOf(1).equals(r.getEnabled())).toList();
        if (enabled.isEmpty()) return !saved.isEmpty() && !manual ? List.of() : List.of(new Target(
                RealtimeTarget.store(), NoticeTexts.pickupCall(NoticeTexts.traditional(markets, entity, store)), true));
        return enabled.stream().map(r -> new Target(target(r), r.getTemplate(),
                Integer.valueOf(1).equals(r.getVoice()))).toList();
    }

    private static RealtimeTarget target(FnbNoticeRule rule) {
        if (!rule.getTargetRef().isEmpty()) return RealtimeTarget.devices(rule.getTargetRef());
        return RealtimeTarget.store("CASHIER".equals(rule.getTargetKind())
                ? RealtimeClients.CASHIER_POS : RealtimeClients.WAITER_POS);
    }

    private void post(FnbOrderBatch batch, Target target, String prefix, Instant at) {
        String name = name(batch), no = number(batch);
        boolean traditional = NoticeTexts.traditional(markets, batch.getEntityNo(), batch.getStoreNo());
        var payload = new LinkedHashMap<String, Object>();
        payload.put("text", text(target.template(), name, no, traditional));
        // 取餐号逐位念
        if (target.voice()) payload.put("voiceText", text(target.template(), name, String.join(" ", no.split("")), traditional));
        payload.put("eventType", NoticeContracts.PICKUP_CALL);
        payload.put("action", "READY");
        if (name != null) payload.put("callName", name);
        payload.put("callNo", no);
        payload.put("refs", List.of("BATCH:" + batch.getBatchNo()));
        inbox.get().post(new RealtimeNotice(RealtimeNotice.VERSION, prefix + FoodCommandFingerprint.hash(
                target.to().kind(), String.join(",", target.to().values()), String.join(",", target.to().clientCodes()))
                .substring(0, 8), RealtimeBiz.FOOD_PICKUP_CALL, "FOOD", batch.getEntityNo(), batch.getStoreNo(),
                target.to(), payload, at, null, RealtimeNotice.LEVEL_RING));
    }

    private static String text(String template, String name, String no, boolean traditional) {
        return FoodNoticeServiceImpl.render(template,
                Map.of("callName", name == null ? NoticeTexts.pickupNumber(no, traditional) : name, "callNo", no));
    }

    /** 下单时留的称呼；像电话的不念 */
    private static String name(FnbOrderBatch batch) {
        String name = OrderedSummary.read(batch.getFrozenRequest()).partyName();
        if (name == null || PHONE.matcher(name).find()) return null;
        name = name.strip();
        return name.length() > NAME_LIMIT ? name.substring(0, NAME_LIMIT) : name;
    }

    /** 门店订单号末四位，和店员手机、小票上看到的单号对得上；还没有门店订单的用批次号 */
    private String number(FnbOrderBatch batch) {
        var binding = DataScopeContext.executeWithoutScope(() -> sources.bindings().selectOne(
                Wrappers.<FnbCoreOrderBinding>lambdaQuery()
                        .eq(FnbCoreOrderBinding::getEntityNo, batch.getEntityNo())
                        .eq(FnbCoreOrderBinding::getBatchNo, batch.getBatchNo())));
        String no = binding == null || binding.getStoreOrderNo() == null ? batch.getBatchNo() : binding.getStoreOrderNo();
        return no.length() > 4 ? no.substring(no.length() - 4) : no;
    }

    private PickupCallVO result(FnbOrderBatch batch, String reason) {
        return new PickupCallVO(batch.getBatchNo(), reason == null, reason, name(batch), number(batch));
    }

    private FnbOrderBatch batch(String entity, String store, String no) {
        return DataScopeContext.executeWithoutScope(() -> sources.batches().selectOne(
                Wrappers.<FnbOrderBatch>lambdaQuery()
                        .eq(FnbOrderBatch::getEntityNo, entity)
                        .eq(FnbOrderBatch::getStoreNo, store)
                        .eq(FnbOrderBatch::getBatchNo, no)));
    }

    private static String prefix(String batchNo) {
        return "PC:" + batchNo + ":";
    }

    private static String text(JsonNode node, String field) {
        var value = node.get(field);
        return value == null || value.isNull() ? null : value.asString();
    }
}
