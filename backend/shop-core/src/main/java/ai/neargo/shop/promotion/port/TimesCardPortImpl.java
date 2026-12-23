package ai.neargo.shop.promotion.port;

import ai.neargo.shop.promotion.service.CouponRedeemService;
import ai.neargo.shop.promotion.service.CouponRedeemService.RedeemCommand;
import ai.neargo.shop.promotion.service.CouponRedeemService.RedeemResult;
import ai.neargo.shop.spi.marketing.TimesCardPort;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class TimesCardPortImpl implements TimesCardPort {

    private final CouponRedeemService redeems;

    public TimesCardPortImpl(CouponRedeemService redeems) {
        this.redeems = redeems;
    }

    @Override
    public List<Card> cards(String entityNo, String storeNo, String userNo, String goodsNo) {
        return redeems.cards(entityNo, storeNo, userNo, goodsNo).stream()
                .map(c -> new Card(c.cardNo(), c.title(), c.total(), c.remaining(), c.expireAt(), c.goodsNos()))
                .toList();
    }

    @Override
    public Used consume(Use c) {
        RedeemResult done = redeems.redeem(new RedeemCommand(c.entityNo(), c.storeNo(), c.operatorNo(), null,
                c.cardNo(), c.units(), c.goodsNo(), c.requestKey(), c.sourceType(), c.sourceNo()));
        return new Used(done.usageNo(), done.remaining(), done.duplicated());
    }

    @Override
    public boolean giveBack(String entityNo, String sourceType, String sourceNo) {
        return redeems.giveBack(entityNo, sourceType, sourceNo);
    }
}
