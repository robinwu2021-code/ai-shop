package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.api.mall.MallException;
import ai.neargo.commerce.api.subscription.StoreRelinkFacade;
import ai.neargo.shop.merchant.service.MerchantStoreCreation;
import ai.neargo.shop.spi.pay.MarketPort;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.util.*;

import javax.sql.DataSource;

/** Store lifecycle in the mall: opening the free subscription and moving it to another entity. */
public final class PlatstoreStores implements MerchantStoreCreation.Mall {
    private static final Logger log = LoggerFactory.getLogger(PlatstoreStores.class);
    /** Runs while the store creation transaction is open, so a hanging mall must not hold it for long. */
    private static final Duration CHECK = Duration.ofSeconds(3);
    private static final Duration OPEN = Duration.ofSeconds(8);

    private final PlatstoreCalls calls;
    private final JdbcTemplate platform;
    private final MarketPort markets;

    PlatstoreStores(PlatstoreCalls calls, DataSource platform, MarketPort markets) {
        this.calls = calls;
        this.platform = new JdbcTemplate(platform);
        this.markets = markets;
    }

    /** Business types a new store can start on. */
    public Set<String> setupTypes() {
        return Set.of(calls.query("store-setup-types", Map.of(), String[].class));
    }

    /** A mall that cannot be reached does not stop the merchant; the type is checked again when the store opens there. */
    @Override public boolean offers(String businessType) {
        try {
            return Set.of(calls.query("store-setup-types", Map.of(), CHECK, String[].class)).contains(businessType);
        } catch (MallException unavailable) {
            if (!PlatstoreCalls.unavailable(unavailable)) throw unavailable;
            log.warn("平台商城不可用，未核对经营类型 {} 就建店", businessType);
            return true;
        }
    }

    /** The store exists either way: a failed call is repeated when the store or its mall is next read. */
    @Override public void created(String storeNo) {
        try {
            provision(storeNo);
        } catch (RuntimeException failure) {
            log.warn("门店 {} 的初始套餐暂未开通，首次读取门店时重试：{}", storeNo, failure.getMessage());
        }
    }

    /** Repeatable: an already opened store is left unchanged. */
    void provision(String storeNo) {
        record Facts(String entity, String type, String market) {}
        var found = platform.query("""
                SELECT s.entity_no,s.business_type_code,m.market FROM mch_store s
                JOIN mch_entity m ON m.tenant_no=s.tenant_no AND m.entity_no=s.entity_no AND m.deleted=0
                WHERE s.tenant_no='MAIN' AND s.store_no=? AND s.commerce_model='STORE_V1' AND s.deleted=0
                """, (r, i) -> new Facts(r.getString(1), r.getString(2), r.getString(3)), storeNo);
        if (found.size() != 1) throw new MallException("NOT_FOUND");
        var store = found.getFirst();
        var currency = markets.find(store.market()).map(MarketPort.MarketBrief::currency)
                .orElseThrow(() -> new MallException("CURRENCY_UNAVAILABLE"));
        calls.command("stores/" + PlatstoreCalls.segment(storeNo) + "/provision", "platstore:store:provision",
                store.entity(), storeNo, List.of(),
                Map.of("businessTypeCode", store.type(), "currency", currency), OPEN);
    }

    public StoreRelinkFacade.Facts facts(String storeNo) {
        return calls.query("subscription-facts", Map.of("store", storeNo), StoreRelinkFacade.Facts.class);
    }

    /** Repeatable with the same change number. */
    public void relink(String storeNo, String from, String to, String changeNo) {
        calls.command("stores/" + PlatstoreCalls.segment(storeNo) + "/relink", "platstore:store:relink", to, storeNo,
                List.of(), Map.of("expectedEntityNo", from, "targetEntityNo", to, "changeNo", changeNo), OPEN);
    }

    /** Stores that still own paid time. */
    public List<String> paid(List<String> storeNos, long at) {
        var result = new ArrayList<String>();
        for (int from = 0; from < storeNos.size(); from += 1000)
            result.addAll(List.of(calls.query("paid-stores",
                    Map.of("storeNos", storeNos.subList(from, Math.min(storeNos.size(), from + 1000)), "at", at),
                    String[].class)));
        return result;
    }
}
