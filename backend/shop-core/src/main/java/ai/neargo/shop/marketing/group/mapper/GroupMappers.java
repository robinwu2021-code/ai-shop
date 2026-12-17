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
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 团购与求团的 Mapper 集合。 */
public final class GroupMappers {

    private GroupMappers() {
    }

    public interface GroupBuyMapper extends MemberMarketingTableMapper<MktGroupBuy> {
    }

    public interface GroupMemberMapper extends MemberMarketingTableMapper<MktGroupMember> {
    }

    public interface RequestMapper extends TradeTableMapper<MktRequest> {
        @Select("SELECT DATABASE()")
        String catalogName();

        @Select("""
                SELECT COUNT(*) FROM rfq_request r
                WHERE r.tenant_no='MAIN' AND r.deleted=0 AND r.status IN ('COLLECTING','QUOTED')
                AND NOT EXISTS (SELECT 1 FROM rfq_quote q WHERE q.tenant_no=r.tenant_no AND q.deleted=0
                    AND q.request_no=r.request_no AND q.entity_no=#{merchant})
                """)
        int openRfqCount(@Param("merchant") String merchant);
    }

    public interface RequestInterestMapper extends TradeTableMapper<MktRequestInterest> {
    }

    public interface QuoteMapper extends TradeTableMapper<MktQuote> {
    }

    public interface QuoteRevisionMapper extends BaseMapper<MktQuoteRevision> {
    }
}
