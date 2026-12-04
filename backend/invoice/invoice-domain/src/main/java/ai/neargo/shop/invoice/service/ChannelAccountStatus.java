package ai.neargo.shop.invoice.service;

/** 开票通道账户（{@code ivc_channel_account.status}）的状态。 */
public enum ChannelAccountStatus {
    /** 已建、未提交或未核验通过凭据：不能开票、不能设为当前 */
    PENDING,
    /** 凭据核验通过，可用 */
    ACTIVE,
    /** 停用 */
    DISABLED
}
