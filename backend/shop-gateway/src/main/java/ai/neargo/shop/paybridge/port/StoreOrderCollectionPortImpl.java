package ai.neargo.shop.paybridge.port;

import ai.neargo.shop.paybridge.StoreOrderCollectionService;
import ai.neargo.shop.spi.trade.StoreOrderCollectionPort;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.stereotype.Component;

/** 行业代顾客要门店订单付款链接（TDD-美业结账改走零售门店订单 S9）：薄转发到 {@link StoreOrderCollectionService#unattendedLink} */
@Component
public class StoreOrderCollectionPortImpl implements StoreOrderCollectionPort {

    private final StoreOrderCollectionService collections;

    public StoreOrderCollectionPortImpl(StoreOrderCollectionService collections) {
        this.collections = collections;
    }

    @Override
    public Link link(LinkCommand c) {
        var r = collections.unattendedLink(c.entityNo(), c.storeNo(), c.storeOrderNo(), c.requestKey(), c.expireMinutes());
        return new Link(r.storeOrderNo(), r.payOrderNo(), r.checkoutUrl(),
                OffsetDateTime.ofInstant(Instant.ofEpochMilli(r.expireAt()), ZoneOffset.UTC));
    }
}
