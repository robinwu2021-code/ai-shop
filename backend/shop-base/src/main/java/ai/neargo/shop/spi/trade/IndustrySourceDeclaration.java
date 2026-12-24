package ai.neargo.shop.spi.trade;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Fulfillments;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 行业来源向零售声明自己能用哪些接口（TDD-零售行业端口放开）。
 *
 * <p>零售只按这份声明准入，不认识具体行业：没有声明的来源、没有列出的来源类型一律拒绝。行业之间的差异只写在这里，
 * 新行业接入时实现 {@link PricingSourceFactsPort#declaration()} 即可，不改零售代码。
 *
 * @param sourceSystem      来源系统，也是订单的 {@code caller}（列宽 16）
 * @param industryCode      定价模板与门店定价配置用的行业码；可以与来源系统不同（美业来源 BEAUTY、行业码 BEAUTY_SERVICE）
 * @param pricingTypes      可以试算、人工改价的来源类型；第一个是主类型，门店定价配置的能力按它核对
 * @param orderTypes        可以建单的来源类型，须先能试算
 * @param amendmentTypes    可以未付改单的来源类型，须先能建单
 * @param fulfillmentTypes  可以记履约的来源类型
 * @param fulfillments      建单允许的履约方式，取 {@link Fulfillments} 的值
 * @param prepaidConcession 先付单可否带人工让价
 * @param ownsSaleLimit     行业自己已判过停售、占过限量（与零售同一张表）；建单不再判、不再扣
 * @param stockUnsupported  库存不归库存服务管、单里却有要扣库存的东西时回哪个错误，参数是品名
 */
public record IndustrySourceDeclaration(
        String sourceSystem,
        String industryCode,
        List<String> pricingTypes,
        Set<String> orderTypes,
        Set<String> amendmentTypes,
        Set<String> fulfillmentTypes,
        Set<String> fulfillments,
        boolean prepaidConcession,
        boolean ownsSaleLimit,
        ErrorCode stockUnsupported) {

    /** 零售按来源建单支持的履约方式 */
    public static final Set<String> SUPPORTED_FULFILLMENTS = Set.of(Fulfillments.STORE_PICKUP, Fulfillments.DINE_IN,
            Fulfillments.MERCHANT_DELIVERY, Fulfillments.STORE_VERIFY);

    private static final int CALLER_LENGTH = 16;

    /**
     * 餐饮的声明，照抄放开之前写死的范围。餐饮插件自己实现 {@link PricingSourceFactsPort#declaration()} 之后删掉。
     * 先付不收让价：餐饮先付单的权益占用与核销还没做（餐饮点餐 M9 步骤 3）。
     * 限量在送单时已按批次占过（TDD-限量与临时停售 §2.8）。
     */
    public static final IndustrySourceDeclaration FOOD = new IndustrySourceDeclaration("FOOD", "FOOD",
            List.of("CART", "CHECK"), Set.of("CART"), Set.of("CART"), Set.of("CART", "CHANNEL_ORDER"),
            Set.of(Fulfillments.STORE_PICKUP, Fulfillments.DINE_IN, Fulfillments.MERCHANT_DELIVERY), false, true,
            ErrorCode.FOOD_DISH_STOCK_UNSUPPORTED);

    /** 插件还没有自己声明的行业 */
    public static final List<IndustrySourceDeclaration> TRANSITIONAL = List.of(FOOD);

    /** 停售与限量由零售建单时判和扣；要扣库存的一律按不支持拒绝 */
    public IndustrySourceDeclaration(String sourceSystem, String industryCode, List<String> pricingTypes,
            Set<String> orderTypes, Set<String> amendmentTypes, Set<String> fulfillmentTypes, Set<String> fulfillments,
            boolean prepaidConcession) {
        this(sourceSystem, industryCode, pricingTypes, orderTypes, amendmentTypes, fulfillmentTypes, fulfillments,
                prepaidConcession, false, ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    public IndustrySourceDeclaration {
        Objects.requireNonNull(sourceSystem);
        Objects.requireNonNull(industryCode);
        Objects.requireNonNull(stockUnsupported);
        pricingTypes = List.copyOf(pricingTypes);
        orderTypes = Set.copyOf(orderTypes);
        amendmentTypes = Set.copyOf(amendmentTypes);
        fulfillmentTypes = Set.copyOf(fulfillmentTypes);
        fulfillments = Set.copyOf(fulfillments);
        if (sourceSystem.length() > CALLER_LENGTH || pricingTypes.isEmpty() || !pricingTypes.containsAll(orderTypes)
                || !orderTypes.containsAll(amendmentTypes) || !SUPPORTED_FULFILLMENTS.containsAll(fulfillments)) {
            throw new IllegalArgumentException("Industry source declaration is inconsistent: " + sourceSystem);
        }
    }

    /** 门店定价配置按哪一种来源核对能力 */
    public String primaryPricingType() {
        return pricingTypes.getFirst();
    }
}
