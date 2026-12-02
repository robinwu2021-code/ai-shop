package ai.neargo.shop.merchant.chain;

import static ai.neargo.shop.merchant.brand.ManagementRepository.str;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.brand.ManagementModels.Actor;
import ai.neargo.shop.merchant.brand.ManagementRepository;
import ai.neargo.shop.merchant.brand.ManagementScopeService;
import ai.neargo.shop.spi.org.StoreChainPort;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 「当前连锁」「当前集团」的唯一解析处（n_base 四域 09 §0.2；用户 2026-12-02 定：作用域编号不进路径）。
 *
 * <p>连锁按序取：头 {@code X-Chain-No} → 头 {@code X-Store-No} 所在的连锁 → 操作人能管的唯一连锁；
 * 仍取不到或不唯一 → 70120。这里只解析编号，权限由调用方按连锁资源再判。WP5 / WP6 的 {@code /biz/chain/*} 复用它。
 */
@Component
public class ChainScopeResolver {

    public static final String CHAIN_HEADER = "X-Chain-No";
    public static final String STORE_HEADER = "X-Store-No";

    private final ManagementRepository db;
    private final ManagementScopeService scopes;
    private final StoreChainPort chains;

    public ChainScopeResolver(ManagementRepository db, ManagementScopeService scopes, StoreChainPort chains) {
        this.db = db;
        this.scopes = scopes;
        this.chains = chains;
    }

    /** 当前连锁号 */
    public String chain(Actor a, String chainHeader, String storeHeader) {
        if (chainHeader != null && !chainHeader.isBlank()) {
            return chainHeader.trim();
        }
        if (storeHeader != null && !storeHeader.isBlank()) {
            return chains.chainOf(a.tenantNo(), storeHeader.trim()).map(StoreChainPort.Chain::chainNo)
                    .orElseThrow(() -> BizException.of(ErrorCode.CHAIN_NOT_FOUND_FOR_STORE));
        }
        var found = new ArrayList<String>();
        for (String m : groups(a)) {
            for (var row : db.rows("SELECT chain_no FROM mch_chain WHERE tenant_no=? AND management_no=? AND deleted=0"
                    + " ORDER BY id LIMIT 101", a.tenantNo(), m)) {
                if (scopes.can(a, m, "CHAIN", str(row, "chain_no"), "chain.manage")) {
                    found.add(str(row, "chain_no"));
                }
            }
        }
        if (found.size() != 1) {
            throw BizException.of(ErrorCode.CHAIN_NOT_FOUND_FOR_STORE);
        }
        return found.getFirst();
    }

    /** 当前集团：显式给了就用；否则操作人唯一可进的集团，不唯一 → 400 */
    public String group(Actor a, String requested) {
        if (requested != null && !requested.isBlank()) {
            return requested.trim();
        }
        var all = groups(a);
        if (all.size() != 1) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        return all.getFirst();
    }

    @SuppressWarnings("unchecked")
    private List<String> groups(Actor a) {
        var spaces = (List<Map<String, Object>>) scopes.context(a).get("spaces");
        return spaces.stream().map(s -> String.valueOf(s.get("managementNo"))).toList();
    }
}
