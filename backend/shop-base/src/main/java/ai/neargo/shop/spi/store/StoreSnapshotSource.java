package ai.neargo.shop.spi.store;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 门店离线快照的一类资料（手持收银机离线用，TDD-手持收银机离线同步-第一批）。
 *
 * <p>core 与行业插件各自实现自己那几类，网关按 {@link #kind()} 分派。实现只管「按窗口取一页」，
 * 游标、syncToken、页长都由网关处理（{@link SnapshotCursor}）。
 */
public interface StoreSnapshotSource {

    /** 路径里的那一段：members / beauty-services / beauty-products / dine-menu。 */
    String kind();

    /**
     * 按 {@code (changedAt, key)} 升序取最多 {@code limit} 条。
     *
     * @param window {@code since} 为空 = 全量，只回未删除；不为空 = 增量，回 {@code changedAt >= since} 的行（含删除）
     */
    List<Row> page(Scope scope, Window window, int limit);

    record Scope(String tenantNo, String entityNo, String storeNo) {}

    /** {@code afterChangedAt/afterKey} 为上一页最后一行（首页为空）。 */
    record Window(LocalDateTime since, LocalDateTime afterChangedAt, String afterKey) {
        public boolean incremental() {
            return since != null;
        }
    }

    /** {@code item} 原样序列化给端上；{@code changedAt/key} 只用来翻页。 */
    record Row(LocalDateTime changedAt, String key, Object item) {}
}
