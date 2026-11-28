package ai.neargo.shop.payclient.impl;

import ai.neargo.shop.event.DomainEvent;

record SandboxSkuRefunded(String storeNo, String orderNo, String subOrderNo, String payOrderNo, String payRefundNo)
        implements DomainEvent {

    static final String TYPE = "STORE_ORDER_REFUNDED";

    @Override public String eventType() { return TYPE; }
    @Override public String aggregateType() { return "SUB_ORDER"; }
    @Override public String aggregateId() { return subOrderNo; }
}
