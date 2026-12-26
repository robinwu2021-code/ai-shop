package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.ExpressCompanies;
import ai.neargo.shop.common.PayModes;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.observability.MdcTasks;
import ai.neargo.shop.spi.fulfillment.ExpressPickupPort;
import ai.neargo.shop.spi.platform.PlatformSwitchPort;
import ai.neargo.shop.spi.user.MerchantDebtPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.trade.entity.OrdExpressPickup;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.mapper.ExpressPickupMapper;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.service.ExpressPickupService;
import ai.neargo.shop.trade.service.MerchantOrderService;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

@Service
public class ExpressPickupServiceImpl implements ExpressPickupService {

    private static final Logger log = LoggerFactory.getLogger(ExpressPickupServiceImpl.class);

    /** 申报重量上下限（克）。上限跟着快递大件口径（德邦大件 30kg），再重的走快运，不是这条路 */
    static final int MIN_WEIGHT_G = 100;
    static final int MAX_WEIGHT_G = 30_000;
    /**
     * 同一张取件单两次提交至少隔这么久（TDD §10）：上一次请求最多还会等 15 秒（连接 5 + 应答 10），
     * 隔开它，对方就不会同时收到两个相同单号。
     */
    private static final Duration RESUBMIT_AFTER = Duration.ofSeconds(60);
    /** 物品名给快递员看，京东、圆通必填。太长的商品名截短 */
    private static final int CARGO_MAX = 20;

    /**
     * 我们的状态只进不退：晚到的旧推送不能把「已取件」拉回「已接单」。
     * 取消与失败不在这条链上 —— 它们只能从取件前进入（见 {@link #nextStatus}）。
     */
    private static final Map<String, Integer> RANK = Map.of(
            OrdExpressPickup.CREATED, 0, OrdExpressPickup.ACCEPTED, 1,
            OrdExpressPickup.PICKED, 2, OrdExpressPickup.DONE, 3);

    private final ExpressPickupPort port;
    private final ExpressPickupMapper pickupMapper;
    private final StoreOrderMapper subOrderMapper;
    private final OrderItemMapper itemMapper;
    private final MerchantQueryPort merchantPort;
    private final MerchantDebtPort debtPort;
    private final MerchantOrderService merchantOrderService;
    private final PlatformSwitchPort switchPort;
    /** 叫件落行那一小段的事务（见 {@link #create}）。setter 注入，不动构造签名 */
    private TransactionTemplate tx;

    @Autowired
    public void setTransactionManager(@Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager) {
        this.tx = new TransactionTemplate(manager);
    }

    public ExpressPickupServiceImpl(ExpressPickupPort port, ExpressPickupMapper pickupMapper,
                                    StoreOrderMapper subOrderMapper, OrderItemMapper itemMapper,
                                    MerchantQueryPort merchantPort, MerchantDebtPort debtPort,
                                    MerchantOrderService merchantOrderService, PlatformSwitchPort switchPort) {
        this.port = port;
        this.pickupMapper = pickupMapper;
        this.subOrderMapper = subOrderMapper;
        this.itemMapper = itemMapper;
        this.merchantPort = merchantPort;
        this.debtPort = debtPort;
        this.merchantOrderService = merchantOrderService;
        this.switchPort = switchPort;
    }

    // ── 商家侧 ───────────────────────────────────────────────────────────

    @Override
    public List<QuoteVO> quotes(String merchantNo, String storeNo, String subOrderNo, BigDecimal weightKg) {
        requireChannel();
        int weightG = grams(weightKg);
        OrdSubOrder sub = requireShippable(merchantNo, storeNo, subOrderNo);
        ExpressPickupPort.Party sender = sender(sub);
        ExpressPickupPort.Party receiver = receiver(sub);
        boolean sandbox = testMode();
        /*
         * 各家并发查：一家 1–3 秒，八家串行就是十几秒，商家早关页面了。
         * 虚拟线程：这是纯等网络的活，不该占公共线程池。
         */
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<CompletableFuture<Optional<ExpressPickupPort.Quote>>> fs = port.carriers().stream()
                    .map(c -> CompletableFuture.supplyAsync(MdcTasks.wrapSupplier(
                            () -> port.quote(c, sender.address(), receiver.address(), weightG, sandbox)), pool))
                    .toList();
            return fs.stream()
                    .map(CompletableFuture::join)
                    .flatMap(Optional::stream)
                    .sorted(Comparator.comparingLong(ExpressPickupPort.Quote::priceMinor))
                    .map(q -> new QuoteVO(q.carrier(), ExpressCompanies.nameOf(q.carrier()),
                            q.priceMinor(), q.listPriceMinor()))
                    .toList();
        }
    }

    @Override
    public PickupVO create(String merchantNo, String storeNo, String subOrderNo, String carrier,
                           BigDecimal weightKg) {
        requireChannel();
        if (carrier == null || !port.carriers().contains(carrier)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        int weightG = grams(weightKg);
        OrdSubOrder sub = requireShippable(merchantNo, storeNo, subOrderNo);
        requireNoneBooked(open(sub.getStoreOrderNo()));
        ExpressPickupPort.Party sender = sender(sub);
        ExpressPickupPort.Party receiver = receiver(sub);

        /*
         * **先落行、再下单**。反过来的话，通道那边已经派了快递员，而我们这边一行都没有 ——
         * 回调来了认不出、运费也记不上。先落的这行在对方拒单时改成 FAILED 留着，排查用；
         * 结果未知时原样留着（进行中、没有通道单号），再点一次就用同一个单号确认，见 {@link #claimResubmit}。
         *
         * **落行与「有没有进行中的取件单」在同一个短事务里、先锁子单行**（上面那句 open() 只是快路径）。此前它
         * 与 insert 之间没有串行点：商家连点两下（或两个店员同时点），两个请求都查到「没有」，
         * 各落一行、各向通道下一单 —— 来两个快递员、运费记两笔。锁在子单上而不是加唯一键：
         * 一张子单本来就只该有一张进行中的取件单，而「进行中」是状态集合，唯一键表达不了。
         * 事务只包落行这一小段、<b>不包通道调用</b>：网络调用期间持着子单行锁，
         * 同单的其它写（发货、售后占位）会被一个第三方接口的延迟拖住。
         */
        Submission s = tx.execute(status -> {
            lockSubOrder(sub);
            Optional<OrdExpressPickup> cur = open(sub.getStoreOrderNo());
            requireNoneBooked(cur);
            return cur.map(c -> new Submission(claimResubmit(c, carrier, weightG), true))
                    .orElseGet(() -> new Submission(book(sub, carrier, weightG), false));
        });
        OrdExpressPickup p = s.pickup();

        ExpressPickupPort.Booked b = port.create(new ExpressPickupPort.CreateCmd(
                p.getPickupNo(), carrier, weightG, cargo(sub), sender, receiver, Boolean.TRUE.equals(p.getSandbox())));
        /*
         * 下面只更新各自那几列、不整行写回：回调可能已经先一步认上这张单并推进了状态，
         * 拿手上这份旧的整行写回去会把它拉回「已下单」。
         */
        if (b.unknown()) {
            log.warn("[express] {} 叫件结果未知 sub={}：{}", p.getPickupNo(), sub.getStoreOrderNo(), b.message());
            throw BizException.of(ErrorCode.EXPRESS_RESULT_UNKNOWN);
        }
        if (!b.ok()) {
            if (s.resubmit()) {
                // 这次被拒（余额不足、签名等）说明不了第一次有没有下单，不能据此改成失败
                log.warn("[express] {} 确认叫件时被拒，结果仍未知：{}", p.getPickupNo(), b.message());
                throw BizException.of(ErrorCode.EXPRESS_VERIFY_FIRST, p.getPickupNo());
            }
            closeUnconfirmed(p, OrdExpressPickup.FAILED, b.message());
            throw BizException.of(ErrorCode.EXPRESS_PROVIDER_REJECTED, nz(b.message()));
        }
        // 下单即出单号的快递（电子面单先出）：先记着，**取件后才回填到子单** —— 取件前还可能取消
        update(p, w -> w.set(OrdExpressPickup::getTaskId, b.taskId())
                .set(OrdExpressPickup::getProviderOrderId, b.orderId())
                .set(b.trackingNo() != null, OrdExpressPickup::getTrackingNo, b.trackingNo()));
        log.info("[express] 代下单 {} sub={} carrier={} weight={}g taskId={}",
                p.getPickupNo(), sub.getStoreOrderNo(), carrier, weightG, b.taskId());
        return toVO(byId(p));
    }

    private record Submission(OrdExpressPickup pickup, boolean resubmit) {
    }

    /** 有一张通道已经认了的取件单就不能再叫；结果未知的那张不拦，走 {@link #claimResubmit} */
    private static void requireNoneBooked(Optional<OrdExpressPickup> cur) {
        if (cur.isPresent() && !cur.get().unconfirmed()) {
            throw BizException.of(ErrorCode.EXPRESS_PICKUP_EXISTS);
        }
    }

    /**
     * 上一张结果未知：用同一个单号再提交一次（TDD §10 AC31）。通道在去重期限内返回第一次的下单内容，
     * 不会重新下单。换了快递或重量就不是同一次叫件，过了期限通道会当新单 —— 两种都要先人工核实。
     * 调用方持着子单行锁。
     */
    private OrdExpressPickup claimResubmit(OrdExpressPickup p, String carrier, int weightG) {
        requireSettled(p);
        if (!carrier.equals(p.getCarrier()) || !Objects.equals(weightG, p.getWeightG())
                || p.getCreatedAt().isBefore(LocalDateTime.now().minus(ExpressPickupPort.DEDUPE_WINDOW))) {
            throw BizException.of(ErrorCode.EXPRESS_VERIFY_FIRST, p.getPickupNo());
        }
        update(p, w -> { });   // 记下这次提交的时刻
        return p;
    }

    /** 上一次提交还可能在途中：既不能再提交，也不能关闭 */
    private static void requireSettled(OrdExpressPickup p) {
        if (p.getUpdatedAt().isAfter(LocalDateTime.now().minus(RESUBMIT_AFTER))) {
            throw BizException.of(ErrorCode.EXPRESS_RESULT_UNKNOWN);
        }
    }

    /** 落一行 CREATED 的取件单。调用方持着子单行锁。 */
    private OrdExpressPickup book(OrdSubOrder sub, String carrier, int weightG) {
        OrdExpressPickup p = new OrdExpressPickup();
        p.setPickupNo(BizKey.next(BizKey.EXPRESS_PICKUP));
        p.setSubOrderNo(sub.getStoreOrderNo());
        p.setOrderNo(sub.getPayGroupNo());
        p.setEntityNo(sub.getEntityNo());
        p.setStoreNo(senderStoreNo(sub));
        p.setProvider(OrdExpressPickup.PROVIDER_KUAIDI100);
        p.setCarrier(carrier);
        p.setStatus(OrdExpressPickup.CREATED);
        p.setWeightG(weightG);
        p.setFreightBookedMinor(0L);
        // 环境在下单这一刻定、并落库：之后开关怎么拨，这一单的取消都回到它下单的那个环境
        p.setSandbox(testMode());
        stamp(p, true);
        DataScopeContext.executeWithoutScope(() -> pickupMapper.insert(p));
        return p;
    }

    @Override
    public PickupVO latest(String merchantNo, String storeNo, String subOrderNo) {
        OrdSubOrder sub = requireOwned(merchantNo, storeNo, subOrderNo);
        OrdExpressPickup p = DataScopeContext.executeWithoutScope(() ->
                pickupMapper.selectOne(Wrappers.<OrdExpressPickup>lambdaQuery()
                        .eq(OrdExpressPickup::getSubOrderNo, sub.getStoreOrderNo())
                        .orderByDesc(OrdExpressPickup::getId)
                        .last("limit 1")));
        return p == null ? null : toVO(p);
    }

    @Override
    public PickupVO cancel(String merchantNo, String storeNo, String subOrderNo, boolean verifiedNotBooked) {
        OrdSubOrder sub = requireOwned(merchantNo, storeNo, subOrderNo);
        OrdExpressPickup p = open(sub.getStoreOrderNo()).orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
        if (OrdExpressPickup.PICKED.equals(p.getStatus())) {
            throw BizException.of(ErrorCode.EXPRESS_NOT_CANCELLABLE);
        }
        if (p.unconfirmed()) {
            return closeAfterVerified(sub, p, verifiedNotBooked);
        }
        if (p.getTaskId() != null) {
            ExpressPickupPort.Booked b = port.cancel(p.getTaskId(), p.getProviderOrderId(), "商家取消",
                    Boolean.TRUE.equals(p.getSandbox()));
            if (!b.ok()) {
                throw BizException.of(ErrorCode.EXPRESS_PROVIDER_REJECTED, nz(b.message()));
            }
        }
        p.setStatus(OrdExpressPickup.CANCELLED);
        p.setFailReason("商家取消");
        save(p);
        log.info("[express] 商家取消 {} sub={}", p.getPickupNo(), sub.getStoreOrderNo());
        return toVO(p);
    }

    /**
     * 关闭一张结果未知的取件单（TDD §10 AC33）。没有通道单号就没法替店员去取消，
     * 所以必须由人先核实对方没有这一单 —— 不核实就放行，等于允许叫来第二个快递员。
     */
    private PickupVO closeAfterVerified(OrdSubOrder sub, OrdExpressPickup p, boolean verifiedNotBooked) {
        if (!verifiedNotBooked) {
            throw BizException.of(ErrorCode.EXPRESS_VERIFY_FIRST, p.getPickupNo());
        }
        tx.executeWithoutResult(status -> {
            lockSubOrder(sub);
            requireSettled(byId(p));
            closeUnconfirmed(p, OrdExpressPickup.CANCELLED, "商家核实未叫到，已关闭");
        });
        OrdExpressPickup now = byId(p);   // 核实期间回调已认上的话没有关掉，如实返回它现在的样子
        log.info("[express] 商家核实后关闭 {} sub={} → {}", p.getPickupNo(), sub.getStoreOrderNo(), now.getStatus());
        return toVO(now);
    }

    // ── 回调 ─────────────────────────────────────────────────────────────

    /*
     * **不开外层事务**，是有意的：里面调的 ship() 自带事务，它一旦抛错会把外层标成只能回滚，
     * catch 住也没用 —— 整条回调提交失败，运费也跟着没记上。
     * 三步各自幂等（ship 同号重发是空操作、欠款按来源号幂等、本行按状态只进不退），
     * 中途断了，通道重推一次就补齐。
     */
    @Override
    public boolean onCallback(String taskId, String sign, String param) {
        Optional<ExpressPickupPort.Callback> parsed = port.parseCallback(taskId, sign, param);
        if (parsed.isEmpty()) {
            log.warn("[express] 回调验签不过或报文坏了 taskId={}", taskId);
            return false;
        }
        ExpressPickupPort.Callback cb = parsed.get();
        /*
         * 认单只用签名覆盖到的标识（通道订单号优先，其次签名里的 taskId）；
         * 表单 taskId 不在签名里，**不能拿它选行** —— 否则一条自己的合法回调改个 taskId
         * 就能推动别人的取件单。表单 taskId 只做比对：与选中行对不上就不认。
         */
        if (cb.orderId() == null && cb.taskId() == null) {
            log.warn("[express] 回调签名报文里没有 orderId / taskId，无从认单 taskId(表单)={}", taskId);
            return false;
        }
        OrdExpressPickup p = DataScopeContext.executeWithoutScope(() ->
                pickupMapper.selectOne(Wrappers.<OrdExpressPickup>lambdaQuery()
                        .eq(cb.orderId() != null, OrdExpressPickup::getProviderOrderId, cb.orderId())
                        .eq(cb.orderId() == null, OrdExpressPickup::getTaskId, cb.taskId())
                        .last("limit 1")));
        if (p == null) {
            p = adopt(cb, taskId);
        }
        if (p == null) {
            // 报文没带我方单号、又对不上通道单号：回失败让通道重推，不丢这条
            log.warn("[express] 回调认不出取件单 orderId={} taskId={} status={}",
                    cb.orderId(), cb.taskId(), cb.providerStatus());
            return false;
        }
        if ((cb.taskId() != null && !cb.taskId().equals(p.getTaskId()))
                || (taskId != null && !taskId.isBlank() && !taskId.trim().equals(p.getTaskId()))) {
            log.warn("[express] 回调标识互相矛盾，不认 pickupNo={} 行taskId={} 签名taskId={} 表单taskId={}",
                    p.getPickupNo(), p.getTaskId(), cb.taskId(), taskId);
            return false;
        }

        p.setProviderStatus(cb.providerStatus());
        if (cb.trackingNo() != null) {
            p.setTrackingNo(cb.trackingNo());
        }
        if (cb.courierName() != null) {
            p.setCourierName(cb.courierName());
        }
        if (cb.courierMobile() != null) {
            p.setCourierMobile(cb.courierMobile());
        }
        if (cb.chargedWeightG() != null) {
            p.setChargedWeightG(cb.chargedWeightG());
        }
        if (cb.freightMinor() != null) {
            p.setFreightMinor(cb.freightMinor());
        }
        if (cb.listPriceMinor() != null) {
            p.setListPriceMinor(cb.listPriceMinor());
        }
        String next = nextStatus(p.getStatus(), cb.providerStatus());
        if (!next.equals(p.getStatus())) {
            log.info("[express] {} {} → {}（通道 {}）", p.getPickupNo(), p.getStatus(), next, cb.providerStatus());
            p.setStatus(next);
            if (OrdExpressPickup.CANCELLED.equals(next) || OrdExpressPickup.FAILED.equals(next)) {
                p.setFailReason(truncate(cb.message(), 255));
            }
        }
        boolean handedOver = OrdExpressPickup.PICKED.equals(p.getStatus())
                || OrdExpressPickup.DONE.equals(p.getStatus());
        if (handedOver) {
            shipIfNeeded(p);
            bookFreight(p);
        }
        save(p);
        return true;
    }

    /**
     * 叫件时没拿到通道单号的取件单：用签名报文里的我方单号认上，补回通道单号（TDD §10 AC32）。
     *
     * <p>表单 taskId 不在签名里，照旧不拿它选行；这里只在行已由签名内容选定之后记下它 ——
     * 之后取消要用，而快递100 的签名报文里没有这个字段。
     *
     * <p>已经关闭或记成失败的也认：回调本身就证明对方收了单，当成没有的话，快递员上门了而我们这边看不见、运费也记不上。
     */
    private OrdExpressPickup adopt(ExpressPickupPort.Callback cb, String formTaskId) {
        String providerTaskId = cb.taskId() != null ? cb.taskId() : formTaskId == null ? "" : formTaskId.trim();
        if (cb.thirdOrderNo() == null || cb.orderId() == null || providerTaskId.isEmpty()) {
            return null;
        }
        OrdExpressPickup p = DataScopeContext.executeWithoutScope(() ->
                pickupMapper.selectOne(Wrappers.<OrdExpressPickup>lambdaQuery()
                        .eq(OrdExpressPickup::getPickupNo, cb.thirdOrderNo())
                        .isNull(OrdExpressPickup::getTaskId)
                        .isNull(OrdExpressPickup::getProviderOrderId)));
        if (p == null) {
            return null;
        }
        log.warn("[express] {} 叫件结果由回调补上（原状态 {}）orderId={}", p.getPickupNo(), p.getStatus(), cb.orderId());
        p.setTaskId(providerTaskId);
        p.setProviderOrderId(cb.orderId());
        p.setStatus(OrdExpressPickup.CREATED);
        return p;
    }

    /**
     * 通道状态码 → 我们的状态（TDD §2 状态映射）。
     *
     * <p>取消 / 失败只在取件前生效：已取件之后通道再推「取消」，货已经在快递手里了，
     * 不能让运单号回填过的单子显示成「已取消」。{@code 166 订单复活}反过来 —— 取消了但包裹其实发出去了。
     */
    static String nextStatus(String cur, int providerStatus) {
        String mapped = switch (providerStatus) {
            case 0 -> OrdExpressPickup.CREATED;
            case 1, 2, 200, 302 -> OrdExpressPickup.ACCEPTED;
            case 10, 101, 400, 166 -> OrdExpressPickup.PICKED;
            case 13, 14, 15 -> OrdExpressPickup.DONE;
            case 9, 99 -> OrdExpressPickup.CANCELLED;
            case 11, 12, 201, 610 -> OrdExpressPickup.FAILED;
            default -> null;   // 155 修改重量等：只更新数，不动状态
        };
        if (mapped == null || mapped.equals(cur)) {
            return cur;
        }
        boolean curEnded = OrdExpressPickup.CANCELLED.equals(cur) || OrdExpressPickup.FAILED.equals(cur);
        if (curEnded) {
            return providerStatus == 166 ? OrdExpressPickup.PICKED : cur;
        }
        if (OrdExpressPickup.CANCELLED.equals(mapped) || OrdExpressPickup.FAILED.equals(mapped)) {
            return RANK.get(cur) < RANK.get(OrdExpressPickup.PICKED) ? mapped : cur;
        }
        return RANK.get(mapped) > RANK.get(cur) ? mapped : cur;
    }

    /**
     * 取件后回填运单号 —— **走原发货链路**（状态迁移、留痕、微信发货上报都在那里）。
     *
     * <p>商家已经手动填过运单号的不覆盖：那是他自己的决定，两个单号打架时以人为准，
     * 这一张取件单照样记运费（快递员确实上门了）。
     */
    private void shipIfNeeded(OrdExpressPickup p) {
        if (p.getTrackingNo() == null) {
            log.warn("[express] {} 已取件但通道没给运单号，等下一条推送", p.getPickupNo());
            return;
        }
        OrdSubOrder sub = DataScopeContext.executeWithoutScope(() ->
                subOrderMapper.selectOne(Wrappers.<OrdSubOrder>lambdaQuery()
                        .eq(OrdSubOrder::getStoreOrderNo, p.getSubOrderNo())
                        .last("limit 1")));
        if (sub == null || !OrdSubOrder.WAIT_FULFILL.equals(sub.getStatus())) {
            if (sub != null && !p.getTrackingNo().equals(sub.getExpressNo())) {
                log.warn("[express] {} 取件时子单 {} 已是 {}（运单号 {}），不覆盖", p.getPickupNo(),
                        p.getSubOrderNo(), sub.getStatus(), sub.getExpressNo());
            }
            return;
        }
        try {
            merchantOrderService.ship(sub.getEntityNo(), null, sub.getStoreOrderNo(), p.getTrackingNo(), p.getCarrier());
            log.info("[express] {} 取件回填运单号 sub={} no={}", p.getPickupNo(), sub.getStoreOrderNo(), p.getTrackingNo());
        } catch (BizException e) {
            // 回填失败不能让回调整体失败：运费照记，运营看得到这张取件单，商家也能手填
            log.error("[express] {} 回填运单号失败 sub={}：{}", p.getPickupNo(), sub.getStoreOrderNo(), e.getMessage());
        }
    }

    /**
     * 运费记商家欠款。按「累计运费」记差额：改重之后运费变高，补记差价；变低不冲回（欠款只增不减，
     * 多记的由运营在欠款页处理）。来源号带上累计额，重复推送同一个数不会多记。
     */
    private void bookFreight(OrdExpressPickup p) {
        if (Boolean.TRUE.equals(p.getSandbox())) {
            // 测试环境的运费是假的，平台也没付这笔钱 —— 记进商家欠款就是凭空让他欠一笔（§7 AC11）
            return;
        }
        long freight = p.getFreightMinor() == null ? 0L : p.getFreightMinor();
        long booked = p.getFreightBookedMinor() == null ? 0L : p.getFreightBookedMinor();
        if (freight <= booked) {
            if (freight < booked) {
                log.warn("[express] {} 运费从 {} 降到 {} 分，已记欠款不冲回", p.getPickupNo(), booked, freight);
            }
            return;
        }
        String reason = "快递运费 · " + ExpressCompanies.nameOf(p.getCarrier())
                + (p.getTrackingNo() == null ? "" : " " + p.getTrackingNo());
        debtPort.incur(p.getEntityNo(), freight - booked, MerchantDebtPort.SOURCE_EXPRESS,
                p.getPickupNo() + "#" + freight, reason);
        p.setFreightBookedMinor(freight);
    }

    // ── 校验与取数 ───────────────────────────────────────────────────────

    private boolean testMode() {
        return switchPort.bool(PayModes.EXPRESS_TEST_MODE_FLAG, false);
    }

    private void requireChannel() {
        if (!port.enabled()) {
            throw BizException.of(ErrorCode.EXPRESS_CHANNEL_OFF);
        }
    }

    private OrdSubOrder requireOwned(String merchantNo, String storeNo, String subOrderNo) {
        OrdSubOrder sub = DataScopeContext.executeWithoutScope(() ->
                subOrderMapper.selectOne(Wrappers.<OrdSubOrder>lambdaQuery()
                        .eq(OrdSubOrder::getStoreOrderNo, subOrderNo)
                        .eq(OrdSubOrder::getEntityNo, merchantNo)
                        .eq(storeNo != null && !storeNo.isBlank(), OrdSubOrder::getStoreNo, storeNo)
                        .last("limit 1")));
        if (sub == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return sub;
    }

    /** 快递单、已付款待发货。其它状态叫快递没有意义（没付钱 / 已发出 / 已取消） */
    private OrdSubOrder requireShippable(String merchantNo, String storeNo, String subOrderNo) {
        OrdSubOrder sub = requireOwned(merchantNo, storeNo, subOrderNo);
        if (!OrdSubOrder.EXPRESS.equals(sub.getFulfillment())
                || !OrdSubOrder.WAIT_FULFILL.equals(sub.getStatus())) {
            throw BizException.of(ErrorCode.ORDER_STATE_ILLEGAL);
        }
        return sub;
    }

    private String senderStoreNo(OrdSubOrder sub) {
        if (sub.getStoreNo() != null && !sub.getStoreNo().isBlank()) {
            return sub.getStoreNo();
        }
        return merchantPort.defaultStoreNo(sub.getEntityNo()).orElse(null);
    }

    private ExpressPickupPort.Party sender(OrdSubOrder sub) {
        MerchantQueryPort.StoreSender s = merchantPort.storeSender(sub.getEntityNo(), senderStoreNo(sub))
                .orElseThrow(() -> BizException.of(ErrorCode.EXPRESS_SENDER_INCOMPLETE));
        if (isBlank(s.address()) || isBlank(s.mobile())) {
            throw BizException.of(ErrorCode.EXPRESS_SENDER_INCOMPLETE);
        }
        String name = isBlank(s.name()) ? nz(sub.getEntityName()) : s.name();
        return new ExpressPickupPort.Party(name, s.mobile(), s.address());
    }

    private static ExpressPickupPort.Party receiver(OrdSubOrder sub) {
        if (isBlank(sub.getReceiverName()) || isBlank(sub.getReceiverPhone()) || isBlank(sub.getReceiverAddress())) {
            // 快递单下单时取不到收件地址是允许的（见 OrderServiceImpl 的收件人快照注释），到这一步就叫不了快递
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        return new ExpressPickupPort.Party(sub.getReceiverName(), sub.getReceiverPhone(), sub.getReceiverAddress());
    }

    private String cargo(OrdSubOrder sub) {
        OrdItem first = DataScopeContext.executeWithoutScope(() ->
                itemMapper.selectOne(Wrappers.<OrdItem>lambdaQuery()
                        .eq(OrdItem::getStoreOrderNo, sub.getStoreOrderNo())
                        .orderByAsc(OrdItem::getId)
                        .last("limit 1")));
        String title = first == null || isBlank(first.getTitle()) ? "日用品" : first.getTitle().trim();
        return truncate(title, CARGO_MAX);
    }

    private Optional<OrdExpressPickup> open(String subOrderNo) {
        return Optional.ofNullable(DataScopeContext.executeWithoutScope(() ->
                pickupMapper.selectOne(Wrappers.<OrdExpressPickup>lambdaQuery()
                        .eq(OrdExpressPickup::getSubOrderNo, subOrderNo)
                        .in(OrdExpressPickup::getStatus, OrdExpressPickup.OPEN)
                        .orderByDesc(OrdExpressPickup::getId)
                        .last("limit 1"))));
    }

    static int grams(BigDecimal kg) {
        if (kg == null) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        int g = kg.movePointRight(3).setScale(0, RoundingMode.HALF_UP).intValue();
        if (g < MIN_WEIGHT_G || g > MAX_WEIGHT_G) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        return g;
    }

    private void lockSubOrder(OrdSubOrder sub) {
        DataScopeContext.executeWithoutScope(() -> subOrderMapper.selectOne(Wrappers.<OrdSubOrder>lambdaQuery()
                .eq(OrdSubOrder::getStoreOrderNo, sub.getStoreOrderNo()).last("FOR UPDATE")));
    }

    private OrdExpressPickup byId(OrdExpressPickup p) {
        return DataScopeContext.executeWithoutScope(() -> pickupMapper.selectById(p.getId()));
    }

    /** 结束一张还没有通道单号的取件单。回调已经认上的不动 */
    private void closeUnconfirmed(OrdExpressPickup p, String status, String reason) {
        update(p, w -> w.set(OrdExpressPickup::getStatus, status)
                .set(OrdExpressPickup::getFailReason, truncate(reason, 255))
                .isNull(OrdExpressPickup::getTaskId).isNull(OrdExpressPickup::getProviderOrderId));
    }

    /** 只更新给定的几列 */
    private void update(OrdExpressPickup p, Consumer<LambdaUpdateWrapper<OrdExpressPickup>> change) {
        LambdaUpdateWrapper<OrdExpressPickup> w = Wrappers.<OrdExpressPickup>lambdaUpdate()
                .eq(OrdExpressPickup::getId, p.getId())
                .set(OrdExpressPickup::getUpdatedAt, LocalDateTime.now());
        change.accept(w);
        DataScopeContext.executeWithoutScope(() -> pickupMapper.update(null, w));
    }

    private void save(OrdExpressPickup p) {
        stamp(p, false);
        DataScopeContext.executeWithoutScope(() -> pickupMapper.updateById(p));
    }

    private static void stamp(OrdExpressPickup p, boolean isNew) {
        LocalDateTime now = LocalDateTime.now();
        if (isNew) {
            p.setTenantNo("MAIN");
            p.setCreatedAt(now);
            p.setCreatedBy("MERCHANT");
            p.setVersion(0L);
            p.setDeleted(0);
        }
        p.setUpdatedAt(now);
        p.setUpdatedBy(isNew ? "MERCHANT" : "EXPRESS");
    }

    private static PickupVO toVO(OrdExpressPickup p) {
        long created = p.getCreatedAt() == null ? 0L
                : p.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        return new PickupVO(p.getPickupNo(), p.getCarrier(), ExpressCompanies.nameOf(p.getCarrier()),
                p.getStatus(), p.getTrackingNo(), Objects.requireNonNullElse(p.getWeightG(), 0),
                p.getChargedWeightG(), p.getFreightMinor(), p.getCourierName(), p.getCourierMobile(),
                p.getFailReason(), created, Boolean.TRUE.equals(p.getSandbox()), p.unconfirmed());
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() > max ? s.substring(0, max) : s;
    }
}
