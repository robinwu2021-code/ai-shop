package ai.neargo.shop.invoice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.LocalDateTime;

/**
 * 开票通道：商家直接开通（TDD-B端接口新分库10500修复 D3）。不设申请与审核：
 * 先 {@link CreateAccountCommand} 建账户，再 {@link CredentialsCommand} 提交凭据，核验通过即启用并设为当前。
 */
public final class InvoiceChannelDtos {
    private InvoiceChannelDtos() {}

    /**
     * 第一步：建账户。
     *
     * @param accountCode 厂商侧的商家代号；厂商按卖方税号派生时可不填
     */
    public record CreateAccountCommand(
            @NotBlank @Size(max = 16) String regimeCode,
            @NotBlank @Size(max = 32) String channelCode,
            @Size(max = 64) String accountCode) {}

    /** 第二步：提交凭据并设为当前。凭据不回显、不进日志。 */
    public record CredentialsCommand(
            @NotBlank @Size(max = 128) String user,
            @NotBlank @Size(max = 256) String password,
            @Pattern(regexp = "[A-Fa-f0-9]{32}") String qrAesKeyHex,
            @NotBlank @Size(max = 32) String rangeNo,
            @NotNull @PositiveOrZero Long expectedRouteVersion) {
        @Override public String toString() { return "CredentialsCommand[redacted]"; }
    }

    /** 运营代商家在已启用的账户之间切换当前账户。 */
    public record ActivateCommand(
            @NotBlank @Size(max = 64) String entityNo,
            @NotBlank @Size(max = 64) String accountNo,
            @NotNull @PositiveOrZero Long expectedRouteVersion,
            @NotBlank @Size(max = 32) String rangeNo) {}

    /** @param status {@link ai.neargo.shop.invoice.service.ChannelAccountStatus} 的取值 */
    public record AccountView(
            String accountNo, String entityNo, String regimeCode, String channelCode, String environment,
            String sellerTaxId, long currentRevision, String status, LocalDateTime verifiedAt) {}

    public record RouteView(
            String entityNo, String regimeCode, String environment, String activeAccountNo, long routeVersion,
            LocalDateTime updatedAt) {}
}
