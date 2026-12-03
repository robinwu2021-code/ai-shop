package ai.neargo.shop.spi.media;

import java.util.List;

/**
 * 插件声明「自己哪张表的哪一列放着上传图片地址」，供平台图片回收判断「还有没有人引用」。
 *
 * <p>平台不认识插件的表：核心把所有声明汇总成回收扫描的引用列（{@code DeclaredMediaRefs}），
 * 按 {@link Ref#module()} 选库连接，表在该库不存在时跳过。漏声明的后果是那一列引用的图被当成孤儿删掉，
 * 所以插件要在<b>平台进程一定装载的模块</b>里注册（插件独立部署时也一样）。
 */
public interface MediaRefDeclaration {

    /**
     * @param module    表所在的模块句柄名（如 {@code "trade"}、{@code "industry"}，与 {@code ModuleDataSources} 一致）；空 = 主库
     * @param table     表名，只能是代码常量（会拼进 SQL）
     * @param column    放图片地址的列，约束同上
     * @param label     人话描述，如「菜品 · 展示图片」
     * @param keyColumn 业务键列，用来说明是哪一条在引用
     */
    record Ref(String module, String table, String column, String label, String keyColumn) {}

    List<Ref> refs();
}
