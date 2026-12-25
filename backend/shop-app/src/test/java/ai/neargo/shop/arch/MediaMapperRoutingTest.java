package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.config.MediaTableMapper;
import ai.neargo.shop.config.MybatisPlusConfig;
import ai.neargo.shop.media.SysMediaAssetMapper;
import ai.neargo.shop.media.SysMediaPurgeBatchMapper;
import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;

/** 图片记账在服务库、回收批次在主库：两个 Mapper 同包，只有前者走 media 句柄（TDD-图片记账换到服务库）。 */
@DisplayName("架构 · 图片记账 Mapper 不落在主库")
class MediaMapperRoutingTest {

    @Test
    @DisplayName("记账 Mapper 带标记、全局扫描排除这个标记；回收批次不带")
    void ledgerMapperIsExcludedFromTheGlobalScan() {
        assertThat(MediaTableMapper.class).isAssignableFrom(SysMediaAssetMapper.class);
        assertThat(MediaTableMapper.class.isAssignableFrom(SysMediaPurgeBatchMapper.class)).isFalse();
        var excluded = Arrays.stream(MybatisPlusConfig.class.getAnnotationsByType(MapperScan.class))
                .flatMap(scan -> Arrays.stream(scan.excludeFilters()))
                .flatMap(filter -> Arrays.stream(filter.classes())).toList();
        assertThat(excluded).contains(MediaTableMapper.class);
    }
}
