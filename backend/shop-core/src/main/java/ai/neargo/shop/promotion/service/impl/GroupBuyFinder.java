package ai.neargo.shop.promotion.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.promotion.entity.MktGroupBuy;
import ai.neargo.shop.promotion.mapper.GroupBuyMappers.GroupBuyMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Component;

/** 按团号取团，取不到就是 404。几个拼团服务共用，别各写一份查询。 */
@Component
class GroupBuyFinder {

    private final GroupBuyMapper groupBuyMapper;

    GroupBuyFinder(GroupBuyMapper groupBuyMapper) {
        this.groupBuyMapper = groupBuyMapper;
    }

    /** 不带数据域：团是公共内容，归属由调用方显式判 */
    MktGroupBuy require(String groupNo) {
        MktGroupBuy g = DataScopeContext.executeWithoutScope(() -> groupBuyMapper.selectOne(
                Wrappers.<MktGroupBuy>lambdaQuery().eq(MktGroupBuy::getGroupNo, groupNo).last("limit 1")));
        if (g == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return g;
    }

    /** 团必须是这家的。别家的团一律当不存在（404），不说「无权」—— 那会确认团号有效 */
    MktGroupBuy requireOfMerchant(String merchantNo, String groupNo) {
        MktGroupBuy g = require(groupNo);
        if (!merchantNo.equals(g.getEntityNo())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return g;
    }
}
