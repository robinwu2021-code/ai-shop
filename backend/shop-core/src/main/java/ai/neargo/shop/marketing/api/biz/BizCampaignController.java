package ai.neargo.shop.marketing.api.biz;

import ai.neargo.shop.auth.BizPerms;
import org.springframework.security.access.prepost.PreAuthorize;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.marketing.group.GroupService;
import ai.neargo.shop.marketing.group.dto.GroupVOs.GroupBuyVO;
import org.springframework.context.annotation.Profile;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 商家端 · 商家团（B-11.9）。
 *
 * <p>旧营销活动（{@code mkt_campaign}）的三个接口已下线（TDD-旧活动接口下线），活动走新模型的
 * {@code BizActivityController}。类名留到入口类归位时一起改。
 */
@Profile("api")
@RestController
@Validated
public class BizCampaignController {

    private final GroupService groupService;

    public BizCampaignController(GroupService groupService) {
        this.groupService = groupService;
    }

    // ---------------------------------------------------------------- 商家团

    /**
     * 我的团（s09）。
     *
     * @param status 为空给全部；OPEN（进行中，含待审）/ FORMED（已成团）/ FAILED（已散）
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @GetMapping("/biz/groups")
    public List<GroupBuyVO> groups(@RequestParam(required = false) String status) {
        List<GroupBuyVO> all = groupService.merchantGroups(BizContext.requireMerchantNo());
        if (status == null || status.isBlank()) {
            return all;
        }
        // 「进行中」一栏把待审的也放进来：对商家来说它们都是「还没结果的团」
        java.util.Set<String> want = "OPEN".equals(status)
                ? java.util.Set.of("OPEN", "PENDING") : java.util.Set.of(status);
        return all.stream().filter(g -> want.contains(g.status())).toList();
    }

    /** 团详情（s10）：倒计时、成员、商品 / 成团价 / 自提点 / 活动 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @GetMapping("/biz/group/{groupNo}")
    public GroupBuyVO group(@PathVariable String groupNo) {
        return groupService.merchantGroup(BizContext.requireMerchantNo(), groupNo);
    }

    /** 散团（s10）：还在拼的团置为已散，已付款的参团单逐张全额退款 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @PostMapping("/biz/group/{groupNo}/dissolve")
    public GroupBuyVO dissolve(@PathVariable String groupNo, @RequestBody(required = false) DissolveReq req) {
        return groupService.dissolve(BizContext.requireMerchantNo(), groupNo,
                req == null ? null : req.reason());
    }

    /**
     * 开团（s34）：选活动、商品、自提点三样。人数、成团价、时限从活动带出来，这一步不能临时定价。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @PostMapping("/biz/groups")
    public GroupBuyVO createGroup(@RequestBody CreateGroupReq req) {
        return groupService.createMerchantGroup(BizContext.requireMerchantNo(), req.goodsNo(),
                req.activityNo(), req.pickupNo());
    }

    /**
     * @param activityNo 页面上选的拼团活动；与这件货此刻所在的活动对不上时拒。可空（老版本不传）
     * @param pickupNo   成团范围（自提点）；为空 = 不限点
     */
    public record CreateGroupReq(String goodsNo, String activityNo, String pickupNo) {
    }

    /** @param reason 散团原因，写进参团买家的退款记录；可空 */
    public record DissolveReq(String reason) {
    }
}
