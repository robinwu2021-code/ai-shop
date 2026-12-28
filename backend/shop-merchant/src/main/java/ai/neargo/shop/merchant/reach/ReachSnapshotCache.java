package ai.neargo.shop.merchant.reach;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.geo.ReachGeoProps;
import ai.neargo.shop.merchant.mapper.ReachMatchMapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 门店属性快照的进程内缓存（ADR-034）。
 *
 * <h2>失效靠版本探针，不靠人工接线</h2>
 * 探针窗口外的 {@link #get()} 在同一快照中用两次聚合检查四张表是否变化
 * （{@link ReachMatchMapper#snapshotVersion()}：每张表的 {@code COUNT(*)} 与 {@code SUM(version)} 拼成一个串，
 * 对 insert / update / 物理删都敏感、与时间精度无关）。变了就重装，没变就复用。
 *
 * <p><b>为什么不在写入口 evict</b>：影响快照的写路径散在 6 个 service 的二十多个事务方法里
 * （建店、改范围、改履约、停店、主体停用、自营建店、运营治理…），手工接必漏一处，
 * 而漏接的症状是「商家改完范围、买家几十秒内看不到」且不报错。探针让正确性由机器保证，
 * 将来新增写路径不需要任何人记得这件事。
 *
 * <p><b>探针跳过窗口</b>（{@code shop.reach.snapshot-probe-skip-ms}，默认 500ms）：
 * 一次目录请求里会对几十家店反复问快照，窗口内直接复用、连探针都省。
 * 窗口越大越省、「改完多久生效」的上限也越大 —— 500ms 对商家感知是即时的。
 *
 * <h2>与 CacheConfig 的判据不冲突</h2>
 * 那边写着<b>商家覆盖不缓存</b>（按商家分散、命中率低）。这一份不在那条里：它是
 * <b>全平台一份、每个消费者请求都读同一个对象</b>（共享度最高），而范围与履约配置是低频变更。
 */
@Component
public class ReachSnapshotCache {

    private final ReachSnapshotLoader loader;
    private final ReachMatchMapper mapper;
    private final ReachGeoProps props;

    private record Entry(String version, ReachSnapshot value, long skipUntil) {}

    private final TransactionTemplate read;
    private final AtomicReference<Entry> snapshot = new AtomicReference<>();
    /** 对照量：测试据此断言「复用时没有重装」「数据变了会重装」 */
    private final AtomicLong loadCount = new AtomicLong(0);

    public ReachSnapshotCache(ReachSnapshotLoader loader, ReachMatchMapper mapper, ReachGeoProps props,
            @Qualifier(ModuleDataSources.PLATFORM_TX_MANAGER) PlatformTransactionManager manager) {
        read = new TransactionTemplate(manager);
        read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.loader = loader;
        this.mapper = mapper;
        this.props = props;
    }

    public ReachSnapshot get() {
        long now = System.currentTimeMillis();
        Entry current = snapshot.get();
        if (current != null && now < current.skipUntil()) return current.value();

        boolean callerTransaction = TransactionSynchronizationManager.isActualTransactionActive();
        Entry next = read.execute(status -> {
            String version = DataScopeContext.executeWithoutScope(mapper::snapshotVersion);
            long until = now + props.getSnapshotProbeSkipMs();
            if (current != null && version.equals(current.version())) {
                return new Entry(version, current.value(), until);
            }
            ReachSnapshot fresh = loader.load();
            loadCount.incrementAndGet();
            return new Entry(version, fresh, until);
        });
        // 版本和内容一起发布；外层事务可能回滚，不得把未提交的配置带给其他请求。
        if (!callerTransaction) snapshot.compareAndSet(current, next);
        return next.value();
    }

    /**
     * 立刻作废（下一次 {@link #get()} 必定重探针并重装）。
     *
     * <p>正常不需要调它 —— 版本探针已经覆盖了数据变更。留着给两种场合：
     * 测试要确定性地重装；将来真出现「探针测不到的变更」时有一个显式出口。
     */
    public void evict() {
        snapshot.set(null);
    }

    /** 装载次数，仅供测试断言缓存真的在复用 */
    public long loadCount() {
        return loadCount.get();
    }
}
