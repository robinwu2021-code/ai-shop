package ai.neargo.shop.promotion.mapper;

import ai.neargo.shop.common.config.MemberMarketingTableMapper;
import ai.neargo.shop.promotion.entity.MktGroupBuy;
import ai.neargo.shop.promotion.entity.MktGroupMember;

/** 拼团的 Mapper 集合：团 {@code pmt_group}、成员 {@code pmt_group_member}，都在会员营销库。 */
public final class GroupBuyMappers {

    private GroupBuyMappers() {
    }

    public interface GroupBuyMapper extends MemberMarketingTableMapper<MktGroupBuy> {
    }

    public interface GroupMemberMapper extends MemberMarketingTableMapper<MktGroupMember> {
    }
}
