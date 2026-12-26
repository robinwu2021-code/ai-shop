package ai.neargo.shop.promotion.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.job.RecoveryBatch;
import ai.neargo.shop.job.RecoveryBatch.Outcome;
import ai.neargo.shop.job.RecoveryBatch.Tally;
import ai.neargo.shop.promotion.assembler.GroupViewAssembler;
import ai.neargo.shop.promotion.dto.GroupVOs.GroupBuyVO;
import ai.neargo.shop.promotion.entity.MktGroupBuy;
import ai.neargo.shop.promotion.event.GroupSettleNotifier;
import ai.neargo.shop.promotion.mapper.GroupBuyMappers.GroupBuyMapper;
import ai.neargo.shop.promotion.service.GroupSettleService;
import ai.neargo.shop.spi.trade.GroupOrderPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/** 拼团的状态收口：审核、到期未成团、中止、散团、改状态。凡是置 {@code FAILED} 的都在这里，退款跟着走。 */
@Service
public class GroupSettleServiceImpl implements GroupSettleService {

    private static final Logger log = LoggerFactory.getLogger(GroupSettleServiceImpl.class);

    private final GroupBuyMapper groupBuyMapper;
    private final GroupOrderPort groupOrderPort;
    private final GroupBuyFinder finder;
    private final GroupViewAssembler views;

    public GroupSettleServiceImpl(GroupBuyMapper groupBuyMapper,
                                  GroupOrderPort groupOrderPort,
                                  GroupBuyFinder finder,
                                  GroupViewAssembler views) {
        this.groupBuyMapper = groupBuyMapper;
        this.groupOrderPort = groupOrderPort;
        this.finder = finder;
        this.views = views;
    }

    /**
     * 到期未成团的团置为 {@code FAILED}，<b>并把参团的钱退回去</b>（设计 F3 ③）。
     *
     * <p>逐团一条带状态条件的 UPDATE（OPEN → FAILED）：与付款落成员并发时，
     * 先成团的那一边赢，这里不会把刚成团的团改回失败；改成功的那一个才退款。
     *
     * <p><b>补扫</b>：近 3 天失败的团再退一遍。退款逐张独立、幂等 ——
     * 某张在分账回退上失败的，或团失败之后才付进来的，下一轮会被接住。
     */
    @Override
    public Tally expireOverdue(long now) {
        List<MktGroupBuy> due = scoped(() -> groupBuyMapper.selectList(Wrappers.<MktGroupBuy>lambdaQuery()
                .eq(MktGroupBuy::getStatus, MktGroupBuy.OPEN)
                .lt(MktGroupBuy::getEndAt, UtcTime.of(now))
                .last("limit 200")));
        Set<String> unfinished = new HashSet<>();
        int failed = RecoveryBatch.run(due, g -> {
            if (!fail(g.getGroupNo(), List.of(MktGroupBuy.OPEN))) {
                return Outcome.SKIPPED;
            }
            // 没退完不在这里记：团已是 FAILED，下面的补扫马上会再碰到它，以那一次为准
            refundOverdue(g.getGroupNo());
            return Outcome.DONE;
        }, (g, e) -> {
            log.error("[拼团] {} 到期处理失败，下一轮再试", g.getGroupNo(), e);
            unfinished.add(g.getGroupNo());
        }).done();
        LocalDateTime since = LocalDateTime.now().minusDays(3);
        scoped(() -> groupBuyMapper.selectList(Wrappers.<MktGroupBuy>lambdaQuery()
                        .eq(MktGroupBuy::getStatus, MktGroupBuy.FAILED)
                        .ge(MktGroupBuy::getUpdatedAt, since)
                        .select(MktGroupBuy::getGroupNo)))
                .forEach(g -> {
                    if (!refundOverdue(g.getGroupNo())) {
                        unfinished.add(g.getGroupNo());
                    }
                });
        return new Tally(failed, 0, unfinished.size());
    }

    /** 退一个团；一个团退不动不影响别的团。返回是否退完 */
    private boolean refundOverdue(String groupNo) {
        try {
            return groupOrderPort.refundAll(groupNo, "拼团未成团，自动退款").failed() == 0;
        } catch (RuntimeException e) {
            log.error("[拼团] {} 退款没做成，下一轮补扫再试", groupNo, e);
            return false;
        }
    }

    /*
     * **不加 @Transactional**：退款逐张各自一个事务（售后是代理），
     * 包在外层事务里的话，一张退失败会把整个事务标成只能回滚 —— 连「置 FAILED」一起没了。
     * 置 FAILED 本身是一条带条件的 UPDATE，不需要外层事务。
     */
    @Override
    public GroupBuyVO abortGroup(String groupNo, String reason, String operatorNo) {
        if (reason == null || reason.isBlank()) {
            // 团没了总得给参团的人一个说法。空理由的中止在客服那里是解释不了的
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        MktGroupBuy g = finder.require(groupNo);
        if (MktGroupBuy.FORMED.equals(g.getStatus())) {
            /*
             * 已成团的不许中止：那一刻起用户已经付了钱、商家已经在备货。
             * 要退只能走售后（有退款与责任判定），不能靠把状态改回去 ——
             * 改状态不会把钱退给任何人，只会让订单和团的状态对不上。
             */
            throw BizException.of(ErrorCode.CONFLICT);
        }
        if (MktGroupBuy.FAILED.equals(g.getStatus())) {
            return views.toGroupBuyVO(g, false);   // 幂等
        }
        /*
         * 中止 = 置 FAILED **并退款**（设计 D5 / X5）。此前只改状态：
         * 参团的人付的钱一分没退，而团已经从列表里消失了。
         */
        if (fail(groupNo, List.of(MktGroupBuy.PENDING, MktGroupBuy.OPEN))) {
            groupOrderPort.refundAll(groupNo, "平台中止拼团：" + reason);
        }
        return views.toGroupBuyVO(finder.require(groupNo), false);
    }

    /**
     * 商家散团（s10）：置 FAILED 并把参团的钱退回去。
     *
     * <p>只能散<b>还在拼</b>的团：已成团的那一刻起买家已经按团价付了款、在等货，
     * 散掉等于商家单方面毁约 —— 要退只能逐单走售后，与 {@link #abortGroup} 同一条理由。
     * 不加 @Transactional，理由同 abortGroup。
     */
    @Override
    public GroupBuyVO dissolve(String merchantNo, String groupNo, String reason) {
        MktGroupBuy g = finder.requireOfMerchant(merchantNo, groupNo);
        if (MktGroupBuy.FAILED.equals(g.getStatus())) {
            return views.toGroupBuyVO(g, false);   // 幂等：点了两次散团
        }
        if (!fail(groupNo, List.of(MktGroupBuy.PENDING, MktGroupBuy.OPEN))) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        String why = reason == null || reason.isBlank() ? "商家散团，自动退款" : "商家散团：" + reason;
        groupOrderPort.refundAll(groupNo, why);
        return views.toGroupBuyVO(finder.require(groupNo), false);
    }

    @Override
    @Transactional(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public GroupBuyVO auditGroup(String groupNo, boolean pass, String reason, String operatorNo) {
        MktGroupBuy g = finder.require(groupNo);
        if (!MktGroupBuy.PENDING.equals(g.getStatus())) {
            /*
             * 只有待审的团能审。**不做成幂等返回** —— 两个运营同时点，
             * 后点的那个应当看到「已经审过了，刷新看看」，
             * 而不是以为自己的判断生效了（他可能点的是相反的那个键）。
             */
            throw BizException.of(ErrorCode.CONFLICT);
        }
        if (!pass) {
            if (reason == null || reason.isBlank()) {
                // 驳回理由商家会原样看到。空理由等于让他猜自己错在哪
                throw BizException.of(ErrorCode.BAD_REQUEST);
            }
            g.setStatus(MktGroupBuy.FAILED);
            scoped(() -> groupBuyMapper.updateById(g));
            return views.toGroupBuyVO(g, false);
        }
        /*
         * 通过前的两条硬校验 —— **不能只做 UI 提示**：
         * 「1 个人的团」与「团购价不低于原价」放出去之后，
         * C 端页面上写着「拼团」，而它既拼不起来、也不便宜。
         */
        if (g.getMinCount() == null || g.getMinCount() < 2) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        if (nz(g.getGroupPriceAmount()) >= nz(g.getOriginPriceAmount())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        g.setStatus(MktGroupBuy.OPEN);
        scoped(() -> groupBuyMapper.updateById(g));
        return views.toGroupBuyVO(g, false);
    }

    /* 不加 @Transactional：改成 FAILED 时要退款，理由同 abortGroup */
    @Override
    public GroupBuyVO setGroupStatus(String groupNo, String status, String operatorNo) {
        MktGroupBuy g = finder.require(groupNo);
        if (status == null || status.equals(g.getStatus())) {
            return views.toGroupBuyVO(g, false);   // 原地不动是幂等，不是错
        }
        /*
         * **已成团/已失败是终态**：改回去不会把钱退给任何人，也不会把货变回来，
         * 只会让订单与团的状态对不上 —— 与 abortGroup 拒绝改已成团是同一条理由。
         */
        if (!STATUS_MOVES.getOrDefault(g.getStatus(), Set.of()).contains(status)) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        if (MktGroupBuy.FAILED.equals(status)) {
            // 改成失败与中止同一个后果：钱要退。只改状态会留下「团没了、钱还扣着」
            if (fail(groupNo, List.of(g.getStatus()))) {
                groupOrderPort.refundAll(groupNo, "平台关闭拼团");
            }
            return views.toGroupBuyVO(finder.require(groupNo), false);
        }
        g.setStatus(status);
        scoped(() -> groupBuyMapper.updateById(g));
        return views.toGroupBuyVO(g, false);
    }

    /**
     * 把团改成 FAILED。**带状态条件**：只有 {@code from} 里的状态能改，
     * 并发时后到的一方 0 行、不退款 —— 同一个团不会被两条路径各退一次。
     * 显式写 updated_at：补扫按它找近几天失败的团，而条件更新不经过实体的自动填充。
     */
    private boolean fail(String groupNo, List<String> from) {
        boolean changed = scoped(() -> groupBuyMapper.update(null, Wrappers.<MktGroupBuy>lambdaUpdate()
                .set(MktGroupBuy::getStatus, MktGroupBuy.FAILED)
                .set(MktGroupBuy::getUpdatedAt, LocalDateTime.now())
                .eq(MktGroupBuy::getGroupNo, groupNo)
                .in(MktGroupBuy::getStatus, from))) > 0;
        if (changed && settleNotifier != null) {
            settleNotifier.settled(groupNo, MktGroupBuy.FAILED);
        }
        return changed;
    }

    /** 团结果的通知出口。**setter 注入** —— 可选的外接，不改构造器签名。 */
    private GroupSettleNotifier settleNotifier;

    @Autowired(required = false)
    public void setSettleNotifier(GroupSettleNotifier n) {
        this.settleNotifier = n;
    }

    /** 合法迁移表。**只列允许的**，其余一律拒 —— 白名单比黑名单少一类漏网。 */
    private static final Map<String, Set<String>> STATUS_MOVES = Map.of(
            MktGroupBuy.PENDING, Set.of(MktGroupBuy.OPEN, MktGroupBuy.FAILED),
            MktGroupBuy.OPEN, Set.of(MktGroupBuy.FORMED, MktGroupBuy.FAILED));

    /**
     * 拼团是**公共内容**（分享出去的链接要能打开），不该被会话维度过滤。
     * 权限由方法内的显式判定负责。
     */
    private static <T> T scoped(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action::get);
    }

    private static long nz(Long v) {
        return v == null ? 0L : v;
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }
}
