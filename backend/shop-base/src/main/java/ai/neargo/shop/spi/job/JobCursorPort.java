package ai.neargo.shop.spi.job;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/**
 * 任务游标（任务库 {@code n_job.job_cursor}）：扫描类任务记「处理到哪了」，下一轮从水位往后接着扫。
 *
 * <p>一个游标由 任务名＋范围类型＋范围号 定位（租户内唯一）。推进按版本条件更新：两个实例同时推进，
 * 只有一个成功，另一个拿到 {@code false} 后重读即可 —— 不加锁、不开跨库事务（Pocket《05》第十五节 R6）。
 */
public interface JobCursorPort {

    /** 范围类型：GLOBAL 全局 / STORE 门店 / SOURCE 来源 / QUEUE 队列（设计 {@code job_cursor.scope_type}）。 */
    record Key(String tenantNo, String jobName, String scopeType, String scopeNo) {
    }

    /** 水位：按时间、业务号或序号推进，用到哪个填哪个；{@code version} 是推进时回传的行版本。 */
    record Watermark(Instant at, String no, Long seq, int overlapSeconds, Instant lastSuccessAt, long version) {
    }

    /** 新水位；{@code entityNo}、{@code storeNo} 记范围所属主体和门店，首次建游标时写入。 */
    record Advance(Instant at, String no, Long seq, int overlapSeconds, String entityNo, String storeNo) {
    }

    Optional<Watermark> read(Key key);

    /**
     * 推进水位。{@code expectedVersion} 为空表示「此前没有游标」：插入，撞唯一键返回 {@code false}；
     * 否则按版本条件更新，版本对不上返回 {@code false}。
     */
    boolean advance(Key key, Long expectedVersion, Advance next);

    /** 一批范围最近一次成功推进的时间（没有游标的不在结果里），调度时让最久没推进的先跑。 */
    Map<String, Instant> lastSuccess(String tenantNo, String jobName, String scopeType, Collection<String> scopeNos);
}
