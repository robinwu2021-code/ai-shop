package ai.neargo.shop.trade.policy;

import ai.neargo.shop.common.pricing.PricingSeedValidator;
import ai.neargo.shop.spi.trade.IndustrySourceDeclaration;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import ai.neargo.shop.trade.order.StoreOrderValues;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * 行业来源的唯一准入处（TDD-零售行业端口放开）：试算、改价、建单、改单、记履约收不收某个来源，都问这里。
 * 行业差异写在各来源的 {@link IndustrySourceDeclaration} 里，零售代码不写行业名。
 */
@Component
public class IndustrySourceRegistry {
    public enum Use { PRICING, ORDER, AMENDMENT, FULFILLMENT }

    /** 延迟取：行业的端口实现可能反过来依赖零售的端口，构造时就取会成环 */
    private final ObjectProvider<PricingSourceFactsPort> ports;

    public IndustrySourceRegistry(ObjectProvider<PricingSourceFactsPort> ports) {
        this.ports = ports;
    }

    /** 没有登记、没有声明、或同一来源系统声明了不止一份，都是空 */
    public Optional<IndustrySourceDeclaration> find(String sourceSystem) {
        return single(declarations().filter(d -> d.sourceSystem().equals(sourceSystem)));
    }

    /**
     * 这个来源能不能用于某个用途；来源为空也算不能。
     * 建单会把来源系统写进 {@code caller}，没进取值字典的先在这里拒绝，不等占了库存、落库时才报错。
     */
    public boolean admits(Use use, PricingSourceRef source) {
        return source != null && find(source.sourceSystem())
                .filter(d -> types(d, use).contains(source.sourceType()))
                .filter(d -> use != Use.ORDER || StoreOrderValues.Caller.ALL.contains(d.sourceSystem())).isPresent();
    }

    /** 门店定价配置属于哪个行业来源；行业码没有来源声明（例如零售自己的模板）是空 */
    public Optional<IndustrySourceDeclaration> byIndustry(String industryCode) {
        return single(declarations().filter(d -> d.industryCode().equals(industryCode)));
    }

    /** 能建定价模板的行业码：种子模板自带的，加上各来源声明的 */
    public boolean knownIndustry(String industryCode) {
        return PricingSeedValidator.industryCodes().contains(industryCode)
                || declarations().anyMatch(d -> d.industryCode().equals(industryCode));
    }

    private Stream<IndustrySourceDeclaration> declarations() {
        var declared = ports.orderedStream().map(PricingSourceFactsPort::declaration).filter(Objects::nonNull).toList();
        // 还没有自己声明的行业用过渡声明；它声明之后就以它自己的为准
        var transitional = IndustrySourceDeclaration.TRANSITIONAL.stream()
                .filter(t -> declared.stream().noneMatch(d -> d.sourceSystem().equals(t.sourceSystem())));
        return Stream.concat(declared.stream(), transitional);
    }

    private static Collection<String> types(IndustrySourceDeclaration declaration, Use use) {
        return switch (use) {
            case PRICING -> declaration.pricingTypes();
            case ORDER -> declaration.orderTypes();
            case AMENDMENT -> declaration.amendmentTypes();
            case FULFILLMENT -> declaration.fulfillmentTypes();
        };
    }

    private static Optional<IndustrySourceDeclaration> single(Stream<IndustrySourceDeclaration> found) {
        List<IndustrySourceDeclaration> two = found.limit(2).toList();
        return two.size() == 1 ? Optional.of(two.getFirst()) : Optional.empty();
    }
}
