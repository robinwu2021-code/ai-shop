package ai.neargo.shop.promotion.service;

import ai.neargo.shop.promotion.entity.EntUsage;
import ai.neargo.shop.spi.marketing.ActivityRefusal;
import ai.neargo.shop.spi.marketing.CampaignPort;
import java.util.List;

/** Published order activity pricing and transactional accounting owner. */
public interface UnifiedOrderActivityPricingService {

    List<CampaignPort.AppliedActivity> candidates(String userNo, List<CampaignPort.MerchantAmount> groups);
    boolean commit(String userNo, String orderNo, CampaignPort.AppliedActivity selected);
    /** @return 使用记录号；不是新模型活动为空 */
    String commitPos(String userNo, String orderNo, CampaignPort.AppliedActivity selected, String currency);
    /** 线上按报价口径占用：不核对币种标签，减额取到下单币种的步长；其余同 {@link #commit} */
    String commitOnline(String userNo, String orderNo, CampaignPort.AppliedActivity selected, String currency);
    /** 柜台试算：这一组此刻能减多少，只读；不可用为 0 并带原因。判据与 {@link #commitPos} 相同，只是不读订单、不占额度 */
    PosQuote quotePos(String userNo, String activityNo, CampaignPort.MerchantAmount group, String currency);

    /** @param refusal 减得到时为空 */
    record PosQuote(long off, ActivityRefusal refusal) {}

    /** 新模型活动只在订单取消或整单退完后才退名额，别的状态报错；旧模型活动不管 */
    void checkReturnable(EntUsage use);
}
