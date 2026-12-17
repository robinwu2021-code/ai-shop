-- Install only in the isolated Oscar POS candidate's trade schema.
CREATE TABLE sandbox_sku_sale (
    sub_order_no VARCHAR(64) NOT NULL,
    order_no VARCHAR(64) NOT NULL,
    store_no VARCHAR(64) NOT NULL,
    sku_no VARCHAR(64) NOT NULL,
    pay_order_no VARCHAR(64) NULL,
    pay_refund_no VARCHAR(64) NULL,
    phase VARCHAR(12) NOT NULL DEFAULT 'RESERVED',
    PRIMARY KEY (sub_order_no),
    UNIQUE KEY uq_sandbox_sku_order (order_no),
    UNIQUE KEY uq_sandbox_sku_payment (pay_order_no),
    UNIQUE KEY uq_sandbox_sku_refund (pay_refund_no),
    CHECK (phase IN ('RESERVED','RELEASED','PAID','REFUNDED'))
) ENGINE=InnoDB;
