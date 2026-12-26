package ai.neargo.shop.portal.mp;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import ai.neargo.shop.media.MediaUsageService;
import ai.neargo.shop.merchant.service.MerchantService;
import ai.neargo.shop.portal.ops.OpsMediaController;
import ai.neargo.shop.product.service.GoodsService;
import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 首页推荐位不用登录；调用方要多少给多少的话，一次就能把在售商品与商家都取走。 */
class MpPromotedSizeCapTest {

    private final GoodsService goods = mock(GoodsService.class);
    private final MerchantService merchants = mock(MerchantService.class);
    private final MediaUsageService media = mock(MediaUsageService.class);

    /** 其他依赖用替身，按类型装 */
    private <T> T build(Class<T> type) throws Exception {
        var constructor = type.getConstructors()[0];
        return type.cast(constructor.newInstance(Arrays.stream(constructor.getParameterTypes())
                .map(p -> p == GoodsService.class ? goods : p == MerchantService.class ? merchants
                        : p == MediaUsageService.class ? media : mock(p)).toArray()));
    }

    @Test
    @DisplayName("★ 推荐商品、推荐商家一次最多 50；没给就用默认数")
    void promotedIsCapped() throws Exception {
        var controller = build(MpCatalogController.class);
        controller.promotedGoods(null, null, 100_000, null, null);
        controller.promotedGoods(null, null, null, null, null);
        controller.promotedMerchants(null, 100_000);
        controller.promotedMerchants(null, null);
        verify(goods).promoted(any(), any(), eq(50), any(), any());
        verify(goods).promoted(any(), any(), isNull(), any(), any());
        verify(merchants).promoted(any(), eq(50));
        verify(merchants).promoted(any(), isNull());
    }

    @Test
    @DisplayName("待回收文件一页最多 100")
    void reclaimableIsCapped() throws Exception {
        build(OpsMediaController.class).reclaimable(null, null, false, null, 1, 100_000L);
        verify(media).reclaimable(any(), eq(1L), eq(100L));
    }
}
