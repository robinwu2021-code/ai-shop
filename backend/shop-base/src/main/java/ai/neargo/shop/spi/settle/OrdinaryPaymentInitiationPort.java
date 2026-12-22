package ai.neargo.shop.spi.settle;

/** Actual ordinary initiation; payer identity is resolved by authenticated core, never a buyer payload. */
public interface OrdinaryPaymentInitiationPort {
    SettlePort.PayInitResult initiate(SettlePort.PaymentOpen request);

    /** 行业单（先 {@link OrdinaryPaymentPort#open} 登记、再发起）；与登记的必须是同一笔 */
    default SettlePort.PayInitResult initiateIndustry(SettlePort.PaymentOpen request) {
        return initiate(request);
    }

    /** 同一请求再发一次是否保证不产生第二笔扣款：支付侧复用未决的那笔才能回 {@code true} */
    default boolean replaySafe() {
        return false;
    }
}
