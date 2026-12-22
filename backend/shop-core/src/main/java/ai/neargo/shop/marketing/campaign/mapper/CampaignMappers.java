package ai.neargo.shop.marketing.campaign.mapper;

import ai.neargo.shop.marketing.campaign.entity.MktCampaign;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

/**
 * 旧营销活动（{@code mkt_campaign}）的 Mapper。管理接口已下线（TDD-旧活动接口下线），
 * 只剩旧算价端口 {@code CampaignPortImpl} 在读，随它在《活动与营销活动的合并》第④步一起删。
 */
public final class CampaignMappers {

    private CampaignMappers() {
    }

    public interface CampaignMapper extends BaseMapper<MktCampaign> {
    }
}
