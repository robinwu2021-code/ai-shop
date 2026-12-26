package ai.neargo.shop.common.wx;

/** 取不到微信 access_token。文字里只有状态码、错误码与微信的说明，不含令牌、密钥和响应原文。 */
public class WxTokenException extends IllegalStateException {

    private final boolean refused;

    WxTokenException(String detail, boolean refused) {
        super("取 access_token 失败：" + detail);
        this.refused = refused;
    }

    /** 同一次失败给一起等着的其他线程用：各抛各的，不共享堆栈 */
    WxTokenException(WxTokenException shared) {
        super(shared.getMessage());
        this.refused = shared.refused;
    }

    /** true = 微信明确拒绝（密钥错、IP 不在白名单……）；false = 网络故障或没有有效答复 */
    public boolean refused() {
        return refused;
    }
}
