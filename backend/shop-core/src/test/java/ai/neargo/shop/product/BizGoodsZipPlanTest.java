package ai.neargo.shop.product;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.product.api.biz.BizGoodsController;
import ai.neargo.shop.spi.product.GoodsVisionPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * zip-plan 端点的**装配**（TDD-商品压缩包导入 AC11/AC12）：清单交给 port、port 的结果过 ZipPlanning、
 * port 不给就全按规则。逐文件校验本身在 {@link ZipPlanningTest}。
 */
class BizGoodsZipPlanTest {

    private final GoodsVisionPort vision = mock(GoodsVisionPort.class);

    private BizGoodsController controller() {
        return new BizGoodsController(
                mock(ai.neargo.shop.product.service.CategoryTreeService.class),
                vision,
                mock(ai.neargo.shop.product.service.StandardGoodsService.class),
                mock(ai.neargo.shop.product.service.SpecLibraryService.class),
                mock(ai.neargo.shop.product.service.MerchantSpecDimService.class),
                mock(ai.neargo.shop.product.service.MerchantSpecValueService.class),
                mock(ai.neargo.shop.product.service.MerchantGoodsQueryService.class),
                mock(ai.neargo.shop.product.service.MerchantGoodsListService.class),
                mock(ai.neargo.shop.product.service.GoodsRevisionService.class),
                mock(ai.neargo.shop.product.service.MerchantGoodsSettingsService.class),
                mock(ai.neargo.shop.product.service.MerchantShelfQueryService.class),
                mock(ai.neargo.shop.product.service.MerchantSpecTemplateService.class),
                mock(ai.neargo.shop.product.service.MerchantGoodsStoreService.class),
                mock(ai.neargo.shop.product.service.MerchantGoodsToggleService.class),
                mock(ai.neargo.shop.product.service.MerchantGoodsEditService.class));
    }

    private static BizGoodsController.ZipPlanReq req(List<BizGoodsController.ZipFileReq> files) {
        return new BizGoodsController.ZipPlanReq("脆柿子", null, files, null, List.of(
                new BizGoodsController.ZipHintReq("长图/1.png", "MAIN", 1)));
    }

    @Test
    @DisplayName("★★★ 模型的分法被采用：长图进详情")
    void usesPortMapping() {
        when(vision.mapZip(eq("脆柿子"), any(), anyList(), any())).thenReturn(List.of(
                new GoodsVisionPort.ZipPick("长图/1.png", "DETAIL", 1, false)));
        var vo = controller().zipPlan(req(List.of(new BizGoodsController.ZipFileReq("长图/1.png", 750, 2400))));
        assertThat(vo.source()).isEqualTo("LLM");
        assertThat(vo.items()).extracting(BizGoodsController.ZipPlanVO.Item::target).containsExactly("DETAIL");
    }

    @Test
    @DisplayName("★★★ port 不给（未启用 / 超时）→ 按端上带来的规则，导入照样能用")
    void portNullFallsBackToRuleHint() {
        var vo = controller().zipPlan(req(List.of(new BizGoodsController.ZipFileReq("长图/1.png", 750, 2400))));
        assertThat(vo.source()).isEqualTo("RULE");
        assertThat(vo.items()).extracting(BizGoodsController.ZipPlanVO.Item::target).containsExactly("MAIN");
    }

    @Test
    @DisplayName("★★★ 端上原样的请求体能被 Jackson 3 默认配置读进来 —— 不发 cover、txt 不带宽高")
    void frontendBodyDeserializes() throws Exception {
        // 与 b-app http.ts 发出去的一字不差：ruleHint 只有 path/target/order，txt 没有 width/height
        String body = """
                {"title":"脆柿子","files":[{"path":"包/文案.txt"},{"path":"包/长图/1.png","width":750,"height":2400}],
                 "ruleHint":[{"path":"包/文案.txt","target":"TEXT","order":0},
                             {"path":"包/长图/1.png","target":"MAIN","order":1}]}
                """;
        var req = tools.jackson.databind.json.JsonMapper.builder().build()
                .readValue(body, BizGoodsController.ZipPlanReq.class);
        var vo = controller().zipPlan(req);
        assertThat(vo.source()).isEqualTo("RULE");
        assertThat(vo.items()).extracting(BizGoodsController.ZipPlanVO.Item::target)
                .containsExactlyInAnyOrder("MAIN", "TEXT");
    }

    @Test
    @DisplayName("空清单不调模型")
    void emptyDoesNotCallPort() {
        var vo = controller().zipPlan(req(List.of()));
        assertThat(vo.items()).isEmpty();
        verify(vision, never()).mapZip(any(), any(), anyList(), any());
    }

    @Test
    @DisplayName("超过 200 个文件拒掉 —— 那不是一件商品的图")
    void tooManyFilesRejected() {
        var files = IntStream.range(0, 201)
                .mapToObj(i -> new BizGoodsController.ZipFileReq(i + ".jpg", 800, 800)).toList();
        assertThatThrownBy(() -> controller().zipPlan(req(files))).isInstanceOf(BizException.class);
        verify(vision, never()).mapZip(any(), any(), anyList(), any());
    }
}
