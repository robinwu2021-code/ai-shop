package ai.neargo.shop.beauty.api.mp;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.config.ConditionalOnBeautyWebEnabled;
import ai.neargo.shop.beauty.dto.ItemProposalReq;
import ai.neargo.shop.beauty.dto.ItemProposalVO;
import ai.neargo.shop.beauty.service.ItemProposalService;
import ai.neargo.shop.common.ErrorCode;

import jakarta.validation.Valid;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 顾客同意或不同意加项（TDD-美业顾客自助付款与加项确认 §2.6）；要确认的那条在服务单账单里。
 * 不收防重键：再点一次回同一结果。
 */
@RestController
@ConditionalOnBeautyWebEnabled
@Profile("api")
@RequestMapping("/mp/x/beauty/item-proposal")
public class MpItemProposalController {
    private final ObjectProvider<ItemProposalService> proposals;

    public MpItemProposalController(ObjectProvider<ItemProposalService> proposals) {
        this.proposals = proposals;
    }

    @PostMapping("/confirm")
    public ItemProposalVO confirm(@Valid @RequestBody ItemProposalReq req) {
        String user = SecurityUtils.currentUserNo();
        return proposals().confirm(user, req.proposalNo());
    }

    @PostMapping("/decline")
    public ItemProposalVO decline(@Valid @RequestBody ItemProposalReq req) {
        String user = SecurityUtils.currentUserNo();
        return proposals().decline(user, req.proposalNo());
    }

    /** 美业单独部署时网关这边没有它，回「暂时不可用」。 */
    private ItemProposalService proposals() {
        var service = proposals.getIfAvailable();
        if (service == null) throw BeautyReasons.of(ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE);
        return service;
    }
}
