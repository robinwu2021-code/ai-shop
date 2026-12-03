package ai.neargo.shop.marketing.group.mapper;

import ai.neargo.shop.common.config.TradeTableMapper;
import ai.neargo.shop.common.config.MemberMarketingTableMapper;
import ai.neargo.shop.marketing.group.entity.MktGroupBuy;
import ai.neargo.shop.marketing.group.entity.MktGroupMember;
import ai.neargo.shop.marketing.group.entity.MktQuote;
import ai.neargo.shop.marketing.group.entity.MktQuoteRevision;
import ai.neargo.shop.marketing.group.entity.MktRequest;
import ai.neargo.shop.marketing.group.entity.MktRequestInterest;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

/** 团购与求团的 Mapper 集合。 */
public final class GroupMappers {

    private GroupMappers() {
    }

    public interface GroupBuyMapper extends MemberMarketingTableMapper<MktGroupBuy> {
    }

    public interface GroupMemberMapper extends MemberMarketingTableMapper<MktGroupMember> {
    }

    public interface RequestMapper extends TradeTableMapper<MktRequest> {
    }

    public interface RequestInterestMapper extends TradeTableMapper<MktRequestInterest> {
    }

    public interface QuoteMapper extends TradeTableMapper<MktQuote> {
    }

    public interface QuoteRevisionMapper extends BaseMapper<MktQuoteRevision> {
    }
}
