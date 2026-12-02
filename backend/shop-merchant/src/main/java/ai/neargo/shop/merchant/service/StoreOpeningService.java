package ai.neargo.shop.merchant.service;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.spi.user.MerchantAdminPort;

public interface StoreOpeningService {
    record Receipt(String requestNo, String entityNo, String storeNo, String status) {}

    /** Store contact written onto the new store (mch_store.contact_phone / open_hours); either may be null. */
    record Contact(String phone, String hours) {
        public static final Contact NONE = new Contact(null, null);
        public boolean empty() { return phone == null && hours == null; }
    }

    default Receipt open(LoginUser user, String requestNo, String entityNo, String sourceStoreNo,
                         MerchantAdminPort.QuickStartCommand command) {
        return open(user, requestNo, entityNo, sourceStoreNo, command, Contact.NONE);
    }

    /**
     * Opens a store once per {@code requestNo}. With {@code entityNo} the store joins that owned entity;
     * {@code sourceStoreNo} is optional and, when given, must be the entity's source store whose settings are reused.
     */
    Receipt open(LoginUser user, String requestNo, String entityNo, String sourceStoreNo,
                 MerchantAdminPort.QuickStartCommand command, Contact contact);
    Receipt find(LoginUser user, String requestNo);
}
