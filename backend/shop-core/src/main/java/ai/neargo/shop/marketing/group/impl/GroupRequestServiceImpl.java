package ai.neargo.shop.marketing.group.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.marketing.group.GroupRequestService;
import ai.neargo.shop.marketing.group.dto.GroupRequestVOs.MerchantBriefVO;
import ai.neargo.shop.marketing.group.dto.GroupRequestVOs.NeighbourVO;
import ai.neargo.shop.marketing.group.dto.GroupRequestVOs.OpsQuoteVO;
import ai.neargo.shop.marketing.group.dto.GroupRequestVOs.QuoteHistoryVO;
import ai.neargo.shop.marketing.group.dto.GroupRequestVOs.QuoteRevisionVO;
import ai.neargo.shop.marketing.group.dto.GroupRequestVOs.QuoteVO;
import ai.neargo.shop.marketing.group.dto.GroupRequestVOs.RequestVO;
import ai.neargo.shop.marketing.group.entity.MktQuote;
import ai.neargo.shop.marketing.group.entity.MktQuoteRevision;
import ai.neargo.shop.marketing.group.entity.MktRequest;
import ai.neargo.shop.marketing.group.entity.MktRequestInterest;
import ai.neargo.shop.marketing.group.mapper.GroupMappers.QuoteMapper;
import ai.neargo.shop.marketing.group.mapper.GroupMappers.QuoteRevisionMapper;
import ai.neargo.shop.marketing.group.mapper.GroupMappers.RequestInterestMapper;
import ai.neargo.shop.marketing.group.mapper.GroupMappers.RequestMapper;
import ai.neargo.shop.spi.user.MerchantGovernPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.PickupQueryPort;
import ai.neargo.shop.spi.user.UserQueryPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 求团与商家报价。
 *
 * <p>ADR-003 的三件事都落在这里：
 * <ul>
 *   <li>{@link #choose} —— 选定即**锁价**（写 {@code lockedPrice} 快照）</li>
 *   <li>{@link #quote} / {@link #revise} —— 改价**留痕**，涨价单独标记</li>
 *   <li>{@link #toQuoteVO} —— 报价卡上**公示毁约次数**</li>
 * </ul>
 * 少任何一件，「报价不做事前审核」都会退化成「随便报低价钓单再涨价」。
 */
@Service
public class GroupRequestServiceImpl implements GroupRequestService {

    private final RequestMapper requestMapper;
    private final RequestInterestMapper interestMapper;
    private final QuoteMapper quoteMapper;
    private final QuoteRevisionMapper revisionMapper;
    private final MerchantQueryPort merchantPort;
    private final UserQueryPort userPort;
    private final PickupQueryPort pickupPort;
    private final MerchantGovernPort governPort;
    private final ObjectMapper json;

    public GroupRequestServiceImpl(RequestMapper requestMapper,
                                   RequestInterestMapper interestMapper,
                                   QuoteMapper quoteMapper,
                                   QuoteRevisionMapper revisionMapper,
                                   MerchantQueryPort merchantPort,
                                   UserQueryPort userPort,
                                   PickupQueryPort pickupPort,
                                   MerchantGovernPort governPort,
                                   ObjectMapper json) {
        this.requestMapper = requestMapper;
        this.interestMapper = interestMapper;
        this.quoteMapper = quoteMapper;
        this.revisionMapper = revisionMapper;
        this.merchantPort = merchantPort;
        this.userPort = userPort;
        this.pickupPort = pickupPort;
        this.governPort = governPort;
        this.json = json;
    }


    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public RequestVO createRequest(CreateRequestCommand cmd) {
        MktRequest r = new MktRequest();
        r.setRequestNo(BizKey.next(BizKey.GROUP_REQUEST));
        r.setOwnerId(SecurityUtils.currentUserNo());
        r.setTitle(cmd.title());
        r.setDescription(cmd.description());
        r.setImages(writeJson(cmd.images()));
        r.setExpectCount(Math.max(cmd.expectCount(), 1));
        r.setInterestCount(0);
        r.setStatus(MktRequest.COLLECTING);
        r.setEndAt(System.currentTimeMillis()
                + Duration.ofDays(Math.max(cmd.days(), 1)).toMillis());
        scoped(() -> requestMapper.insert(r));
        return toRequestVO(r, false);
    }

    @Override
    public List<RequestVO> requestList() {
        String userNo = SecurityUtils.currentUserNoOrNull();
        return scoped(() -> requestMapper.selectList(Wrappers.<MktRequest>lambdaQuery()
                        .ne(MktRequest::getStatus, MktRequest.CLOSED)
                        .orderByDesc(MktRequest::getId))).stream()
                .map(r -> toRequestVO(r, userNo != null && findInterest(r.getRequestNo(), userNo) != null))
                .toList();
    }

    @Override
    public RequestVO requestDetail(String requestNo) {
        MktRequest r = requireRequest(requestNo);
        String userNo = SecurityUtils.currentUserNoOrNull();
        return toRequestVO(r, userNo != null && findInterest(requestNo, userNo) != null);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public RequestVO toggleInterest(String requestNo) {
        String userNo = SecurityUtils.currentUserNo();
        MktRequest r = requireRequest(requestNo);

        MktRequestInterest existing = findInterest(requestNo, userNo);
        if (existing != null) {
            scoped(() -> interestMapper.deleteById(existing.getId()));
            r.setInterestCount(Math.max(nz(r.getInterestCount()) - 1, 0));
            scoped(() -> requestMapper.updateById(r));
            return toRequestVO(r, false);
        }
        MktRequestInterest i = new MktRequestInterest();
        i.setRequestNo(requestNo);
        i.setUserNo(userNo);
        i.setAt(System.currentTimeMillis());
        scoped(() -> interestMapper.insert(i));
        r.setInterestCount(nz(r.getInterestCount()) + 1);
        scoped(() -> requestMapper.updateById(r));
        return toRequestVO(r, true);
    }

    @Override
    public List<QuoteVO> quotes(String requestNo) {
        // 按单价升序：用户第一眼该看到最便宜的
        return scoped(() -> quoteMapper.selectList(Wrappers.<MktQuote>lambdaQuery()
                        .eq(MktQuote::getRequestNo, requestNo)
                        .eq(MktQuote::getStatus, "ACTIVE"))).stream()
                .sorted(Comparator.comparingLong(q -> nz(q.getUnitPriceMinor())))
                .map(this::toQuoteVO).toList();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public RequestVO choose(String requestNo, String quoteNo) {
        MktRequest r = requireRequest(requestNo);
        // ownerId 是团实例上的字段：只有发起人能选定（ADR-004，不是身份）
        if (!r.getOwnerId().equals(SecurityUtils.currentUserNo())) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        if (r.getChosenQuoteNo() != null) {
            // 锁价即定局。要换得先关单重发 —— 允许改选等于允许发起人来回压价
            throw BizException.of(ErrorCode.ORDER_STATE_ILLEGAL);
        }
        MktQuote q = requireQuote(quoteNo);
        if (!q.getRequestNo().equals(requestNo)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }

        r.setChosenQuoteNo(quoteNo);
        // ★ 锁价：存的是**此刻的价格快照**，之后商家改价不影响这一单
        r.setLockedPrice(q.getUnitPriceMinor());
        r.setStatus(MktRequest.LOCKED);
        scoped(() -> requestMapper.updateById(r));

        q.setChosen(true);
        scoped(() -> quoteMapper.updateById(q));
        return toRequestVO(r, false);
    }

    @Override
    public List<QuoteRevisionVO> priceHistory(String requestNo) {
        return scoped(() -> revisionMapper.selectList(Wrappers.<MktQuoteRevision>lambdaQuery()
                        .eq(MktQuoteRevision::getRequestNo, requestNo)
                        .orderByAsc(MktQuoteRevision::getId))).stream()
                .map(rev -> new QuoteRevisionVO(rev.getQuoteNo(),
                        merchantNameOf(rev.getEntityNo()),
                        nz(rev.getFromPriceMinor()), nz(rev.getToPriceMinor()),
                        Boolean.TRUE.equals(rev.getRaised()), nz(rev.getAt())))
                .toList();
    }

    // ---------------------------------------------------------------- B 端报价

    @Override
    public List<RequestVO> pool() {
        return scoped(() -> requestMapper.selectList(Wrappers.<MktRequest>lambdaQuery()
                        .in(MktRequest::getStatus, List.of(MktRequest.COLLECTING, MktRequest.QUOTED))
                        .orderByDesc(MktRequest::getId))).stream()
                .map(r -> toRequestVO(r, false)).toList();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public QuoteVO quote(String merchantNo, String requestNo, QuoteCommand cmd) {
        MktRequest r = requireRequest(requestNo);
        if (r.getChosenQuoteNo() != null || MktRequest.CLOSED.equals(r.getStatus())) {
            /*
             * 已锁价的单不再接受报价：接受了也没意义，只会让商家以为还有机会。
             *
             * ⚠️ **{@link #revise} 在同样的情况下是放行的，这是有意的** ——
             * 那条路改的是「我这张报价的挂牌价」，对后续邻居仍然有效；
             * 这条路问的是「这张需求单还收不收报价」，答案是不收。
             * 两个入口做同一件事而口径相反，看着像不一致，实际是两个问题。
             * `M6cGroupFlowTest.quoteAndReviseDifferAfterLock` 把这个差异钉住了。
             */
            throw BizException.of(ErrorCode.ORDER_STATE_ILLEGAL);
        }

        MktQuote existing = scoped(() -> quoteMapper.selectOne(Wrappers.<MktQuote>lambdaQuery()
                .eq(MktQuote::getRequestNo, requestNo)
                .eq(MktQuote::getEntityNo, merchantNo).last("limit 1")));
        if (existing != null) {
            // 二次报价 = 改价，同样要留痕
            return doRevise(existing, cmd.unitPriceMinor(), cmd);
        }

        MktQuote q = new MktQuote();
        q.setQuoteNo(BizKey.next(BizKey.QUOTE));
        q.setRequestNo(requestNo);
        q.setEntityNo(merchantNo);
        q.setUnitPriceMinor(cmd.unitPriceMinor());
        q.setMinQty(Math.max(cmd.minQty(), 1));
        q.setNote(cmd.note());
        q.setValidUntil(System.currentTimeMillis()
                + Duration.ofDays(Math.max(cmd.validDays(), 1)).toMillis());
        q.setRevisionCount(0);
        q.setChosen(false);
        q.setStatus("ACTIVE");
        scoped(() -> quoteMapper.insert(q));

        if (MktRequest.COLLECTING.equals(r.getStatus())) {
            r.setStatus(MktRequest.QUOTED);
            scoped(() -> requestMapper.updateById(r));
        }
        return toQuoteVO(q);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public QuoteVO revise(String merchantNo, String quoteNo, QuoteCommand cmd) {
        MktQuote q = requireQuote(quoteNo);
        if (!q.getEntityNo().equals(merchantNo)) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        /*
         * ⚠️ **这里刻意不判「已锁价」，与 {@link #quote} 不同** ——
         * 锁价保护的是**快照**（被选中那一刻的价写进 chosenQuote，此后成交按它算），
         * 不是禁止商家改自己的挂牌价：那张报价对**后续**邻居仍然有效。
         * `M6cGroupFlowTest.chosenQuoteLocksPrice` 锁住了这个行为。
         *
         * 而 quote() 在锁价后直接拒（「接受了也没意义，只会让商家以为还有机会」）。
         * 两个入口对同一件事口径不同，**目前没有实际后果**（端上只走 quote），
         * 但它是一条等着被踩的缝：哪天有人接了 revise，改价的规则会随入口而变。
         * 见 docs/technical/design/B端权限对接-整改清单.md B1。
         */
        return doRevise(q, cmd.unitPriceMinor(), cmd);
    }

    /** 改价：**先留痕再改值**。反过来的话，异常中断时会留下改了价却没有记录的报价。 */
    private QuoteVO doRevise(MktQuote q, long newPrice, QuoteCommand cmd) {
        long oldPrice = nz(q.getUnitPriceMinor());
        if (newPrice != oldPrice) {
            MktQuoteRevision rev = new MktQuoteRevision();
            rev.setQuoteNo(q.getQuoteNo());
            rev.setRequestNo(q.getRequestNo());
            rev.setEntityNo(q.getEntityNo());
            rev.setFromPriceMinor(oldPrice);
            rev.setToPriceMinor(newPrice);
            rev.setRaised(newPrice > oldPrice);
            rev.setAt(System.currentTimeMillis());
            rev.setTenantNo("MAIN");
            rev.setCreatedAt(LocalDateTime.now());
            scoped(() -> revisionMapper.insert(rev));

            q.setUnitPriceMinor(newPrice);
            q.setRevisionCount(nz(q.getRevisionCount()) + 1);
        }
        if (cmd.minQty() > 0) {
            q.setMinQty(cmd.minQty());
        }
        if (cmd.note() != null) {
            q.setNote(cmd.note());
        }
        scoped(() -> quoteMapper.updateById(q));
        return toQuoteVO(q);
    }

    @Override
    @Transactional
    public RequestVO confirmRequest(String requestNo) {
        String userNo = SecurityUtils.currentUserNo();
        MktRequest r = requireRequest(requestNo);
        // 只有发起人能收口自己的需求单
        if (!userNo.equals(r.getOwnerId())) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        // 没选定报价就没有可确认的东西
        if (r.getChosenQuoteNo() == null || r.getChosenQuoteNo().isBlank()) {
            throw BizException.of(ErrorCode.ORDER_STATE_ILLEGAL);
        }
        // LOCKED（已锁价）→ CONFIRMED（发起人确认收货），需求单到此收口
        r.setStatus(MktRequest.CONFIRMED);
        scoped(() -> requestMapper.updateById(r));
        return toRequestVO(r, false);
    }

    private RequestVO toRequestVO(MktRequest r, boolean interested) {
        List<QuoteVO> quotes = quotes(r.getRequestNo());
        QuoteVO chosen = r.getChosenQuoteNo() == null ? null : toChosenQuoteVO(r);
        var owner = userPort.find(r.getOwnerId());
        var pickup = r.getPickupNo() == null ? Optional.<PickupQueryPort.PickupBrief>empty()
                : pickupPort.find(r.getPickupNo());
        return new RequestVO(r.getRequestNo(), r.getTitle(), r.getDescription(),
                readList(r.getImages()), r.getOwnerId(),
                owner.map(UserQueryPort.UserBrief::nickname).orElse("邻居"),
                owner.map(UserQueryPort.UserBrief::avatar).orElse(""),
                r.getPickupNo(), pickup.map(PickupQueryPort.PickupBrief::name).orElse(""),
                nz(r.getExpectCount()), r.getBudgetMinor(),
                nz(r.getInterestCount()), interested,
                neighbours(r.getRequestNo()),
                r.getStatus(), quotes, chosen,
                r.getCreatedAt() == null ? 0L
                        : r.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                nz(r.getEndAt()),
                r.getGroupNo(), r.getLockedPrice());
    }

    /** +1 的邻居头像墙。**只取前 12 个**：这是展示，不是名单，全量对页面没有用处。 */
    private List<NeighbourVO> neighbours(String requestNo) {
        return scoped(() -> interestMapper.selectList(Wrappers.<MktRequestInterest>lambdaQuery()
                        .eq(MktRequestInterest::getRequestNo, requestNo)
                        .orderByAsc(MktRequestInterest::getId).last("limit 12"))).stream()
                .map(i -> userPort.find(i.getUserNo())
                        .map(u -> new NeighbourVO(u.avatar() == null ? "" : u.avatar(),
                                u.nickname()))
                        .orElseGet(() -> new NeighbourVO("", "邻居")))
                .toList();
    }

    /**
     * 选定报价的展示：单价用 {@code request.lockedPrice}（**快照**），
     * 不是报价表里的当前价 —— 商家事后改价不该影响已锁的单。
     */
    private QuoteVO toChosenQuoteVO(MktRequest r) {
        MktQuote q = scoped(() -> quoteMapper.selectOne(Wrappers.<MktQuote>lambdaQuery()
                .eq(MktQuote::getQuoteNo, r.getChosenQuoteNo()).last("limit 1")));
        if (q == null) {
            return null;
        }
        QuoteVO vo = toQuoteVO(q);
        // 价用锁定快照，其余照抄；locked=true —— 这一条正是「已锁价」的那条
        return new QuoteVO(vo.quoteNo(), vo.requestNo(), vo.merchant(),
                nz(r.getLockedPrice()), vo.minCount(), vo.desc(),
                vo.validUntil(), vo.createdAt(), true, vo.revisions(), true, vo.status());
    }


    @Override
    public List<RequestVO> opsDemands(String status) {
        /*
         * 不带 userNo 条件 —— 这是平台视角，运营要看到所有邻居的需求单。
         * requestList() 按当前登录者过滤，两者的区别就在这一行。
         * scoped() = executeWithoutScope，需求单无商家数据域，跑起来一样。
         */
        String userNo = null; // 平台侧不带「我参没参团」的 interested 标记
        return scoped(() -> requestMapper.selectList(Wrappers.<MktRequest>lambdaQuery()
                        .eq(status != null && !status.isBlank(), MktRequest::getStatus, status)
                        .orderByDesc(MktRequest::getId)))
                .stream().map(r -> toRequestVO(r, false)).toList();
    }

    @Override
    public List<OpsQuoteVO> opsQuotes(String status) {
        // 不用 scoped()：运营端的全量报价队列，走数据域：配了商家域的运营只看得到那一家
        var rows = quoteMapper.selectList(Wrappers.<MktQuote>lambdaQuery()
                .eq(status != null && !status.isBlank(), MktQuote::getStatus, status)
                .orderByDesc(MktQuote::getId));
        /*
         * 需求标题一次批量取，不在循环里逐条查 —— 报价列表按需求聚集，
         * 逐条查会对同一个 request_no 查很多遍。
         */
        var titles = requestTitles(rows.stream().map(MktQuote::getRequestNo).toList());
        return rows.stream().map(q -> toOpsQuoteVO(q, titles)).toList();
    }

    /** 需求单号 → 标题。取不到的不放进 map，让调用方落到空串 */
    private Map<String, String> requestTitles(List<String> requestNos) {
        var ids = requestNos.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        return scoped(() -> requestMapper.selectList(Wrappers.<MktRequest>lambdaQuery()
                        .in(MktRequest::getRequestNo, ids))).stream()
                .filter(r -> r.getTitle() != null)
                .collect(Collectors.toMap(
                        MktRequest::getRequestNo, MktRequest::getTitle, (a, b) -> a));
    }

    private OpsQuoteVO toOpsQuoteVO(MktQuote q, Map<String, String> titles) {
        return new OpsQuoteVO(
                q.getQuoteNo(), q.getRequestNo(),
                // 取不到给空串而不是编一个 —— 运营在这一列上认单
                titles.getOrDefault(q.getRequestNo(), ""),
                q.getEntityNo(), merchantNameOf(q.getEntityNo()),
                nz(q.getUnitPriceMinor()), nz(q.getMinQty()), nz(q.getValidUntil()),
                nz(q.getRevisionCount()),
                // 由状态推出，不让端上再判一次 —— 两处各判一次迟早分岔
                MktQuote.BREACH.equals(q.getStatus()),
                q.getStatus() == null ? MktQuote.ACTIVE : q.getStatus(),
                millis(q.getCreatedAt()));
    }

    private static long millis(LocalDateTime t) {
        return t == null ? 0L
                : t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public QuoteVO opsRevisePrice(String quoteNo, long unitPriceMinor, String reason, String operatorNo) {
        if (unitPriceMinor <= 0) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        MktQuote q = requireQuote(quoteNo);
        if (MktQuote.BREACH.equals(q.getStatus())) {
            // 已判毁约的报价不再改价：改了也没人会按它成交，只会让价格历史更难读
            throw BizException.of(ErrorCode.CONFLICT);
        }
        // 走与商家改价同一条留痕路径 —— 公示给用户的是同一份价格历史，
        // 平台改的那一笔不该长得不一样
        return doRevise(q, unitPriceMinor,
                new QuoteCommand(unitPriceMinor, nz(q.getMinQty()), q.getNote(), 0));
    }

    @Override
    @Transactional
    public QuoteVO markBreach(String quoteNo, String detail, String operatorNo) {
        if (detail == null || detail.isBlank()) {
            // 没有事实的处置在申诉时站不住 —— 与 mch_violation.detail 的必填是同一条规矩
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        MktQuote q = requireQuote(quoteNo);
        if (MktQuote.BREACH.equals(q.getStatus())) {
            return toQuoteVO(q);   // 幂等：重复判定不叠加违规记录
        }
        q.setStatus(MktQuote.BREACH);
        scoped(() -> quoteMapper.updateById(q));
        /*
         * 经 Port 写商家违规，而不是直接碰 mch_violation：营销域依赖商家域会被 ArchUnit 拦下，
         * 而且违规的分级规则、对信用分的影响将来只该在商家域里改。
         * type=BREACH 是唯一计入 breach_count 的类型，那个数字公示在报价卡上（ADR-003）。
         */
        governPort.record(q.getEntityNo(), "BREACH", "WARN", detail, operatorNo);
        return toQuoteVO(q);
    }

    private QuoteVO toQuoteVO(MktQuote q) {
        var m = merchantPort.find(q.getEntityNo());
        return new QuoteVO(q.getQuoteNo(), q.getRequestNo(),
                new MerchantBriefVO(q.getEntityNo(),
                        m.map(MerchantQueryPort.MerchantBrief::merchantName).orElse(""),
                        m.map(MerchantQueryPort.MerchantBrief::logo).orElse(""),
                        m.map(MerchantQueryPort.MerchantBrief::rating).orElse(0d),
                        m.map(MerchantQueryPort.MerchantBrief::ratingCount).orElse(0),
                        m.map(MerchantQueryPort.MerchantBrief::verified).orElse(false),
                        // ★ 毁约次数直接公示在报价卡上（ADR-003）
                        m.map(MerchantQueryPort.MerchantBrief::breachCount).orElse(0),
                        m.map(MerchantQueryPort.MerchantBrief::selfOperated).orElse(false)),
                nz(q.getUnitPriceMinor()), nz(q.getMinQty()), q.getNote(),
                nz(q.getValidUntil()),
                q.getCreatedAt() == null ? 0L
                        : q.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                Boolean.TRUE.equals(q.getChosen()),
                revisionsOf(q.getQuoteNo()),
                // 被选定即锁价：此后价格不可变，下单一律用快照价（ADR-003 第一层）
                Boolean.TRUE.equals(q.getChosen()),
                q.getStatus() == null ? MktQuote.ACTIVE : q.getStatus());
    }

    /**
     * 这条报价的改价公示。**每项给的是改价前的单价** —— 页面拿最后一条与现价比，
     * 低于现价就说明涨过，于是卡上挂一条「原 ¥X」。
     *
     * <p>此前这里只下发一个 `revisionCount`，于是「谁涨过价」这条 ADR-003 的核心机制
     * 在页面上永远显示不出来：数字对得上，而公示是空的。
     */
    private List<QuoteHistoryVO> revisionsOf(String quoteNo) {
        return scoped(() -> revisionMapper.selectList(Wrappers.<MktQuoteRevision>lambdaQuery()
                        .eq(MktQuoteRevision::getQuoteNo, quoteNo)
                        .orderByAsc(MktQuoteRevision::getId))).stream()
                .map(rev -> new QuoteHistoryVO(nz(rev.getFromPriceMinor()), nz(rev.getAt())))
                .toList();
    }

    private String merchantNameOf(String merchantNo) {
        return merchantPort.find(merchantNo)
                .map(MerchantQueryPort.MerchantBrief::merchantName).orElse("");
    }

    private MktRequest requireRequest(String requestNo) {
        MktRequest r = scoped(() -> requestMapper.selectOne(Wrappers.<MktRequest>lambdaQuery()
                .eq(MktRequest::getRequestNo, requestNo).last("limit 1")));
        if (r == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return r;
    }

    private MktQuote requireQuote(String quoteNo) {
        MktQuote q = scoped(() -> quoteMapper.selectOne(Wrappers.<MktQuote>lambdaQuery()
                .eq(MktQuote::getQuoteNo, quoteNo).last("limit 1")));
        if (q == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return q;
    }

    private MktRequestInterest findInterest(String requestNo, String userNo) {
        return scoped(() -> interestMapper.selectOne(Wrappers.<MktRequestInterest>lambdaQuery()
                .eq(MktRequestInterest::getRequestNo, requestNo)
                .eq(MktRequestInterest::getUserNo, userNo).last("limit 1")));
    }

    /**
     * 团购与求团是**公共内容**（分享出去的链接要能打开），
     * 且商家侧读写的是别人发起的需求单 —— 两种情况都不该被会话维度过滤。
     * 权限由方法内的显式判定负责（如 {@link #choose} 校验 ownerId）。
     */
    private <T> T scoped(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action::get);
    }

    private String writeJson(List<String> images) {
        try {
            return json.writeValueAsString(images == null ? List.of() : images);
        } catch (Exception e) {
            return "[]";
        }
    }

    private List<String> readList(String jsonArray) {
        if (jsonArray == null || jsonArray.isBlank()) {
            return List.of();
        }
        try {
            return json.readValue(jsonArray, new TypeReference<List<String>>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }

    private static long nz(Long v) {
        return v == null ? 0L : v;
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    @Override
    public int quotableCount(String merchantNo) {
        if ("n_trade_full".equalsIgnoreCase(scoped(requestMapper::catalogName))) {
            return scoped(() -> requestMapper.openRfqCount(merchantNo));
        }
        List<MktRequest> open = scoped(() -> requestMapper.selectList(
                Wrappers.<MktRequest>lambdaQuery()
                        .in(MktRequest::getStatus, MktRequest.COLLECTING, MktRequest.QUOTED)));
        if (open.isEmpty()) {
            return 0;
        }
        // 排掉自己已经报过的：不排的话商家每报一单，待办数字纹丝不动
        Set<String> quoted = scoped(() -> quoteMapper.selectList(
                        Wrappers.<MktQuote>lambdaQuery().eq(MktQuote::getEntityNo, merchantNo)))
                .stream().map(MktQuote::getRequestNo).collect(Collectors.toSet());
        return (int) open.stream().filter(r -> !quoted.contains(r.getRequestNo())).count();
    }
}
