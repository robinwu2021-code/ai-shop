package ai.neargo.shop.promotion.service.impl;

import ai.neargo.shop.common.Messages;
import ai.neargo.shop.promotion.entity.EntTemplate;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import java.math.BigDecimal;
import java.util.Currency;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 券面上那句话，跟请求语言走：折扣要说几折，兑换要说换什么。顾客券包、柜台选券、到店核销都用这一处 */
@Component
@RequiredArgsConstructor
class CouponBenefitTexts {
    private final GoodsQueryPort goods;

    String of(CouponRule r) {
        return switch (r.benefitMode()) {
            case PmtCoupon.GIFT -> Messages.get("coupon.benefit.gift", giftName(r.benefitRef()));
            case PmtCoupon.PERCENT -> Messages.get("coupon.benefit.percent", plain(r.benefitValue(), 3));
            case EntTemplate.SERVICE_UNITS -> Messages.get("coupon.benefit.times");
            case PmtCoupon.FREE_SHIP -> Messages.get("coupon.benefit.free_ship");
            // 早先发出的券没记币别，按两位小数
            default -> Messages.get("coupon.benefit.cash", plain(r.benefitValue(),
                    r.currency() == null ? 2 : Currency.getInstance(r.currency()).getDefaultFractionDigits()));
        };
    }

    /** 规则里记的是商品编号；早先的券直接写了名称，商品查不到时也照原样给 */
    private String giftName(String ref) {
        return goods.snapshotOfGoods(ref).map(GoodsQueryPort.SkuSnapshot::title).orElse(ref);
    }

    /** 去掉多余的 0：2000 分写「20」，不写「20.0」 */
    private static String plain(long value, int scale) {
        return BigDecimal.valueOf(value, scale).stripTrailingZeros().toPlainString();
    }
}
