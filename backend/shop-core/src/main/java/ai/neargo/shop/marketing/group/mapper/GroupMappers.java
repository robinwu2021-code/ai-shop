package ai.neargo.shop.marketing.group.mapper;

import ai.neargo.shop.common.config.TradeTableMapper;
import ai.neargo.shop.marketing.group.entity.MktQuote;
import ai.neargo.shop.marketing.group.entity.MktQuoteRevision;
import ai.neargo.shop.marketing.group.entity.MktRequest;
import ai.neargo.shop.marketing.group.entity.MktRequestInterest;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 求团与商家报价的 Mapper 集合，表在门店交易库。拼团的在 {@code promotion.mapper.GroupBuyMappers}。 */
public final class GroupMappers {

    private GroupMappers() {
    }

    public interface RequestMapper extends TradeTableMapper<MktRequest> {
        /** 这家还没报过价、仍在收报价的求购数。排掉自己已报的：不排的话商家每报一单，待办数字纹丝不动 */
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

    public interface QuoteRevisionMapper extends TradeTableMapper<MktQuoteRevision> {
    }
}
