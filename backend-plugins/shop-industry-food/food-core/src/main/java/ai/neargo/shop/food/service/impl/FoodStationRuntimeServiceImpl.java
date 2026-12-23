package ai.neargo.shop.food.service.impl;

import ai.neargo.shop.realtime.RealtimeBiz;
import ai.neargo.shop.realtime.RealtimeNotice;
import ai.neargo.shop.realtime.RealtimeNotifier;
import ai.neargo.shop.realtime.RealtimeTarget;
import static ai.neargo.shop.food.mapper.FoodStationRuntimeMapper.number;
import static ai.neargo.shop.food.mapper.FoodStationRuntimeMapper.text;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.food.spi.FoodDeviceRefresh;
import ai.neargo.shop.food.spi.FoodDeviceRefresh.Signal;
import ai.neargo.shop.food.spi.InProcessFoodDeviceRefresh;
import ai.neargo.shop.food.dto.FoodStationRuntimeContracts.CommandVO;
import ai.neargo.shop.food.dto.FoodStationRuntimeContracts.ControlReq;
import ai.neargo.shop.food.dto.FoodStationRuntimeContracts.StateVO;
import ai.neargo.shop.food.dto.FoodStationRuntimeContracts.VoiceClaim;
import ai.neargo.shop.food.dto.FoodStationRuntimeContracts.VoiceReceipt;
import ai.neargo.shop.food.entity.FnbKdsSubscription;
import ai.neargo.shop.food.mapper.FoodKdsMapper;
import ai.neargo.shop.food.mapper.FoodStationRuntimeMapper;
import ai.neargo.shop.food.service.FoodKdsService;
import ai.neargo.shop.food.service.FoodStationRuntimeService;
import ai.neargo.shop.food.service.support.StationCallInbox;
import ai.neargo.shop.food.service.support.StationCallInbox.Taken;

import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/** Operational pause is authoritative; voice is only played after its fenced hardware receipt. */
public class FoodStationRuntimeServiceImpl implements FoodStationRuntimeService {
    private final FoodStationRuntimeMapper mapper;
    private final FoodKdsMapper kdsMapper;
    private final FoodKdsService kds;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final ObjectMapper json;
    private FoodDeviceRefresh refresh = new InProcessFoodDeviceRefresh();

    private RealtimeNotifier realtime;

    /** 实时通知（TDD-实时通知模块SSE §9 第二步）：语音指令生成后唤醒那台厨显来领；不设时只靠厨显轮询 */
    public void setRealtime(RealtimeNotifier realtime) {
        this.realtime = realtime;
    }

    private StationCallInbox inbox = new StationCallInbox(() -> null);

    /** 通用收件箱：语音指令同时投一份带内容的，换了版的厨显从那里收；不设就只有旧接口 */
    public void setInbox(StationCallInbox inbox) {
        this.inbox = inbox;
    }

    /** 设备刷新信号；不设时只在本进程内传递。 */
    public void setDeviceRefresh(FoodDeviceRefresh refresh) {
        this.refresh = refresh;
    }

    public FoodStationRuntimeServiceImpl(
            FoodStationRuntimeMapper mapper,
            FoodKdsMapper kdsMapper,
            FoodKdsService kds,
            PlatformTransactionManager manager,
            Clock clock,
            ObjectMapper json) {
        this.mapper = mapper;
        this.kdsMapper = kdsMapper;
        this.kds = kds;
        this.tx = new TransactionTemplate(manager);
        this.clock = clock;
        this.json = json;
    }

    @Override
    public StateVO state(String e, String s, String station) {
        scope(e, s, station);
        if (!mapper.stationExists(e, s, station)) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return mapper.state(e, s, station, false);
    }

    @Override
    public void requireRunning(String e, String s, String station) {
        scope(e, s, station);
        write(
                () -> {
                    if (!mapper.stationExists(e, s, station)) {
                        throw BizException.of(ErrorCode.NOT_FOUND);
                    }
                    if (!"RUNNING".equals(mapper.state(e, s, station, true).status())) {
                        conflict();
                    }
                    return null;
                });
    }

    @Override
    public CommandVO control(
            String e, String s, String actor, String station, ControlReq req, String key) {
        scope(e, s, station);
        id(actor);
        value(key, 128);
        if (req == null
                || req.version() < 0
                || !Set.of("PAUSE", "RESUME", "CALL")
                        .contains(Objects.toString(req.action(), ""))) {
            bad();
        }
        value(req.reason(), 255);
        if (!mapper.stationExists(e, s, station)) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        if ("CALL".equals(req.action())) {
            id(req.deviceNo());
            value(req.voiceText(), 128);
            // 播报的厨显须本店在册、在用（TDD §2.8 D-5）
            var device = kdsMapper.device(e, s, req.deviceNo(), false);
            if (device == null || !"KDS".equals(device.deviceType()) || !"ACTIVE".equals(device.status())) {
                forbidden();
            }
        } else if (req.deviceNo() != null || req.voiceText() != null) {
            bad();
        }
        String hash = PricingSnapshotHash.of(List.of(station, req));
        var command = write(
                () -> {
                    var state = mapper.state(e, s, station, true);
                    var old = mapper.original(e, s, actor, key);
                    if (old != null) {
                        if (!hash.equals(text(old, "request_hash"))) {
                            conflict();
                        }
                        return command(old);
                    }
                    if (state.version() != req.version()) {
                        conflict();
                    }
                    long version = Math.addExact(state.version(), 1);
                    if (mapper.change(
                                    e,
                                    s,
                                    station,
                                    "PAUSE".equals(req.action())
                                            ? "PAUSED"
                                            : "RESUME".equals(req.action()) ? "RUNNING" : state.status(),
                                    version)
                            != 1) {
                        conflict();
                    }
                    String no = BizKey.next("KCMD");
                    mapper.insert(
                            e, s, station, no, req, actor, key, hash, version, clock.instant());
                    var result = command(mapper.command(e, s, no, false));
                    publish(e, s, result);
                    if ("CALL".equals(req.action())) wakeVoice(e, s, no, req.deviceNo());
                    return result;
                });
        // 指令提交后才投；同键重放时还排着的再投一次，上回没投进去的能补上，投进去过的不会多一条。旧接口已经发出的不补
        if ("CALL".equals(req.action()) && "QUEUED".equals(command.status()))
            inbox.post(e, s, station, command.commandNo(), req.deviceNo(), req.voiceText(), clock.instant());
        return command;
    }

    @Override
    public VoiceClaim claim(String e, String s, String actor, String device) {
        kds.authorize(e, s, actor, device);
        return write(
                () -> {
                    var grant = grant(e, s, device);
                    for (var expired : mapper.expired(e, s, grant.deviceNo(), clock.instant())) {
                        String no = text(expired, "command_no");
                        mapper.receipt(e, s, no, "UNKNOWN", "RECEIPT_TIMEOUT");
                        inbox.close(e, s, no, "UNKNOWN");
                        publish(e, s, command(mapper.command(e, s, no, false)));
                    }
                    if (mapper.outstanding(e, s, grant.deviceNo())) {
                        return null;
                    }
                    var next = next(e, s, actor, grant);
                    if (next == null) {
                        return null;
                    }
                    String no = text(next, "command_no"), token = UUID.randomUUID().toString();
                    Instant until = clock.instant().plusSeconds(30);
                    mapper.claim(e, s, no, actor, token, until);
                    publish(e, s, command(mapper.command(e, s, no, false)));
                    return new VoiceClaim(
                            no,
                            text(next, "station_no"),
                            grant.deviceNo(),
                            text(next, "voice_text"),
                            token,
                            until.toString());
                });
    }

    @Override
    public CommandVO acknowledge(
            String e, String s, String actor, String device, VoiceReceipt req) {
        if (req == null) {
            bad();
        }
        id(req.commandNo());
        value(req.leaseToken(), 64);
        if (!Set.of("PLAYED", "NOT_PLAYED", "UNKNOWN")
                .contains(Objects.toString(req.status(), ""))) {
            bad();
        }
        if (req.responseCode() != null && !req.responseCode().matches("[A-Z0-9_]{1,64}")) {
            bad();
        }
        kds.authorize(e, s, actor, device);
        return write(
                () -> {
                    var grant = grant(e, s, device);
                    var row = mapper.command(e, s, req.commandNo(), true);
                    if (row == null) {
                        throw BizException.of(ErrorCode.NOT_FOUND);
                    }
                    if (!grant.deviceNo().equals(text(row, "device_no"))
                            || !actor.equals(text(row, "claim_actor"))
                            || !req.leaseToken().equals(text(row, "lease_token"))
                            || !stations(grant).contains(text(row, "station_no"))) {
                        forbidden();
                    }
                    if (Set.of("PLAYED", "NOT_PLAYED").contains(text(row, "status"))) {
                        if (!req.status().equals(text(row, "status"))
                                || !Objects.equals(
                                        req.responseCode(), text(row, "response_code"))) {
                            conflict();
                        }
                        return command(row);
                    }
                    if (!Set.of("SENT", "UNKNOWN").contains(text(row, "status"))) {
                        conflict();
                    }
                    mapper.receipt(e, s, req.commandNo(), req.status(), req.responseCode());
                    inbox.close(e, s, req.commandNo(), req.status());
                    var result = command(mapper.command(e, s, req.commandNo(), false));
                    publish(e, s, result);
                    return result;
                });
    }

    /** 下一条旧接口能发的指令：收件箱那边已有结果的记下来跳过，别人正拿着的先不发。 */
    private Map<String, Object> next(String e, String s, String actor, FnbKdsSubscription grant) {
        while (true) {
            var next = mapper.next(e, s, grant.deviceNo(), stations(grant));
            if (next == null) return null;
            String no = text(next, "command_no");
            var taken = inbox.take(e, s, actor, grant.deviceNo(), no, clock.instant());
            if (taken == Taken.FREE) return next;
            if (taken == Taken.BUSY) return null;
            mapper.receipt(e, s, no, taken.name(), "INBOX");
            publish(e, s, command(mapper.command(e, s, no, false)));
        }
    }

    /** 锁住这台厨显的订阅行：同一台屏的领取与回执排队执行（原先借门店游标全店排队）。 */
    private FnbKdsSubscription grant(String e, String s, String device) {
        var grant = kdsMapper.subscription(e, s, device, true);
        if (grant == null) {
            forbidden();
        }
        return grant;
    }

    private List<String> stations(FnbKdsSubscription grant) {
        var result = new ArrayList<String>();
        for (var n : json.readTree(grant.stations())) {
            result.add(n.asString());
        }
        return result;
    }

    private CommandVO command(Map<String, Object> row) {
        return new CommandVO(
                text(row, "command_no"),
                text(row, "station_no"),
                text(row, "action"),
                text(row, "status"),
                number(row, "source_version"),
                text(row, "reason"));
    }

    /** 开停、语音指令变化后让看这个工位的屏刷新（TDD §2.8 D-3），屏再拉工位状态与待播指令。 */
    /** {@code FOOD_VOICE}：只是「来领」的信号，播报内容仍经 claim 领；发送工具在提交后发、从不抛 */
    private void wakeVoice(String e, String s, String commandNo, String deviceNo) {
        if (realtime == null) return;
        realtime.send(RealtimeNotice.signal("KCMD:" + commandNo, RealtimeBiz.FOOD_VOICE, "FOOD", e, s,
                RealtimeTarget.devices(deviceNo)));
    }

    private void publish(String e, String s, CommandVO cmd) {
        refresh.signal(new Signal(e, s, FoodDeviceRefresh.STATION, List.of(cmd.stationNo())));
    }

    private <T> T write(Supplier<T> body) {
        try {
            return tx.execute(t -> body.get());
        } catch (ConcurrencyFailureException | DuplicateKeyException failure) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private static void scope(String e, String s, String no) {
        id(e);
        id(s);
        id(no);
    }

    private static void id(String x) {
        if (x == null || !x.matches("[A-Za-z0-9_.:-]{1,32}")) {
            bad();
        }
    }

    private static void value(String x, int max) {
        if (x == null || x.isBlank() || x.length() > max || x.chars().anyMatch(c -> c < 32)) {
            bad();
        }
    }

    private static void bad() {
        throw BizException.of(ErrorCode.BAD_REQUEST);
    }

    private static void forbidden() {
        throw BizException.of(ErrorCode.FORBIDDEN);
    }

    private static void conflict() {
        throw BizException.of(ErrorCode.CONFLICT);
    }
}
