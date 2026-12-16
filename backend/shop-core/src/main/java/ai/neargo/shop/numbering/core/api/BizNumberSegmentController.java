package ai.neargo.shop.numbering.core.api;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.numbering.NumberPrefixRegistry;
import ai.neargo.shop.numbering.SequenceNumbers;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Pocket 离线号段（22 号 D1 §2.6）：联网时领一段序号，离线时按「前缀 + 本机业务日 yyMMdd + 6 位」自己出号，
 * 与服务端发的号同一个计数器，全局不重。只开放注册表 offline=Y 的前缀（L、SH、DE、CM、EX）。
 * 号段不跨 999999 的回绕点，可能少于请求的个数。要登录到一家门店（取会话里的门店）。
 */
@Profile("api")
@RestController
@Validated
public class BizNumberSegmentController {
    private final SequenceNumbers numbers;

    public BizNumberSegmentController(SequenceNumbers numbers) {
        this.numbers = numbers;
    }

    @PreAuthorize("@perm.merchantAccount()")
    @PostMapping("/biz/number/segment/allocate")
    public SequenceNumbers.Range allocate(@RequestBody @Valid AllocateBody body) {
        BizContext.requireStoreNo();
        var entry = NumberPrefixRegistry.get().find(body.prefix());
        if (entry.isEmpty() || !entry.get().offline()) throw BizException.of(ErrorCode.BAD_REQUEST);
        return numbers.allocate(body.prefix(), body.size());
    }

    public record AllocateBody(@NotNull @Pattern(regexp = "[A-Z]{1,3}") String prefix,
            @Min(1) @Max(1000) int size) {}
}
