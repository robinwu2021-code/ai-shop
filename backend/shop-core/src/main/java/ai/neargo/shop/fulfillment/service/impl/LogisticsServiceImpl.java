package ai.neargo.shop.fulfillment.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.IsoTime;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.fulfillment.dto.CarrierConfigVO;
import ai.neargo.shop.fulfillment.dto.FreightTemplateVO;
import ai.neargo.shop.fulfillment.entity.FulCarrier;
import ai.neargo.shop.fulfillment.entity.FulFreightTemplate;
import ai.neargo.shop.fulfillment.entity.FulShipment;
import ai.neargo.shop.fulfillment.entity.FulShipmentTrace;
import ai.neargo.shop.fulfillment.mapper.FulfillmentMappers.CarrierMapper;
import ai.neargo.shop.fulfillment.mapper.FulfillmentMappers.FreightTemplateMapper;
import ai.neargo.shop.fulfillment.mapper.FulfillmentMappers.ShipmentMapper;
import ai.neargo.shop.fulfillment.mapper.FulfillmentMappers.ShipmentTraceMapper;
import ai.neargo.shop.fulfillment.service.LogisticsService;
import ai.neargo.shop.job.RecoveryBatch;
import ai.neargo.shop.job.RecoveryBatch.Outcome;
import ai.neargo.shop.spi.logistics.LogisticsTracePort;
import ai.neargo.shop.spi.logistics.TraceResult;
import ai.neargo.shop.spi.logistics.TraceStatus;
import ai.neargo.shop.spi.trade.FulfillmentStatsPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * {@link LogisticsService} 实现。
 *
 * <p><b>不接任何承运商 API</b>：这一层只做「存住 + 展示 + 校验」。
 * 校验逐条对齐 ops-web 的 mock —— 后端不能比 mock 宽，
 * 反过来就是「mock 比后端好看」那类缺陷。
 */
@Service
public class LogisticsServiceImpl implements LogisticsService {

    private static final Logger log = LoggerFactory.getLogger(LogisticsServiceImpl.class);

    /** 在途：还没签收、也没异常终止的单。停用运力时按它判断有没有单卡在手上 */
    private static final Set<String> IN_FLIGHT =
            Set.of(FulShipment.CREATED, FulShipment.PICKED_UP, FulShipment.IN_TRANSIT);

    /**
     * 轮询要刷的状态。<b>比 {@link #IN_FLIGHT} 多一个 {@code EXCEPTION}</b>：
     * 疑难件不是终态（可能之后又派送成功），不继续刷它就永远卡在异常、等不到签收。
     * 只有 {@code DELIVERED} 移出轮询。
     */
    private static final Set<String> POLL_STATES =
            Set.of(FulShipment.CREATED, FulShipment.PICKED_UP, FulShipment.IN_TRANSIT, FulShipment.EXCEPTION);

    private final ShipmentMapper shipmentMapper;
    private final ShipmentTraceMapper traceMapper;
    private final FreightTemplateMapper templateMapper;
    private final CarrierMapper carrierMapper;
    private final FulfillmentStatsPort statsPort;
    private final LogisticsTracePort tracePort;
    private final ObjectMapper json;
    /**
     * 查轨迹的缓存时长（分钟）。**构造注入而不是 {@code @Value} 字段** ——
     * 测试里手工 new 时必须显式给值，免得测的是一个与生产不同的默认。
     */
    private final int traceCacheTtlMinutes;
    private final TransactionTemplate traceTx;

    public LogisticsServiceImpl(ShipmentMapper shipmentMapper, ShipmentTraceMapper traceMapper,
                                FreightTemplateMapper templateMapper, CarrierMapper carrierMapper,
                                FulfillmentStatsPort statsPort, LogisticsTracePort tracePort,
                                ObjectMapper json,
                                @org.springframework.beans.factory.annotation.Value(
                                        "${shop.express.trace.cache-ttl-minutes:30}") int traceCacheTtlMinutes,
                                @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager tradeTx) {
        this.shipmentMapper = shipmentMapper;
        this.traceMapper = traceMapper;
        this.templateMapper = templateMapper;
        this.carrierMapper = carrierMapper;
        this.statsPort = statsPort;
        this.tracePort = tracePort;
        this.json = json;
        this.traceCacheTtlMinutes = traceCacheTtlMinutes;
        this.traceTx = new TransactionTemplate(tradeTx);
    }

    // ---------------------------------------------------------------- 运单

    /**
     * 读时补齐（TDD-运营端履约调度 §4.6）。
     *
     * <p>「快递履约且已回填单号」的子单各对应一行运单记录。<b>没回填单号的不建</b> ——
     * 那种单还没发货，建出来是一条永远没有轨迹的空记录。
     *
     * <p>已存在的行只<b>同步状态</b>，<b>不覆盖运单号</b>：换单号是运营在这一页唯一的写动作，
     * 而 {@code ord_sub_order.express_no} 还留着旧号 —— 跟着回写等于每刷一次列表就把运营改的撤销一次。
     *
     * @return 没补成的单数；一单补不成不影响别的单
     */
    private int ensureShipments() {
        List<FulfillmentStatsPort.ExpressOrder> orders = statsPort.expressOrders();
        if (orders.isEmpty()) {
            return 0;
        }
        List<FulShipment> existing = DataScopeContext.executeWithoutScope(() ->
                shipmentMapper.selectList(Wrappers.<FulShipment>lambdaQuery()
                        .in(FulShipment::getSubOrderNo,
                                orders.stream().map(FulfillmentStatsPort.ExpressOrder::subOrderNo).toList())));
        Map<String, FulShipment> bySubOrder = existing.stream()
                .collect(java.util.stream.Collectors.toMap(FulShipment::getSubOrderNo, s -> s, (a, b) -> a));

        String defaultCarrier = topCarrier();
        // (承运商, 运单号) 上有唯一键。冲突的那一行跳过而不是让整页 500 —— 见下方注释
        Set<String> taken = new HashSet<>();
        for (FulShipment s : DataScopeContext.executeWithoutScope(() ->
                shipmentMapper.selectList(Wrappers.<FulShipment>lambdaQuery()))) {
            taken.add(s.getCarrier() + "|" + s.getWaybillNo());
        }

        return RecoveryBatch.run(orders, o -> {
            FulShipment cur = bySubOrder.get(o.subOrderNo());
            if (cur != null) {
                /*
                 * 状态跟着订单走。**必须同步**：不同步的话运单永远停在建行那一刻的状态，
                 * 而「已签收不许改单号」这条闸就永远轮不到它生效。
                 *
                 * **但只进不退**（TDD-物流模块 批 0）：订单状态是粗粒度的（履约中 → 运输中），
                 * 轨迹轮询已经推到已签收 / 疑难的单，被它覆盖回运输中，下一轮就又去查一次快递100 ——
                 * 每张已签收的单在买家确认收货前（最长 7 天）每轮都白查一次。
                 */
                String next = statusOf(o.status());
                if (rank(next) > rank(cur.getStatus())) {
                    cur.setStatus(next);
                    DataScopeContext.executeWithoutScope(() -> shipmentMapper.updateById(cur));
                }
                return Outcome.DONE;
            }
            /*
             * 承运商取**商家发货时选的那个**（存在 ord_sub_order.express_company）——
             * 轨迹轮询按 ful_shipment.carrier 决定查哪个 provider，取错就拿顺丰去查申通单，恒「无结果」。
             * 商家没填时才退回平台 topCarrier（历史单、或从非发货路径补齐的）。
             */
            String carrier = o.expressCompany() != null && !o.expressCompany().isBlank()
                    ? o.expressCompany() : defaultCarrier;
            if (carrier == null) {
                // 商家没选、平台也一家启用运力都没有：这一单建不出（承运商是快照，不能留空）。
                // **只跳过这一单**，不中断整轮 —— 别的单该补的还要补
                return Outcome.DONE;
            }
            if (!taken.add(carrier + "|" + o.expressNo())) {
                // 同承运商下这个单号已经被别的子单占了。补齐是个读操作，
                // 不该因为一条冲突数据把整张列表打不开 —— 冲突那一单在这里就是「没有运单记录」
                return Outcome.DONE;
            }
            FulShipment s = new FulShipment();
            s.setShipmentNo(BizKey.next(BizKey.SHIPMENT));
            s.setSubOrderNo(o.subOrderNo());
            s.setCarrier(carrier);
            s.setWaybillNo(o.expressNo());
            s.setStatus(statusOf(o.status()));
            s.setReceiver(o.receiver());
            s.setRegion(o.region());
            s.setTenantNo("MAIN");
            s.setCreatedAt(LocalDateTime.now());
            s.setCreatedBy("SYSTEM");
            s.setUpdatedAt(LocalDateTime.now());
            s.setUpdatedBy("SYSTEM");
            s.setVersion(0L);
            s.setDeleted(0);
            try {
                DataScopeContext.executeWithoutScope(() -> shipmentMapper.insert(s));
            } catch (org.springframework.dao.DuplicateKeyException e) {
                // 过渡期（TDD-物流模块 批 2a）：发货事件那一路的登记可能刚刚先建了这一行 —— 撞键即已登记，跳过
            }
            return Outcome.DONE;
        }, (o, e) -> log.warn("[trace] 子单 {} 的运单没补成，下一轮再试", o.subOrderNo(), e)).failed();
    }

    /** 当时优先级最高的启用运力。一家都没启用时给 null。 */
    private String topCarrier() {
        List<FulCarrier> enabled = DataScopeContext.executeWithoutScope(() ->
                carrierMapper.selectList(Wrappers.<FulCarrier>lambdaQuery()
                        .eq(FulCarrier::getEnabled, 1)
                        .orderByAsc(FulCarrier::getPriority)));
        return enabled.isEmpty() ? null : enabled.get(0).getCarrier();
    }

    /**
     * 运单状态由订单状态推导。
     *
     * <p><b>一期不接承运商回传</b>（ADR-005 §5）：编一个假的轨迹推进比没有更糟。
     * {@code EXCEPTION} 没有产生路径，这里也不会造出来。
     */
    /**
     * 运单状态的先后。疑难排在运输中之后、签收之前：订单完成仍可把它推到已签收，
     * 订单还在履约中则不能把它抹回运输中（抹掉了运营就看不到这单卡住了）。
     */
    private static int rank(String status) {
        return switch (status == null ? "" : status) {
            case FulShipment.PICKED_UP -> 1;
            case FulShipment.IN_TRANSIT -> 2;
            case FulShipment.EXCEPTION -> 3;
            case FulShipment.DELIVERED -> 4;
            default -> 0;
        };
    }

    private static String statusOf(String orderStatus) {
        return switch (orderStatus == null ? "" : orderStatus) {
            case "FULFILLING" -> FulShipment.IN_TRANSIT;
            case "COMPLETED" -> FulShipment.DELIVERED;
            default -> FulShipment.CREATED;
        };
    }

    // ---------------------------------------------------------------- 轨迹轮询（Y3）

    /**
     * 一单一个事务：查轨迹在事务外，查到后节点与状态一起落；一单失败只回滚它自己。
     */
    @Override
    public TraceRefreshResult refreshInTransitTraces(int limit) {
        /*
         * **先物化**：ful_shipment 是 ord_sub_order 快递数据的投影（见 ensureShipments）。
         * 商家发货只写 ord_sub_order，运单记录是读时补齐的 —— 此前只有运营端打开
         * 「快递与轨迹」列表才补。轮询也必须补一遍，否则「商家发了货、运营没点那个列表」
         * 的单永远不在 ful_shipment 里，轮询扫不到、轨迹永远不查。
         */
        int notEnsured = ensureShipments();
        // 扫在途运单（有单号的）。最久没刷的优先 —— 认领时把 updated_at 当「上次刷新」推上去
        List<FulShipment> rows = DataScopeContext.executeWithoutScope(() ->
                shipmentMapper.selectList(Wrappers.<FulShipment>lambdaQuery()
                        .in(FulShipment::getStatus, POLL_STATES)
                        .isNotNull(FulShipment::getWaybillNo)
                        .ne(FulShipment::getWaybillNo, "")
                        .orderByAsc(FulShipment::getUpdatedAt)
                        .last("limit " + Math.max(1, limit))));
        if (rows.isEmpty()) {
            return new TraceRefreshResult(0, 0, 0, 0, 0, notEnsured);
        }
        List<String> subOrderNos = rows.stream().map(FulShipment::getSubOrderNo).toList();
        Map<String, String> stores = statsPort.storesOf(subOrderNos);
        // 顺丰、中通在快递100 查询时要校验收件人手机号（TDD-快递100轨迹查询 AC2）
        Map<String, String> phones = statsPort.receiverPhonesOf(subOrderNos);

        var count = new TraceCount();
        long now = System.currentTimeMillis();
        int failed = RecoveryBatch.run(rows, s -> {
            if (!claimQuery(s, now)) {
                return Outcome.SKIPPED;
            }
            // 门店没解出来 → 传 null，路由落到默认 provider（圆通）
            Optional<TraceResult> hit = tracePort.trace(
                    stores.get(s.getSubOrderNo()), s.getCarrier(), s.getWaybillNo(), phones.get(s.getSubOrderNo()));
            if (hit.isEmpty()) {
                // 缺凭据 / 查不到：**不编造推进**（ADR-005 §5 的原话），本单状态保持原样
                return Outcome.PENDING;
            }
            count.queried++;
            String before = s.getStatus();
            boolean appended = Boolean.TRUE.equals(traceTx.execute(tx -> saveTrace(s, hit.get(), now)));
            // 提交了才计数：回滚的单不算追加、也不算推进
            if (appended) {
                count.appended++;
            }
            if (!s.getStatus().equals(before)) {
                count.advanced++;
                if (FulShipment.DELIVERED.equals(s.getStatus())) {
                    count.delivered++;
                }
            }
            return Outcome.DONE;
        }, (s, e) -> log.warn("[trace] 运单 {} 这一轮没处理成，已处理的单不受影响，下一轮再试", s.getShipmentNo(), e)).failed();
        return new TraceRefreshResult(rows.size(), count.queried, count.appended, count.advanced, count.delivered,
                failed + notEnsured);
    }

    private static final class TraceCount {
        private int queried;
        private int appended;
        private int advanced;
        private int delivered;
    }

    /**
     * 查之前先占住这一单的查询间隔（默认 30 分钟），占不到就不查。
     *
     * <p>两个理由叠在一起：按单计费，而且快递100 明说同一单间隔 &lt;30 分钟会锁单。
     * 轮询本身就是 30 分钟一轮，但调度有抖动、limit 调大后同一单也可能连着两轮被选中，
     * 两个实例也可能扫到同一批 —— 靠「每轮间隔」保证不了，得有显式判据。
     *
     * <p><b>先占再查</b>：查询抛异常、查不到、查完落库失败，都照样算查过一次，
     * 间隔内不会再查；updated_at 一起推上去，下一轮先轮到别的单，不会总排在最前。
     */
    private boolean claimQuery(FulShipment s, long now) {
        long due = now - traceCacheTtlMinutes * 60_000L;
        if (s.getTraceQueriedAt() != null && s.getTraceQueriedAt() > due) {
            return false;
        }
        int claimed = DataScopeContext.executeWithoutScope(() -> shipmentMapper.update(null,
                Wrappers.<FulShipment>lambdaUpdate()
                        .set(FulShipment::getTraceQueriedAt, now)
                        .set(FulShipment::getUpdatedAt, LocalDateTime.now())
                        .eq(FulShipment::getId, s.getId())
                        .and(w -> w.isNull(FulShipment::getTraceQueriedAt).or().le(FulShipment::getTraceQueriedAt, due))));
        if (claimed == 0) {
            return false;
        }
        s.setTraceQueriedAt(now);
        return true;
    }

    /** 节点与状态一起落。返回有没有追加新节点 */
    private boolean saveTrace(FulShipment s, TraceResult tr, long now) {
        boolean appended = appendNodes(s.getShipmentNo(), tr.nodes()) > 0;
        String next = mapStatus(tr.status(), s.getStatus());
        if (next != null && !next.equals(s.getStatus())) {
            s.setStatus(next);
            if (FulShipment.DELIVERED.equals(next)) {
                /*
                 * **签收那一刻就记下签收时间**（批 A）。事后从轨迹节点反推不可靠：
                 * 节点会被后续查询继续追加、顺序也不保证，而微信确认收货提醒要求
                 * received_time 晚于发货时间，反推出一个早于发货的时间就是 10060029。
                 * 取承运商给的签收节点时间；它没给（节点里找不到 SIGNED）就用此刻 ——
                 * 宁可晚一点也不要早于发货。
                 */
                s.setSignedAt(signedAtOf(tr, now));
            }
        }
        DataScopeContext.executeWithoutScope(() -> shipmentMapper.updateById(s));
        return appended;
    }

    /**
     * 追加新轨迹节点，<b>按（时刻+文案）去重</b>（append-only，承运商会重复回传已有节点）。
     * 返回实际新插入的条数。
     */
    private int appendNodes(String shipmentNo, List<TraceResult.TraceNode> nodes) {
        if (nodes == null || nodes.isEmpty()) {
            return 0;
        }
        Set<String> seen = tracesOf(shipmentNo).stream()
                .map(t -> t.getAt() + "|" + (t.getText() == null ? "" : t.getText()))
                .collect(java.util.stream.Collectors.toSet());
        int added = 0;
        for (TraceResult.TraceNode n : nodes) {
            String key = n.at() + "|" + (n.info() == null ? "" : n.info());
            if (!seen.add(key)) {
                continue;
            }
            FulShipmentTrace t = new FulShipmentTrace();
            t.setShipmentNo(shipmentNo);
            t.setAt(n.at());
            t.setText(n.info());
            t.setLocation(n.location());
            // 坐标必须落库：不落的话下次展示地图又要再查一遍（花钱 + 撞锁单）
            t.setLatE6(n.latE6());
            t.setLngE6(n.lngE6());
            t.setStatusCode(n.statusCode());
            // 轨迹表不继承 BaseEntity：created_at 是 NOT NULL，没有别处替它填（见 updateWaybill 的同款注释）
            t.setTenantNo("MAIN");
            t.setCreatedAt(LocalDateTime.now());
            DataScopeContext.executeWithoutScope(() -> traceMapper.insert(t));
            added++;
        }
        return added;
    }

    /**
     * 统一轨迹状态 → 运单状态。{@code UNKNOWN} 不动当前状态（查不到明确状态别倒退）。
     * 承运商原始码 → {@code TraceStatus} 的映射在各 provider 内做，这里只认统一枚举。
     */
    /** 承运商给的签收节点时间；找不到就用 {@code fallback}（见调用处注释：宁晚勿早） */
    private static long signedAtOf(TraceResult tr, long fallback) {
        if (tr.nodes() == null) {
            return fallback;
        }
        return tr.nodes().stream()
                .filter(n -> n.status() == TraceStatus.SIGNED && n.at() > 0)
                .mapToLong(TraceResult.TraceNode::at)
                .max().orElse(fallback);
    }

    private static String mapStatus(TraceStatus st, String current) {
        if (st == null) {
            return current;
        }
        return switch (st) {
            case PICKED -> FulShipment.PICKED_UP;
            case IN_TRANSIT -> FulShipment.IN_TRANSIT;
            // 批 3 之前运单状态还没有「派件中」（端上类型也没有）：仍记运输中，行为与拆档前一致
            case DELIVERING -> FulShipment.IN_TRANSIT;
            case SIGNED -> FulShipment.DELIVERED;
            case EXCEPTION -> FulShipment.EXCEPTION;
            case UNKNOWN -> current;
        };
    }

    // ---------------------------------------------------------------- 运费模板

    @Override
    public List<FreightTemplateVO> freightTemplates(boolean showArchived) {
        var w = Wrappers.<FulFreightTemplate>lambdaQuery()
                // 归档不是删除，得看得见（G1）
                .isNull(!showArchived, FulFreightTemplate::getArchivedAt)
                .orderByDesc(FulFreightTemplate::getIsDefault)
                .orderByDesc(FulFreightTemplate::getId);
        return DataScopeContext.executeWithoutScope(() -> templateMapper.selectList(w))
                .stream().map(this::toVO).toList();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public FreightTemplateVO saveFreightTemplate(FreightTemplateCmd cmd, String operatorNo) {
        if (cmd.name() == null || cmd.name().isBlank()) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        // 负数运费/负重量存下去之后算价会得出负运费，那是白送还倒贴
        if (cmd.firstWeightGram() < 0 || cmd.firstFee() < 0
                || cmd.addWeightGram() < 0 || cmd.addFee() < 0 || cmd.freeThreshold() < 0) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        List<FreightTemplateVO.OutOfRangeVO> ranges =
                cmd.outOfRange() == null ? List.of() : cmd.outOfRange();
        // 同一区域两条规则时，命中哪条取决于顺序 —— 那是随机行为，不是配置
        if (ranges.stream().map(FreightTemplateVO.OutOfRangeVO::region).distinct().count() != ranges.size()) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }

        FulFreightTemplate row = cmd.templateNo() == null || cmd.templateNo().isBlank()
                ? null : requireTemplate(cmd.templateNo());
        boolean fresh = row == null;
        if (fresh) {
            row = new FulFreightTemplate();
            row.setTemplateNo(BizKey.next(BizKey.FREIGHT_TEMPLATE));
        }
        row.setName(cmd.name().trim());
        row.setFirstWeightGram(cmd.firstWeightGram());
        row.setFirstFee(cmd.firstFee());
        row.setAddWeightGram(cmd.addWeightGram());
        row.setAddFee(cmd.addFee());
        row.setFreeThreshold(cmd.freeThreshold());
        row.setIsDefault(cmd.isDefault() ? 1 : 0);
        row.setOutOfRange(writeJson(ranges));
        FulFreightTemplate toSave = row;
        DataScopeContext.executeWithoutScope(() ->
                fresh ? templateMapper.insert(toSave) : templateMapper.updateById(toSave));

        // 默认模板恰好一个：新的设成默认时把旧的摘掉，否则「默认是哪个」没有答案
        if (cmd.isDefault()) {
            for (FulFreightTemplate other : DataScopeContext.executeWithoutScope(() ->
                    templateMapper.selectList(Wrappers.<FulFreightTemplate>lambdaQuery()
                            .eq(FulFreightTemplate::getIsDefault, 1)
                            .ne(FulFreightTemplate::getTemplateNo, toSave.getTemplateNo())))) {
                other.setIsDefault(0);
                DataScopeContext.executeWithoutScope(() -> templateMapper.updateById(other));
            }
        }
        return toVO(row);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public FreightTemplateVO archiveFreightTemplate(String templateNo, String operatorNo) {
        FulFreightTemplate row = requireTemplate(templateNo);
        // 默认模板归档不了：归档之后新商家没有模板可用
        if (Integer.valueOf(1).equals(row.getIsDefault())) {
            throw BizException.of(ErrorCode.FREIGHT_DEFAULT_LOCKED);
        }
        row.setArchivedAt(System.currentTimeMillis());
        DataScopeContext.executeWithoutScope(() -> templateMapper.updateById(row));
        return toVO(row);
    }

    @Override
    @Transactional
    public FreightTemplateVO unarchiveFreightTemplate(String templateNo, String operatorNo) {
        FulFreightTemplate row = requireTemplate(templateNo);
        row.setArchivedAt(null);
        /*
         * **必须走 UpdateWrapper 显式 set(null)。**
         * MyBatis-Plus 的 updateById 默认 NOT_NULL 策略：置空的字段会被整条跳过 ——
         * 于是「取消归档」返回 200、archivedAt 在响应里也是 null，但库里那一列纹丝不动，
         * 刷新一下模板又回到归档列表里。归档能进不能出，等于软删除变成了硬删除。
         */
        DataScopeContext.executeWithoutScope(() -> templateMapper.update(null,
                Wrappers.<FulFreightTemplate>lambdaUpdate()
                        .set(FulFreightTemplate::getArchivedAt, null)
                        .set(FulFreightTemplate::getUpdatedBy, operatorNo)
                        .eq(FulFreightTemplate::getTemplateNo, templateNo)));
        return toVO(row);
    }

    // ---------------------------------------------------------------- 运力

    @Override
    public List<CarrierConfigVO> carriers() {
        // 按优先级升序 —— 页面上的顺序就是真实的选取顺序
        return DataScopeContext.executeWithoutScope(() ->
                        carrierMapper.selectList(Wrappers.<FulCarrier>lambdaQuery()
                                .orderByAsc(FulCarrier::getPriority)))
                .stream().map(this::toVO).toList();
    }

    @Override
    @Transactional
    public CarrierConfigVO saveCarrier(String carrier, String name, int priority,
                                       String pickupCutoff, int slaHours, String operatorNo) {
        FulCarrier row = requireCarrier(carrier);
        /*
         * 优先级不许撞。
         *
         * 撞了之后「先选哪家」由数据库返回顺序决定 —— 那是随机的，
         * 而它决定每一单走哪家快递。
         */
        Long taken = DataScopeContext.executeWithoutScope(() ->
                carrierMapper.selectCount(Wrappers.<FulCarrier>lambdaQuery()
                        .eq(FulCarrier::getPriority, priority)
                        .ne(FulCarrier::getCarrier, carrier)));
        if (taken != null && taken > 0) {
            throw BizException.of(ErrorCode.CARRIER_PRIORITY_TAKEN);
        }
        if (name != null && !name.isBlank()) {
            row.setName(name.trim());
        }
        row.setPriority(priority);
        row.setPickupCutoff(pickupCutoff);
        row.setSlaHours(slaHours);
        DataScopeContext.executeWithoutScope(() -> carrierMapper.updateById(row));
        return toVO(row);
    }

    @Override
    @Transactional
    public CarrierConfigVO setCarrierEnabled(String carrier, boolean enabled, String operatorNo) {
        FulCarrier row = requireCarrier(carrier);
        if (enabled) {
            // 没配密钥就启用 = 单发出去、回传接不回来，而问题要到查件时才暴露
            if (!Integer.valueOf(1).equals(row.getApiKeyConfigured())) {
                throw BizException.of(ErrorCode.CARRIER_KEY_MISSING);
            }
        } else {
            // 还有在途单不能停：那些单的轨迹会就此断掉
            Long inFlight = DataScopeContext.executeWithoutScope(() ->
                    shipmentMapper.selectCount(Wrappers.<FulShipment>lambdaQuery()
                            .eq(FulShipment::getCarrier, carrier)
                            .in(FulShipment::getStatus, IN_FLIGHT)));
            if (inFlight != null && inFlight > 0) {
                throw BizException.of(ErrorCode.CARRIER_HAS_IN_FLIGHT);
            }
            // 不能停掉最后一家：停完之后所有快递单都发不出去
            Long others = DataScopeContext.executeWithoutScope(() ->
                    carrierMapper.selectCount(Wrappers.<FulCarrier>lambdaQuery()
                            .eq(FulCarrier::getEnabled, 1)
                            .ne(FulCarrier::getCarrier, carrier)));
            if (others == null || others == 0) {
                throw BizException.of(ErrorCode.CARRIER_LAST_ENABLED);
            }
        }
        row.setEnabled(enabled ? 1 : 0);
        DataScopeContext.executeWithoutScope(() -> carrierMapper.updateById(row));
        return toVO(row);
    }

    // ---------------------------------------------------------------- 装配

    private List<FulShipmentTrace> tracesOf(String shipmentNo) {
        return DataScopeContext.executeWithoutScope(() ->
                traceMapper.selectList(Wrappers.<FulShipmentTrace>lambdaQuery()
                        .eq(FulShipmentTrace::getShipmentNo, shipmentNo)
                        .orderByAsc(FulShipmentTrace::getAt)));
    }

    private FulFreightTemplate requireTemplate(String templateNo) {
        FulFreightTemplate t = DataScopeContext.executeWithoutScope(() ->
                templateMapper.selectOne(Wrappers.<FulFreightTemplate>lambdaQuery()
                        .eq(FulFreightTemplate::getTemplateNo, templateNo).last("limit 1")));
        if (t == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return t;
    }

    private FulCarrier requireCarrier(String carrier) {
        FulCarrier c = DataScopeContext.executeWithoutScope(() ->
                carrierMapper.selectOne(Wrappers.<FulCarrier>lambdaQuery()
                        .eq(FulCarrier::getCarrier, carrier).last("limit 1")));
        if (c == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return c;
    }

    private FreightTemplateVO toVO(FulFreightTemplate t) {
        return new FreightTemplateVO(t.getTemplateNo(), t.getName(),
                nz(t.getFirstWeightGram()), nzL(t.getFirstFee()),
                nz(t.getAddWeightGram()), nzL(t.getAddFee()),
                nzL(t.getFreeThreshold()), Integer.valueOf(1).equals(t.getIsDefault()),
                readRanges(t.getOutOfRange()),
                IsoTime.toIso(t.getArchivedAt()), IsoTime.toIso(t.getUpdatedAt()), t.getUpdatedBy());
    }

    private CarrierConfigVO toVO(FulCarrier c) {
        return new CarrierConfigVO(c.getCarrier(), c.getName(),
                Integer.valueOf(1).equals(c.getEnabled()), nz(c.getPriority()),
                c.getAccountMasked(), Integer.valueOf(1).equals(c.getApiKeyConfigured()),
                c.getPickupCutoff(), nz(c.getSlaHours()),
                IsoTime.toIso(c.getUpdatedAt()), c.getUpdatedBy());
    }

    private List<FreightTemplateVO.OutOfRangeVO> readRanges(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return json.readValue(raw, new TypeReference<List<FreightTemplateVO.OutOfRangeVO>>() { });
    }

    private String writeJson(Object v) {
        return json.writeValueAsString(v);
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    private static long nzL(Long v) {
        return v == null ? 0L : v;
    }

    @Override
    public List<SignedShipment> signedShipments(int limit) {
        // 最久签收的优先：提醒确认收货越早越好，积压时先处理等得久的那些
        return DataScopeContext.executeWithoutScope(() ->
                        shipmentMapper.selectList(Wrappers.<FulShipment>lambdaQuery()
                                .eq(FulShipment::getStatus, FulShipment.DELIVERED)
                                .isNotNull(FulShipment::getSignedAt)
                                .orderByAsc(FulShipment::getSignedAt)
                                .last("limit " + Math.max(1, limit))))
                .stream()
                .map(s -> new SignedShipment(s.getShipmentNo(), s.getSubOrderNo(), nzL(s.getSignedAt())))
                .toList();
    }

    @Override
    public List<WxBindTarget> wxBindTargets(int limit) {
        // 还没 token、有单号、在途、且距上次备超过 TTL（没备过的 displayPreparedAt 为空，必被选中）
        long cutoff = System.currentTimeMillis() - traceCacheTtlMinutes * 60_000L;
        return DataScopeContext.executeWithoutScope(() ->
                shipmentMapper.selectList(Wrappers.<FulShipment>lambdaQuery()
                        .in(FulShipment::getStatus, POLL_STATES)
                        .isNull(FulShipment::getDisplayToken)
                        .isNotNull(FulShipment::getWaybillNo)
                        .ne(FulShipment::getWaybillNo, "")
                        .and(w -> w.isNull(FulShipment::getDisplayPreparedAt)
                                .or().lt(FulShipment::getDisplayPreparedAt, cutoff))
                        .orderByAsc(FulShipment::getDisplayPreparedAt)
                        .last("limit " + Math.max(1, limit))))
                .stream()
                .map(s -> new WxBindTarget(s.getShipmentNo(), s.getSubOrderNo(), s.getCarrier(), s.getWaybillNo()))
                .toList();
    }

    @Override
    public void applyWxDisplay(String shipmentNo, String channel, String token, String failReason) {
        // **用 lambdaUpdate 显式 set，不用 updateById**：后者跳过 null 字段（MyBatis-Plus 默认），
        // 成功时清不掉上次的失败原因、也清不掉占位渠道。这里三个字段都要能置空。
        DataScopeContext.executeWithoutScope(() ->
                shipmentMapper.update(null, Wrappers.<FulShipment>lambdaUpdate()
                        .set(FulShipment::getDisplayChannel, channel)
                        .set(FulShipment::getDisplayToken, token)
                        .set(FulShipment::getDisplayFailReason, failReason)
                        .set(FulShipment::getDisplayPreparedAt, System.currentTimeMillis())
                        .eq(FulShipment::getShipmentNo, shipmentNo)));
    }
}
