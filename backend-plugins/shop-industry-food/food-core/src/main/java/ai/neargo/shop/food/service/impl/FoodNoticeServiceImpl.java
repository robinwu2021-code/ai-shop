package ai.neargo.shop.food.service.impl;

import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.food.service.support.NoticeInbox;
import ai.neargo.shop.food.service.support.NoticeTexts;
import ai.neargo.shop.food.service.support.PrepayDiningBatches;
import ai.neargo.shop.spi.product.CatalogPriceSourcePort;
import ai.neargo.shop.realtime.RealtimeBiz;
import ai.neargo.shop.realtime.RealtimeClients;
import ai.neargo.shop.realtime.RealtimeNotice;
import ai.neargo.shop.realtime.RealtimeNotifier;
import ai.neargo.shop.realtime.RealtimeTarget;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.food.dto.NoticeContracts;
import ai.neargo.shop.food.dto.NoticeContracts.AckReq;
import ai.neargo.shop.food.dto.NoticeContracts.NoticeVO;
import ai.neargo.shop.food.dto.NoticeContracts.RuleReq;
import ai.neargo.shop.food.dto.NoticeContracts.RuleVO;
import ai.neargo.shop.food.entity.FnbNoticeDelivery;
import ai.neargo.shop.food.entity.FnbNoticeRule;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbTable;
import ai.neargo.shop.food.entity.FnbTableOccupancy;
import ai.neargo.shop.food.mapper.FoodKdsMapper;
import ai.neargo.shop.food.mapper.FoodMappers.NoticeDeliveryMapper;
import ai.neargo.shop.food.mapper.FoodMappers.NoticeRuleMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.service.FoodNoticeService;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 门店通知（TDD-餐饮点餐事件与旁路 P4）。规则、待播都在行业库，写都走行业库事务。
 *
 * <ul>
 *   <li>事件来时按本店启用的规则各生成一条待播；同一事件同一目标只一条（唯一键），发件箱重投不会播两遍；
 *       事件发生已超过 {@link #TTL} 才投到的不再生成——过时的「请上菜」播出来只会添乱。</li>
 *   <li>设备领取：先把本店过期的标成过期，再领该它播的；领到的带 {@value #LEASE_SECONDS} 秒租约，
 *       租约过了没确认（设备掉线）别的设备可以再领。</li>
 *   <li>谁领什么：工位通知给订了这个工位的厨显；收银、服务员通知指定设备号的给那台，
 *       没指定的分别给收银机（{@code OFFLINE_POS}）与点单屏（{@code ORDER_SCREEN}）里先来领的一台。</li>
 * </ul>
 *
 * <p>通用收件箱开着时（{@link #setInbox}）新提醒投到收件箱，领取、确认、过期都以它为准；上面这几条是待播表的规则，
 * 收件箱没开、或独立部署没有收件箱时照旧用它。
 */
public class FoodNoticeServiceImpl implements FoodNoticeService {
    static final Duration TTL = Duration.ofMinutes(10);
    static final long LEASE_SECONDS = 30;
    private static final int CLAIM_LIMIT = 10;
    private static final String MAIN = "MAIN";
    private static final String ACCEPTED = "DINING_ORDER_ACCEPTED";
    private static final String EXCEPTION = "FOOD_ORDER_EXCEPTION";
    private static final String SETTLEMENT = "DINING_SETTLEMENT_CHANGED";
    private static final String CHECK_CHANGED = "FOOD_CHECK_CHANGED";
    /** 菜从一张帐单搬到另一张：两张各发一条事件，搬去的那张带 {@code moved} */
    private static final Set<String> MOVES = Set.of("CHECK_MERGE", "CHECK_LINE_SPLIT", "MOVE_LINES", "MOVE_BATCH");
    private static final Pattern FIELD = Pattern.compile("\\{([A-Za-z0-9_]+)}");
    /** 不指定设备时，收银、服务员通知分别由哪类设备领。 */
    private static final Map<String, String> ANY_DEVICE = Map.of("CASHIER", "OFFLINE_POS", "WAITER", "ORDER_SCREEN");

    /** 算桌号要读的三张表，只读。 */
    public record Places(TableOccupancyMapper occupancies, TableMapper tables, OrderBatchMapper batches) {}

    private final NoticeRuleMapper rules;
    private final NoticeDeliveryMapper deliveries;
    private final FoodKdsMapper devices;
    private final Places places;
    private final ObjectMapper json;
    private final TransactionTemplate industry;
    private final Clock clock;
    private RealtimeNotifier realtime;
    private Supplier<CatalogPriceSourcePort> markets = () -> null;
    private NoticeInbox inbox = new NoticeInbox(() -> null);
    private FoodPickupCallServiceImpl pickups;

    /** 实时通知（TDD-实时通知模块SSE §9 第二步）：生成待播后唤醒该领的设备来领；不设时只靠设备轮询 */
    public void setRealtime(RealtimeNotifier realtime) {
        this.realtime = realtime;
    }

    /** 通用收件箱（TDD-餐饮外带叫号与播报改用收件箱）：开着时提醒投到那里，待播表只领完剩下的；不设或没开时只用待播表 */
    public void setInbox(NoticeInbox inbox) {
        this.inbox = inbox;
    }

    /** 外带备齐叫号；不设就不叫 */
    public void setPickups(FoodPickupCallServiceImpl pickups) {
        this.pickups = pickups;
    }

    /** 自带文案用简体还是繁体，按门店所属主体的市场定；不设时用简体 */
    public void setMarkets(Supplier<CatalogPriceSourcePort> markets) {
        this.markets = markets;
    }

    public FoodNoticeServiceImpl(NoticeRuleMapper rules, NoticeDeliveryMapper deliveries, FoodKdsMapper devices,
            Places places, ObjectMapper json, PlatformTransactionManager industry, Clock clock) {
        this.rules = rules;
        this.deliveries = deliveries;
        this.devices = devices;
        this.places = places;
        this.json = json;
        this.industry = new TransactionTemplate(industry);
        this.clock = clock;
    }

    @Override
    public List<RuleVO> rules(String entity, String store) {
        return rules.selectList(Wrappers.<FnbNoticeRule>lambdaQuery()
                        .eq(FnbNoticeRule::getEntityNo, entity)
                        .eq(FnbNoticeRule::getStoreNo, store)
                        .orderByAsc(FnbNoticeRule::getId))
                .stream().map(FoodNoticeServiceImpl::rule).toList();
    }

    @Override
    public RuleVO saveRule(String entity, String store, String actor, RuleReq req) {
        if (!NoticeContracts.RULE_TYPES.contains(req.eventType())
                || !NoticeContracts.TARGET_KINDS.contains(req.targetKind())) bad();
        String ref = req.targetRef() == null ? "" : req.targetRef().trim();
        if ("STATION".equals(req.targetKind())
                && (ref.isEmpty() || NoticeContracts.PICKUP_CALL.equals(req.eventType()))) bad();
        return write(() -> {
            var current = rules.selectOne(Wrappers.<FnbNoticeRule>lambdaQuery()
                    .eq(FnbNoticeRule::getEntityNo, entity)
                    .eq(FnbNoticeRule::getStoreNo, store)
                    .eq(FnbNoticeRule::getEventType, req.eventType())
                    .eq(FnbNoticeRule::getAction, req.action())
                    .eq(FnbNoticeRule::getTargetKind, req.targetKind())
                    .eq(FnbNoticeRule::getTargetRef, ref));
            if (current == null) {
                if (req.version() != 0) conflict();
                var row = new FnbNoticeRule();
                row.setTenantNo(MAIN);
                row.setEntityNo(entity);
                row.setStoreNo(store);
                row.setEventType(req.eventType());
                row.setAction(req.action());
                row.setTargetKind(req.targetKind());
                row.setTargetRef(ref);
                row.setTemplate(req.template());
                row.setVoice(req.voice() ? 1 : 0);
                row.setEnabled(req.enabled() ? 1 : 0);
                row.setVersion(0L);
                row.setDeleted(0);
                row.setCreatedBy(actor);
                row.setUpdatedBy(actor);
                rules.insert(row);
            } else {
                if (current.getVersion() != req.version()) conflict();
                int changed = rules.update(null, Wrappers.<FnbNoticeRule>lambdaUpdate()
                        .set(FnbNoticeRule::getTemplate, req.template())
                        .set(FnbNoticeRule::getVoice, req.voice() ? 1 : 0)
                        .set(FnbNoticeRule::getEnabled, req.enabled() ? 1 : 0)
                        .set(FnbNoticeRule::getUpdatedBy, actor)
                        .setSql("version=version+1")
                        .eq(FnbNoticeRule::getId, current.getId())
                        .eq(FnbNoticeRule::getVersion, req.version()));
                if (changed != 1) conflict();
            }
            return rule(rules.selectOne(Wrappers.<FnbNoticeRule>lambdaQuery()
                    .eq(FnbNoticeRule::getEntityNo, entity)
                    .eq(FnbNoticeRule::getStoreNo, store)
                    .eq(FnbNoticeRule::getEventType, req.eventType())
                    .eq(FnbNoticeRule::getAction, req.action())
                    .eq(FnbNoticeRule::getTargetKind, req.targetKind())
                    .eq(FnbNoticeRule::getTargetRef, ref)));
        });
    }

    /**
     * 消费者收到一条事件：按本店启用的规则生成待播，返回新生成的条数（重投时已有的不算）。
     * 每条各自一个事务：一条撞了唯一键（重投）不影响别的目标。
     */
    @Override
    public int ingest(OutboxEnvelope event) {
        if (!NoticeContracts.EVENT_TYPES.contains(event.eventType()) || event.eventNo() == null) return 0;
        JsonNode payload = json.readTree(event.payload());
        int created = remind(event, payload);
        if (pickups != null) pickups.onEvent(event, payload);
        return created;
    }

    private int remind(OutboxEnvelope event, JsonNode payload) {
        if (EXCEPTION.equals(event.eventType()) && "HANDLED".equals(text(payload, "action"))) withdraw(payload);
        Instant now = clock.instant();
        Instant happened = event.occurredAt() == null ? now : event.occurredAt();
        Instant expires = happened.plus(TTL);
        if (!expires.isAfter(now)) return 0;
        String entity = text(payload, "entityNo"), store = text(payload, "storeNo");
        if (entity == null || store == null) return 0;
        String action = ACCEPTED.equals(event.eventType()) ? "ACCEPTED" : text(payload, "action");
        if (action == null) return 0;
        // 一次操作只提醒一次，说搬去的那桌
        if (CHECK_CHANGED.equals(event.eventType()) && MOVES.contains(action) && !payload.path("moved").isObject())
            return 0;
        var matched = rules.selectList(Wrappers.<FnbNoticeRule>lambdaQuery()
                .eq(FnbNoticeRule::getEntityNo, entity)
                .eq(FnbNoticeRule::getStoreNo, store)
                .eq(FnbNoticeRule::getEventType, event.eventType())
                .eq(FnbNoticeRule::getAction, action)
                .eq(FnbNoticeRule::getEnabled, 1)
                .orderByAsc(FnbNoticeRule::getId));
        if (matched.isEmpty()) matched = defaultRule(entity, store, event.eventType(), action);
        if (matched.isEmpty()) return 0;
        // 先付、外带的结帐单没有帐单可重新打开，默认的「结帐已取消」不播；门店自己设的规则照播
        if (matched.getFirst().getId() == null && SETTLEMENT.equals(event.eventType())
                && text(payload, "checkNo") == null) return 0;
        var fields = fields(entity, payload);
        if (matched.getFirst().getId() == null || EXCEPTION.equals(event.eventType())) {
            boolean traditional = traditional(entity, store);
            fields.put("kindText", NoticeTexts.exception(fields.get("kind"), traditional));
            if (matched.getFirst().getId() == null)
                matched.forEach(r -> r.setTemplate(NoticeTexts.byDefault(event.eventType(), action, traditional)));
        }
        if (fields.get("tableLabel").isEmpty()) {
            // 自取、外送没有桌：默认的「请上菜」不用播；其余照播，文案（门店自己写的也一样）去掉桌号
            if (matched.getFirst().getId() == null && "READY".equals(action)) return 0;
            matched.forEach(r -> r.setTemplate(NoticeTexts.withoutTable(r.getTemplate())));
        }
        // 异常的提醒记异常编号，处理后才找得到；其余记事件编号
        String source = EXCEPTION.equals(event.eventType()) && "OPENED".equals(action)
                ? exceptionSource(payload) : source(event);
        int created = 0;
        for (var rule : matched) {
            var row = new FnbNoticeDelivery();
            row.setTenantNo(MAIN);
            row.setEntityNo(entity);
            row.setDeliveryNo(BizKey.next("FNTC"));
            row.setStoreNo(store);
            row.setSourceEventNo(source);
            row.setTargetKind(rule.getTargetKind());
            row.setTargetRef(rule.getTargetRef());
            row.setText(render(rule.getTemplate(), fields));
            row.setVoice(rule.getVoice());
            row.setStatus("PENDING");
            row.setExpiresAt(UtcTime.of(expires));
            row.setVersion(0L);
            row.setDeleted(0);
            row.setCreatedBy("SYSTEM");
            row.setUpdatedBy("SYSTEM");
            if (inbox.enabled()) {
                if (toInbox(row, event.eventType(), action, happened)) {
                    created++;
                    wake(row);
                }
                continue;
            }
            try {
                industry.executeWithoutResult(status -> deliveries.insert(row));
                created++;
                wake(row);
            } catch (DuplicateKeyException replay) {
                // 同一事件同一目标已生成过（发件箱重投）：不再多一条
            }
        }
        return created;
    }

    private boolean toInbox(FnbNoticeDelivery row, String eventType, String action, Instant happened) {
        // 打开收件箱之前已经写进待播表的，重投时不再投一份
        if (deliveries.exists(Wrappers.<FnbNoticeDelivery>lambdaQuery()
                .eq(FnbNoticeDelivery::getEntityNo, row.getEntityNo())
                .eq(FnbNoticeDelivery::getStoreNo, row.getStoreNo())
                .eq(FnbNoticeDelivery::getSourceEventNo, row.getSourceEventNo())
                .eq(FnbNoticeDelivery::getTargetKind, row.getTargetKind())
                .eq(FnbNoticeDelivery::getTargetRef, row.getTargetRef()))) return false;
        return inbox.post(row.getEntityNo(), row.getStoreNo(), row.getSourceEventNo(),
                new NoticeInbox.Audience(row.getTargetKind(), row.getTargetRef()),
                new NoticeInbox.Content(row.getText(), Integer.valueOf(1).equals(row.getVoice()), eventType, action),
                happened);
    }

    /** 异常处理完了，还没播完的提醒不再播；同一异常的两条事件在同一条流里，不会先收到处理后收到打开。 */
    private void withdraw(JsonNode payload) {
        industry.executeWithoutResult(status -> deliveries.update(null, Wrappers.<FnbNoticeDelivery>lambdaUpdate()
                .set(FnbNoticeDelivery::getStatus, "EXPIRED")
                .setSql("version=version+1")
                .eq(FnbNoticeDelivery::getEntityNo, text(payload, "entityNo"))
                .eq(FnbNoticeDelivery::getStoreNo, text(payload, "storeNo"))
                .eq(FnbNoticeDelivery::getSourceEventNo, exceptionSource(payload))
                .in(FnbNoticeDelivery::getStatus, "PENDING", "CLAIMED")));
        if (inbox.enabled())
            inbox.withdraw(text(payload, "entityNo"), text(payload, "storeNo"), exceptionSource(payload));
    }

    private static String exceptionSource(JsonNode payload) {
        String round = text(payload, "round");
        return EXCEPTION + ":" + text(payload, "exceptionNo")
                + (round == null || "0".equals(round) ? "" : ":" + round);
    }

    /** 门店没为这件事设过规则时的默认提醒，订单异常服务员与收银都提醒；设过又停用的照它的，不提醒。 */
    private List<FnbNoticeRule> defaultRule(String entity, String store, String eventType, String action) {
        if (NoticeTexts.byDefault(eventType, action, false) == null
                || rules.selectCount(Wrappers.<FnbNoticeRule>lambdaQuery()
                .eq(FnbNoticeRule::getEntityNo, entity)
                .eq(FnbNoticeRule::getStoreNo, store)
                .eq(FnbNoticeRule::getEventType, eventType)
                .eq(FnbNoticeRule::getAction, action)) > 0) return List.of();
        return EXCEPTION.equals(eventType) ? List.of(toAnyone("WAITER"), toAnyone("CASHIER"))
                : List.of(toAnyone("WAITER"));
    }

    private static FnbNoticeRule toAnyone(String targetKind) {
        var rule = new FnbNoticeRule();
        rule.setTargetKind(targetKind);
        rule.setTargetRef("");
        rule.setVoice(1);
        return rule;
    }

    private boolean traditional(String entity, String store) {
        return NoticeTexts.traditional(markets, entity, store);
    }

    /** 设备来领时只清它那一家店的；没有设备来领的店靠这里收尾。先取编号再改，不长时间锁表。 */
    @Override
    public int expire(int limit) {
        LocalDateTime now = UtcTime.now(clock);
        return industry.execute(status -> {
            var ids = deliveries.selectList(Wrappers.<FnbNoticeDelivery>lambdaQuery()
                            .select(FnbNoticeDelivery::getId)
                            .in(FnbNoticeDelivery::getStatus, "PENDING", "CLAIMED")
                            .le(FnbNoticeDelivery::getExpiresAt, now)
                            .orderByAsc(FnbNoticeDelivery::getId)
                            .last("LIMIT " + Math.max(1, limit)))
                    .stream().map(FnbNoticeDelivery::getId).toList();
            return ids.isEmpty() ? 0 : deliveries.update(null, Wrappers.<FnbNoticeDelivery>lambdaUpdate()
                    .set(FnbNoticeDelivery::getStatus, "EXPIRED")
                    .setSql("version=version+1")
                    .in(FnbNoticeDelivery::getId, ids)
                    .in(FnbNoticeDelivery::getStatus, "PENDING", "CLAIMED"));
        });
    }

    /** 来源事件号带上事件类型（{@code 类型:编号}），领取时告诉设备是哪种通知；列宽 64，放不下就只存编号。 */
    private static String source(OutboxEnvelope event) {
        String typed = event.eventType() + ":" + event.eventNo();
        return typed.length() > 64 ? event.eventNo() : typed;
    }

    private static String eventType(String source) {
        int colon = source == null ? -1 : source.indexOf(':');
        String type = colon < 0 ? null : source.substring(0, colon);
        return type != null && NoticeContracts.EVENT_TYPES.contains(type) ? type : null;
    }

    @Override
    public List<NoticeVO> claim(String entity, String store, String actor, String deviceNo) {
        var device = devices.device(entity, store, deviceNo, false);
        if (device == null || !"ACTIVE".equals(device.status())) forbidden();
        List<String> stations = new ArrayList<>();
        if ("KDS".equals(device.deviceType())) {
            var sub = devices.subscription(entity, store, deviceNo, false);
            if (sub != null) for (var n : json.readTree(sub.stations())) stations.add(n.asString());
        }
        String anyKind = ANY_DEVICE.entrySet().stream()
                .filter(e -> e.getValue().equals(device.deviceType())).map(Map.Entry::getKey)
                .findFirst().orElse(null);
        var claimed = new ArrayList<>(claimDeliveries(entity, store, actor, deviceNo, anyKind, stations));
        if (inbox.enabled() && claimed.size() < CLAIM_LIMIT)
            claimed.addAll(inbox.claim(entity, store, actor, deviceNo, device.deviceType(), Set.copyOf(stations),
                    CLAIM_LIMIT - claimed.size()));
        return claimed;
    }

    private List<NoticeVO> claimDeliveries(String entity, String store, String actor, String deviceNo,
            String anyKind, List<String> stations) {
        return write(() -> {
            LocalDateTime now = UtcTime.now(clock);
            deliveries.update(null, Wrappers.<FnbNoticeDelivery>lambdaUpdate()
                    .set(FnbNoticeDelivery::getStatus, "EXPIRED")
                    .setSql("version=version+1")
                    .eq(FnbNoticeDelivery::getEntityNo, entity)
                    .eq(FnbNoticeDelivery::getStoreNo, store)
                    .in(FnbNoticeDelivery::getStatus, "PENDING", "CLAIMED")
                    .le(FnbNoticeDelivery::getExpiresAt, now));
            var candidates = deliveries.selectList(Wrappers.<FnbNoticeDelivery>lambdaQuery()
                    .eq(FnbNoticeDelivery::getEntityNo, entity)
                    .eq(FnbNoticeDelivery::getStoreNo, store)
                    .gt(FnbNoticeDelivery::getExpiresAt, now)
                    .and(w -> w.eq(FnbNoticeDelivery::getStatus, "PENDING")
                            .or(x -> x.eq(FnbNoticeDelivery::getStatus, "CLAIMED")
                                    .le(FnbNoticeDelivery::getLeaseUntil, now)))
                    .and(w -> {
                        w.in(FnbNoticeDelivery::getTargetKind, ANY_DEVICE.keySet())
                                .eq(FnbNoticeDelivery::getTargetRef, deviceNo);
                        if (anyKind != null)
                            w.or(x -> x.eq(FnbNoticeDelivery::getTargetKind, anyKind)
                                    .eq(FnbNoticeDelivery::getTargetRef, ""));
                        if (!stations.isEmpty())
                            w.or(x -> x.eq(FnbNoticeDelivery::getTargetKind, "STATION")
                                    .in(FnbNoticeDelivery::getTargetRef, stations));
                    })
                    .orderByAsc(FnbNoticeDelivery::getId)
                    .last("LIMIT " + CLAIM_LIMIT));
            var claimed = new ArrayList<NoticeVO>();
            LocalDateTime until = now.plusSeconds(LEASE_SECONDS);
            for (var row : candidates) {
                String token = UUID.randomUUID().toString();
                int changed = deliveries.update(null, Wrappers.<FnbNoticeDelivery>lambdaUpdate()
                        .set(FnbNoticeDelivery::getStatus, "CLAIMED")
                        .set(FnbNoticeDelivery::getLeaseToken, token)
                        .set(FnbNoticeDelivery::getLeaseUntil, until)
                        .set(FnbNoticeDelivery::getClaimDeviceNo, deviceNo)
                        .set(FnbNoticeDelivery::getUpdatedBy, actor)
                        .setSql("version=version+1")
                        .eq(FnbNoticeDelivery::getId, row.getId())
                        .eq(FnbNoticeDelivery::getVersion, row.getVersion()));
                // 0 行：另一台设备同时领走了，让给它
                if (changed == 1) claimed.add(notice(deliveries.selectById(row.getId())));
            }
            return claimed;
        });
    }

    @Override
    public NoticeVO acknowledge(String entity, String store, String actor, AckReq req) {
        NoticeVO delivered = acknowledgeDelivery(entity, store, actor, req);
        if (delivered != null) return delivered;
        if (!inbox.enabled()) throw BizException.of(ErrorCode.NOT_FOUND);
        return inbox.acknowledge(entity, store, req);
    }

    /** 待播表里没有这一条回空 */
    private NoticeVO acknowledgeDelivery(String entity, String store, String actor, AckReq req) {
        return write(() -> {
            var row = deliveries.selectOne(Wrappers.<FnbNoticeDelivery>lambdaQuery()
                    .eq(FnbNoticeDelivery::getEntityNo, entity)
                    .eq(FnbNoticeDelivery::getStoreNo, store)
                    .eq(FnbNoticeDelivery::getDeliveryNo, req.deliveryNo()));
            if (row == null) return null;
            if (!req.leaseToken().equals(row.getLeaseToken())) conflict();
            if ("DONE".equals(row.getStatus())) {
                if (!req.result().equals(row.getResult())) conflict();
                return notice(row);
            }
            if (!"CLAIMED".equals(row.getStatus())
                    || row.getLeaseUntil() == null
                    || !row.getLeaseUntil().isAfter(UtcTime.now(clock))) conflict();
            int changed = deliveries.update(null, Wrappers.<FnbNoticeDelivery>lambdaUpdate()
                    .set(FnbNoticeDelivery::getStatus, "DONE")
                    .set(FnbNoticeDelivery::getResult, req.result())
                    .set(FnbNoticeDelivery::getUpdatedBy, actor)
                    .setSql("version=version+1")
                    .eq(FnbNoticeDelivery::getId, row.getId())
                    .eq(FnbNoticeDelivery::getVersion, row.getVersion()));
            if (changed != 1) conflict();
            return notice(deliveries.selectById(row.getId()));
        });
    }

    /**
     * 唤醒（{@code FOOD_NOTICE}，只是「来领」的信号，内容仍经 claim 领）：指定设备 → 那台；
     * 任一收银机 / 点单屏 → 本店该类端；工位 → 订了这个工位的厨显。发送工具从不抛。
     */
    private void wake(FnbNoticeDelivery row) {
        if (realtime == null) return;
        String ref = row.getTargetRef() == null ? "" : row.getTargetRef();
        RealtimeTarget target;
        if ("STATION".equals(row.getTargetKind())) target = RealtimeTarget.stations(List.of(ref));
        else if (!ref.isEmpty()) target = RealtimeTarget.devices(ref);
        else if ("CASHIER".equals(row.getTargetKind())) target = RealtimeTarget.store(RealtimeClients.CASHIER_POS);
        else if ("WAITER".equals(row.getTargetKind())) target = RealtimeTarget.store(RealtimeClients.WAITER_POS);
        else return;
        realtime.send(RealtimeNotice.signal("FNTC:" + row.getDeliveryNo(), RealtimeBiz.FOOD_NOTICE, "FOOD",
                row.getEntityNo(), row.getStoreNo(), target));
    }

    /** 模板能用的字段：事件里的各个文本、数字字段，加上桌号 {@code tableLabel}（没有就是空）。 */
    private Map<String, String> fields(String entity, JsonNode payload) {
        var out = new HashMap<String, String>();
        for (var entry : payload.properties()) {
            var value = entry.getValue();
            if (value.isString() || value.isNumber() || value.isBoolean()) out.put(entry.getKey(), value.asString());
        }
        String check = out.get("checkNo");
        String table = out.get("tableNo");
        if (check == null && out.get("batchNo") != null) {
            var batch = places.batches().selectOne(Wrappers.<FnbOrderBatch>lambdaQuery()
                    .eq(FnbOrderBatch::getEntityNo, entity)
                    .eq(FnbOrderBatch::getBatchNo, out.get("batchNo")));
            if (batch != null) {
                check = batch.getCheckNo();
                if (table == null) table = PrepayDiningBatches.tableOf(batch);
            }
        }
        // 先付、还没开单的桌没有预点单，已离桌的预点单没有占用，都按事件里的桌号，事件没带就按批次记的桌
        String label = check == null ? "" : tableLabel(entity, check);
        out.put("tableLabel", label.isEmpty() && table != null ? codes(entity, List.of(table)) : label);
        return out;
    }

    private String tableLabel(String entity, String check) {
        var tableNos = places.occupancies().selectList(Wrappers.<FnbTableOccupancy>lambdaQuery()
                        .eq(FnbTableOccupancy::getEntityNo, entity)
                        .eq(FnbTableOccupancy::getCheckNo, check)
                        .isNull(FnbTableOccupancy::getEndedAt)
                        .orderByAsc(FnbTableOccupancy::getId))
                .stream().map(FnbTableOccupancy::getTableNo).distinct().toList();
        return tableNos.isEmpty() ? "" : codes(entity, tableNos);
    }

    private String codes(String entity, List<String> tableNos) {
        var codes = new LinkedHashMap<String, String>();
        tableNos.forEach(no -> codes.put(no, no));
        places.tables().selectList(Wrappers.<FnbTable>lambdaQuery()
                        .eq(FnbTable::getEntityNo, entity)
                        .in(FnbTable::getTableNo, tableNos))
                .forEach(t -> codes.put(t.getTableNo(),
                        t.getCode() != null ? t.getCode() : Objects.requireNonNullElse(t.getName(), t.getTableNo())));
        return String.join("+", codes.values());
    }

    /** {@code {字段}} 换成值，没有的字段换成空；超长截到表的栏宽。 */
    static String render(String template, Map<String, String> fields) {
        Matcher m = FIELD.matcher(template);
        var out = new StringBuilder();
        while (m.find()) m.appendReplacement(out, Matcher.quoteReplacement(fields.getOrDefault(m.group(1), "")));
        m.appendTail(out);
        return out.length() > 255 ? out.substring(0, 255) : out.toString();
    }

    private static RuleVO rule(FnbNoticeRule r) {
        return new RuleVO(r.getEventType(), r.getAction(), r.getTargetKind(), r.getTargetRef(), r.getTemplate(),
                Integer.valueOf(1).equals(r.getVoice()), Integer.valueOf(1).equals(r.getEnabled()), r.getVersion());
    }

    private static NoticeVO notice(FnbNoticeDelivery d) {
        return new NoticeVO(d.getDeliveryNo(), d.getTargetKind(), d.getTargetRef(), d.getText(),
                Integer.valueOf(1).equals(d.getVoice()), d.getStatus(), d.getLeaseToken(), UtcTime.iso(d.getLeaseUntil()),
                UtcTime.iso(d.getExpiresAt()), eventType(d.getSourceEventNo()));
    }

    private static String text(JsonNode node, String field) {
        var value = node.get(field);
        return value == null || value.isNull() ? null : value.asString();
    }

    private <T> T write(Supplier<T> body) {
        try {
            return industry.execute(status -> body.get());
        } catch (DuplicateKeyException race) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private static void bad() {
        throw BizException.of(ErrorCode.BAD_REQUEST);
    }

    private static void conflict() {
        throw BizException.of(ErrorCode.CONFLICT);
    }

    private static void forbidden() {
        throw BizException.of(ErrorCode.FORBIDDEN);
    }
}
