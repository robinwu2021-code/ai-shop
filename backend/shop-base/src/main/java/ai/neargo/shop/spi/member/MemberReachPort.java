package ai.neargo.shop.spi.member;

import java.util.Collection;

/** 其它域 → member：给一家店的会员发站内消息。退订、拉黑、频控、有没有账号都由会员域判。 */
public interface MemberReachPort {

    /**
     * 券类消息，建好任务就返回，由会员触达的分钟任务逐人投递。不是本店会员的账号不发。
     *
     * @param requestKey 防重键（最长 64）。同一主体同一个键只发一次，后来的名单变了也不再发
     * @return 建了（或以前已经建过同样的）任务返回 true；没有一个是会员，或这个键已经发过别的名单返回 false
     */
    boolean couponNotice(String entityNo, Collection<String> userNos, Notice notice, String requestKey);

    /** @param audienceDesc 商家在「发出去的」列表里看到的受众说明 */
    record Notice(String audienceDesc, String title, String body) {
    }
}
