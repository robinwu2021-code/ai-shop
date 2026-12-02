package ai.neargo.shop.merchant.service;

import ai.neargo.shop.auth.LoginUser;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Account-owned creation choices; the existing write transaction remains authoritative. */
public interface StoreCreationAccessService {
    /**
     * An entity the account may add a store to.
     *
     * @param entityName   same as {@code name}; the field pocket reads (09-API设计 §3.2)
     * @param paymentReady the entity has a collecting account that can take money now
     */
    record Source(String entityNo,String name,String storeNo,String market,int storeQuota,int storeUsed,boolean canCreate,
                  String entityName,boolean paymentReady) {
        public Source(String entityNo,String name,String storeNo,String market,int storeQuota,int storeUsed,boolean canCreate) {
            this(entityNo,name,storeNo,market,storeQuota,storeUsed,canCreate,name,false);
        }
    }
    record Access(boolean canQuickStart,boolean canResumeQuickStart,List<Source> sources,boolean entityNameSupported, boolean storeOpeningSupported) {
        public Access(boolean canQuickStart, boolean canResumeQuickStart, List<Source> sources) {
            this(canQuickStart, canResumeQuickStart, sources, true, true);
        }

        /**
         * Alias of {@link #sources} for one release: pocket reads {@code firstStoreSources} (09-API设计 §8 #1).
         * Remove once pocket reads {@code sources}.
         */
        @JsonProperty("firstStoreSources")
        public List<Source> firstStoreSources() { return sources; }
    }
    Access access(LoginUser user);
}
