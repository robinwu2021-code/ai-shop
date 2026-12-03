package ai.neargo.shop.support;

import ai.neargo.shop.spi.storedvalue.BrandChangeImpactPort;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * 进程内的假 near-pay：门店换品牌 / 入连锁时的储值影响（{@code sv organization-impact}）。
 *
 * <p>远程实现连不上按设计「失败即关」，测试没有 near-pay 进程，连锁开通会因此整条失败。测试库里没有任何储值资产，
 * 这里如实回答「已核清、品牌储值未开、无余额无预占无待充值」—— 与删支付域前内嵌实现查空表的结果一致。
 * 要验「有储值时被挡」的用例应在自己的上下文里另给替身，不要改这里的默认。
 */
@Primary
@Component
public class FakeNearPayBrandChangeImpact implements BrandChangeImpactPort {

    @Override
    public Impact inspect(String tenantNo, String entityNo, String storeNo) {
        return new Impact(true, false, 0L, 0L, 0L, 0L);
    }
}
