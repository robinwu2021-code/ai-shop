package ai.neargo.shop.promotion.service;

import ai.neargo.shop.promotion.dto.CouponVOs.CounterCouponVO;
import java.util.List;

/** 柜台按会员号看他名下此刻能用的券。 */
public interface CounterCouponService {

    /**
     * 这家店此刻能用的券，快到期的在前。含平台券；别家的券、指定了别的门店的券不在内。
     * 门槛够不够要有购物车才知道，由报价判。会员必须是这家店的人，否则按不存在处理。
     */
    List<CounterCouponVO> usable(String entityNo, String storeNo, String memberNo);
}
