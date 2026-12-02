package ai.neargo.shop.merchant.chain;

import ai.neargo.shop.merchant.brand.ManagementModels.Actor;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

/**
 * 连锁门店侧（n_base 四域 09 §5.2，pocket）：当前门店（{@code X-Store-No}）看自己所在的连锁与同连锁的他店。
 *
 * <p>只看本连锁在用成员（{@code mch_chain_store} ACTIVE）；他店不在本连锁 → 70126，门店不在任何连锁 → 70120。
 * <b>今日数字只在两家都是直营（同集团）时给</b>：加盟店是别人的生意，营业额不在连锁内互看；
 * 库存与偏低库存数照给（调货要用）。订单与商品的数都经端口取，不直查交易 / 商品表。
 */
public interface ChainPeerService {

    /** {@code {chain: ChainRef, peers: [{storeNo, name, ownership, state, todaySales?}]}}，peers 不含本店 */
    Map<String, Object> overview(Actor a, String storeNo);

    /** 同连锁他店概况：{@code state}、今日成交额与单数（仅直营互看）、偏低库存 SKU 数 */
    Map<String, Object> peer(Actor a, String storeNo, String peerStoreNo);

    /** 他店这些 SKU 的可售量（调货前看一眼）：只回他店主体的 SKU，别家的号当作不存在 */
    List<Map<String, Object>> peerStock(Actor a, String storeNo, PeerStockQuery q);

    /**
     * @param storeNo 同连锁的他店
     * @param codes   SKU 号（他店主体的商品），一次最多 100 个
     */
    record PeerStockQuery(@NotNull @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String storeNo,
                          @NotEmpty @Size(max = 100) List<@NotNull @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String> codes) {
    }
}
