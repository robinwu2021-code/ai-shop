package ai.neargo.shop.food.service.support;

import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.event.outbox.PublishOptions;
import ai.neargo.shop.food.dto.CheckVO;
import ai.neargo.shop.food.entity.FnbCheck;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.spi.food.CheckChanged;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.conditions.update.LambdaUpdateChainWrapper;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.function.BiPredicate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 预点单在「开着」与「结帐中」「已关」之间的转换，给整桌结帐用。
 *
 * <p>结帐不锁预点单那一行（开发方案 §3.1、§3.3）：发起时把它从开着改成结帐中，取消时退回，付清时关闭。
 * 每次转换都是带旧状态条件的更新，改不动就说明被别人抢先了。转换同时加版本，
 * 这样读到旧数据的换台、改座位再提交时会因版本不符失败，不会把状态盖回去。
 */
public final class CheckSettlementState {
    public static final String OPEN = "OPEN";
    public static final String SETTLING = "SETTLING";
    /** 已并进别桌 */
    public static final String MERGED = "MERGED";
    private static final List<String> LIVE = List.of(OPEN, SETTLING);

    private final CheckMapper checks;
    private OutboxPublisher events;
    private TransactionTemplate tx;

    public CheckSettlementState(CheckMapper checks) {
        this.checks = checks;
    }

    /**
     * 装上后，转成结帐中、退回开着时在同一个事务里发「预点单变了」（{@code SETTLING}、{@code REOPEN}），
     * 给打印、同步推送、通知用。{@code manager} 是预点单表的事务管理器（发件箱要在它的事务里写）。
     */
    public CheckSettlementState withEvents(OutboxPublisher publisher, PlatformTransactionManager manager) {
        if (publisher != null && manager != null) {
            events = publisher;
            tx = new TransactionTemplate(manager);
        }
        return this;
    }

    /** 客人还在桌上：开着，或者正在结帐。占台、会话、出品、计费都按这个判断；能不能改单另看是不是开着。 */
    public static boolean live(String status) {
        return LIVE.contains(status);
    }

    public FnbCheck find(String entity, String store, String checkNo) {
        return checks.selectOne(Wrappers.<FnbCheck>lambdaQuery()
                .eq(FnbCheck::getEntityNo, entity)
                .eq(FnbCheck::getStoreNo, store)
                .eq(FnbCheck::getCheckNo, checkNo));
    }

    /** 开着 → 结帐中。返回假：这张预点单不是开着（已关，或已在结帐中）。 */
    public boolean begin(String entity, String store, String checkNo, String actor) {
        return moved(entity, store, checkNo, actor, OPEN, SETTLING, "SETTLING");
    }

    /** 结帐中 → 开着（取消结帐、结帐没做成）。不是结帐中就什么都不做。 */
    public boolean reopen(String entity, String store, String checkNo, String actor) {
        return moved(entity, store, checkNo, actor, SETTLING, OPEN, "REOPEN");
    }

    /** 付清 → 已关。上线前发起、还停在开着的结帐也照样关。桌子等菜上完再转待清，见 {@link PaidCheckTables}。 */
    public boolean close(String entity, String store, String checkNo, String actor) {
        return checks.update(null, Wrappers.<FnbCheck>lambdaUpdate()
                .eq(FnbCheck::getEntityNo, entity)
                .eq(FnbCheck::getStoreNo, store)
                .eq(FnbCheck::getCheckNo, checkNo)
                .in(FnbCheck::getStatus, LIVE)
                .set(FnbCheck::getStatus, "CLOSED")
                .set(FnbCheck::getClosedAt, LocalDateTime.ofInstant(Instant.now(), ZoneOffset.UTC))
                .set(FnbCheck::getUpdatedBy, actor)
                .set(FnbCheck::getUpdatedAt, LocalDateTime.now())
                .setSql("version=version+1")) == 1;
    }

    /** 并进别桌：开着 → 已并桌、放台。版本对不上回假。 */
    public boolean merged(FnbCheck source, String actor) {
        return updated(source, actor)
                .set(FnbCheck::getStatus, MERGED)
                .set(FnbCheck::getServiceState, "RELEASED")
                .set(FnbCheck::getClosedAt, LocalDateTime.ofInstant(Instant.now(), ZoneOffset.UTC))
                .update();
    }

    /** 别桌并进来：人数加上去。版本对不上回假。 */
    public boolean joined(FnbCheck target, int partySize, String actor) {
        return updated(target, actor).set(FnbCheck::getPartySize, partySize).update();
    }

    private LambdaUpdateChainWrapper<FnbCheck> updated(FnbCheck row, String actor) {
        return new LambdaUpdateChainWrapper<>(checks)
                .eq(FnbCheck::getId, row.getId())
                .eq(FnbCheck::getStatus, OPEN)
                .eq(FnbCheck::getVersion, row.getVersion())
                .set(FnbCheck::getUpdatedBy, actor)
                .set(FnbCheck::getUpdatedAt, LocalDateTime.now())
                .setSql("version=version+1");
    }

    /**
     * 补做：结帐中超过 {@code olderThan}、又没有进行中的结帐单的，退回开着
     * （发起结帐后进程中断，停在第一步）。有没有进行中的结帐单由结帐一侧回答。
     */
    public int reopenStale(Duration olderThan, int limit, BiPredicate<String, String> hasActiveCheckout) {
        // 更新时间按公共填充的口径写（AuditMetaObjectHandler：LocalDateTime.now()），这里用同一口径比。
        var cutoff = LocalDateTime.now().minus(olderThan);
        int done = 0;
        for (var row : checks.selectList(Wrappers.<FnbCheck>lambdaQuery()
                .eq(FnbCheck::getStatus, SETTLING)
                .lt(FnbCheck::getUpdatedAt, cutoff)
                .orderByAsc(FnbCheck::getUpdatedAt)
                .last("LIMIT " + Math.max(1, limit)))) {
            if (hasActiveCheckout.test(row.getEntityNo(), row.getCheckNo())) continue;
            if (reopen(row.getEntityNo(), row.getStoreNo(), row.getCheckNo(), "SYSTEM")) done++;
        }
        return done;
    }

    private boolean moved(String entity, String store, String checkNo, String actor, String from, String to,
            String action) {
        if (events == null) return move(entity, store, checkNo, actor, from, to);
        return Boolean.TRUE.equals(tx.execute(status -> {
            if (!move(entity, store, checkNo, actor, from, to)) return false;
            publish(entity, store, checkNo, action, null, null);
            return true;
        }));
    }

    /** 在调用方的事务里发「预点单变了」；只带改完的状态与版本。没装配时不发。 */
    public void publish(String entity, String store, String checkNo, String action, String operation,
            String reason) {
        publish(entity, store, checkNo, action, operation, reason, null);
    }

    /** 同上，带上搬了哪些菜（只给菜搬去的那张）。 */
    public void publish(String entity, String store, String checkNo, String action, String operation,
            String reason, CheckChanged.Moved moved) {
        if (events == null) return;
        var row = find(entity, store, checkNo);
        if (row == null) return;
        long version = Objects.requireNonNullElse(row.getVersion(), 0L);
        events.publish(new CheckChanged(entity, store, checkNo, action, version, operation, null,
                new CheckVO(checkNo, store, row.getBusinessDate(), row.getStatus(), row.getPayMode(),
                        Objects.requireNonNullElse(row.getPartySize(), 0), null, version, row.getServiceState()),
                reason, List.of(), List.of(), moved), new PublishOptions("FOOD_CHECK:" + checkNo, 1));
    }

    private boolean move(String entity, String store, String checkNo, String actor, String from, String to) {
        return checks.update(null, Wrappers.<FnbCheck>lambdaUpdate()
                .eq(FnbCheck::getEntityNo, entity)
                .eq(FnbCheck::getStoreNo, store)
                .eq(FnbCheck::getCheckNo, checkNo)
                .eq(FnbCheck::getStatus, from)
                .set(FnbCheck::getStatus, to)
                .set(FnbCheck::getUpdatedBy, actor)
                .set(FnbCheck::getUpdatedAt, LocalDateTime.now())
                .setSql("version=version+1")) == 1;
    }
}
