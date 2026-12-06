package ai.neargo.shop.payclient;

import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PathVariable;

import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

/**
 * 独立支付服务（near-pay）的「来源申请支付服务」：{@code POST /internal/pay/v2/source-links/apply}。
 * 建平台商户 + 来源链接（VERIFY_PENDING）+ 门店关联 + 资料修订。调用方由 {@code X-Internal-Caller} 解析成来源系统，
 * 请求体不带 sourceSystem；调用方头由 PAY 的按服务拦截器 {@link PayCallerHeaders} 统一加上。
 */
public interface PaySourceLinkApi {

    String PATH = "/internal/pay/v2/source-links/apply";

    record StoreInput(String externalId, Long revision, String profileHash, String storeNo) {
    }

    record ActorRef(String realm, String subject, String authVersion, String authorizationRef) {
    }

    record Profile(String purpose, String legalName, String registrationNo, String registeredAddress,
                   String representativeName, String contactPhone, String industry, List<Map<String, String>> materials) {
    }

    record Apply(String sourceEventId, String sourceScope, String sourceEntityRef, Long entityRevision, String entityName,
                 List<StoreInput> stores, ActorRef actorRef, String capabilityType, Long profileRevision, Profile profile) {
    }

    /** near-pay SourceLinksResult，原样转给运营端 */
    record Result(String merchantRef, List<Object> storeLinks, String applicationRef, String status) {
    }

    @PostExchange(PATH)
    Result apply(@RequestBody Apply body);

    /**
     * 申请审核状态：NONE / PENDING / NEED_MORE / REJECTED / APPROVED；reviewReason 只在需补件 / 被拒时有。
     */
    record Status(String status, String merchantRef, String linkStatus, String profileStatus, String reviewReason) {
    }

    @GetExchange("/internal/pay/v2/source-links/status")
    Status status(@RequestParam("sourceScope") String sourceScope,
                  @RequestParam("sourceEntityRef") String sourceEntityRef);

    record Onboarding(String onboardingNo, String payChannel, String status, String reviewStatus,
                      String submitOutcome, String resultCode, String handoffStatus, String ezpayBindingStatus,
                      String reason, Long updatedAt) {}

    record OnboardingProgress(String status, String merchantRef, String linkStatus, String profileStatus,
                              String reviewReason, List<Onboarding> onboardings) {}

    @GetExchange("/internal/pay/v2/source-links/onboardings")
    OnboardingProgress onboardings(@RequestParam("sourceScope") String sourceScope,
                                  @RequestParam("sourceEntityRef") String sourceEntityRef);
    record StoreClaimCommand(String requestNo, String requestHash, String sourceScope,
            String sourceEntityRef, String targetEntityRef, String storeRef, String storeNo, long expectedRevision, boolean retireSource) {
        public StoreClaimCommand(String requestNo, String requestHash, String sourceScope,
                String sourceEntityRef, String targetEntityRef, String storeRef, String storeNo, long expectedRevision) {
            this(requestNo, requestHash, sourceScope, sourceEntityRef, targetEntityRef, storeRef, storeNo, expectedRevision, false);
        }
    }
    record StoreClaimView(String requestNo, String state, String claimRef, String sourceEntityRef,
            String targetEntityRef, String storeRef, String storeNo) {}
    /**
     * @param channelBound       台湾 P0 S9b：该店在 near-pay 还有生效的渠道绑定；{@code null} = 对方还没报这一项
     * @param onboardingInFlight 台湾 P0 S9b：该店有在途进件（{@code mer_onboarding.store_no}）；{@code null} 同上
     */
    record StoreRelinkCheck(boolean complete, boolean sourceApplied, boolean associationEver,
            boolean paymentHistory, boolean storedValueHistory, List<String> blockers,
            Boolean channelBound, Boolean onboardingInFlight) {
        public StoreRelinkCheck(boolean complete, boolean sourceApplied, boolean associationEver,
                boolean paymentHistory, boolean storedValueHistory, List<String> blockers) {
            this(complete, sourceApplied, associationEver, paymentHistory, storedValueHistory, blockers, null, null);
        }
    }

    @PostExchange("/internal/pay/v2/source-links/store-claims/prepare")
    StoreClaimView prepareStoreClaim(@RequestBody StoreClaimCommand body);
    @GetExchange("/internal/pay/v2/source-links/store-claims/{requestNo}")
    StoreClaimView storeClaim(@PathVariable("requestNo") String requestNo,
            @RequestParam("sourceScope") String sourceScope);
    @PostExchange("/internal/pay/v2/source-links/store-claims/{requestNo}/commit")
    StoreClaimView commitStoreClaim(@PathVariable("requestNo") String requestNo,
            @RequestBody StoreClaimCommand body);
    @PostExchange("/internal/pay/v2/source-links/store-claims/{requestNo}/abort")
    StoreClaimView abortStoreClaim(@PathVariable("requestNo") String requestNo,
            @RequestBody StoreClaimCommand body);
    @GetExchange("/internal/pay/v2/source-links/relink-check")
    StoreRelinkCheck relinkCheck(@RequestParam("sourceScope") String sourceScope,
            @RequestParam("sourceEntityRef") String entity,
            @RequestParam("storeRef") String storeRef,
            @RequestParam("storeNo") String storeNo);

}
