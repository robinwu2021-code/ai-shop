package ai.neargo.shop.marketing.api.mp;

import ai.neargo.shop.marketing.group.GroupRequestService;
import ai.neargo.shop.marketing.group.dto.GroupRequestVOs.QuoteRevisionVO;
import ai.neargo.shop.marketing.group.dto.GroupRequestVOs.QuoteVO;
import ai.neargo.shop.marketing.group.dto.GroupRequestVOs.RequestVO;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.context.annotation.Profile;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** C 端求团（[API 清单 §2.8]）。拼团在 {@code promotion.api.mp.MpGroupController}。 */
@Profile("api")
@RestController
@Validated
public class MpGroupRequestController {

    private final GroupRequestService requestService;

    public MpGroupRequestController(GroupRequestService requestService) {
        this.requestService = requestService;
    }

    @GetMapping("/mp/group-request")
    public List<RequestVO> requestList() {
        return requestService.requestList();
    }

    @PostMapping("/mp/group-request")
    public RequestVO createRequest(@RequestBody @Valid CreateRequestReq req) {
        return requestService.createRequest(new GroupRequestService.CreateRequestCommand(
                req.title(), req.description(), req.images(),
                req.expectCount() == null ? 1 : req.expectCount(),
                req.days() == null ? 7 : req.days()));
    }

    @GetMapping("/mp/group-request/{requestNo}")
    public RequestVO requestDetail(@PathVariable String requestNo) {
        return requestService.requestDetail(requestNo);
    }

    @PostMapping("/mp/group-request/{requestNo}/interest")
    public RequestVO toggleInterest(@PathVariable String requestNo) {
        return requestService.toggleInterest(requestNo);
    }

    @GetMapping("/mp/group-request/{requestNo}/quotes")
    public List<QuoteVO> quotes(@PathVariable String requestNo) {
        return requestService.quotes(requestNo);
    }

    @PostMapping("/mp/group-request/{requestNo}/choose")
    public RequestVO choose(@PathVariable String requestNo, @RequestBody @Valid ChooseReq req) {
        return requestService.choose(requestNo, req.quoteNo());
    }

    /** 改价公示（ADR-003）。**游客也能看** —— 公示的意义就在于人人可查。 */
    /** 求团发起人确认收货，需求单收口 */
    @PostMapping("/mp/group-request/{requestNo}/confirm")
    public RequestVO confirmRequest(@PathVariable String requestNo) {
        return requestService.confirmRequest(requestNo);
    }

    @GetMapping("/mp/group-request/{requestNo}/price-history")
    public List<QuoteRevisionVO> priceHistory(@PathVariable String requestNo) {
        return requestService.priceHistory(requestNo);
    }

    public record CreateRequestReq(@NotBlank String title, String description, List<String> images,
                                   Integer expectCount, Integer days) {
    }

    public record ChooseReq(@NotBlank String quoteNo) {
    }
}
