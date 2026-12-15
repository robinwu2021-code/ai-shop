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

    /**
     * 第二步：提交凭据。凭据不回显、不进日志。
     *
     * <p>{@code rangeNo}、{@code expectedRouteVersion} 成对：都带＝核验通过即启用并设为当前（原行为）；
     * 都不带＝只核验并存凭据，账户启用但路由不变（发票设置优化 S1，之后用 {@link SwitchCommand} 启用）。
     */
    public record CredentialsCommand(
            @NotBlank @Size(max = 128) String user,
            @NotBlank @Size(max = 256) String password,
            @Pattern(regexp = "[A-Fa-f0-9]{32}") String qrAesKeyHex,
            @Size(max = 32) String rangeNo,
            @PositiveOrZero Long expectedRouteVersion) {
        @Override public String toString() { return "CredentialsCommand[redacted]"; }

        /** 只核验、不设为当前 */
        public boolean verifyOnly() { return rangeNo == null && expectedRouteVersion == null; }

        /** 两个只带了一个 */
        public boolean halfRoute() { return (rangeNo == null) != (expectedRouteVersion == null); }
    }

    /**
     * 商家端把已启用的账户设为使用中（发票设置优化 S1、S5）。主体取登录上下文。
     *
     * @param rangeNo 开通时绑定的本期号段；切换时可不带，改为检查各店号段并改绑可改绑的手动号段
     */
    public record SwitchCommand(
            @NotBlank @Size(max = 64) String accountNo,
            @NotNull @PositiveOrZero Long expectedRouteVersion,
            @Size(max = 32) String rangeNo) {}

    /** 切换预检（S5）：{@code ok} 为 false 时 {@code activations} 会被拒。 */
    public record SwitchCheckView(boolean ok, long pendingUploads, java.util.List<BlockingStore> blockingStores) {}

    /** @param reason {@code NO_USABLE_RANGE}：本期在新账户没有可用号段 */
    public record BlockingStore(String storeNo, String reason) {}

    /** 单个账户测试连线（S4）：用已存凭据向厂商核验，不改凭据与路由。 */
    public record VerificationView(String accountNo, String taxId, String name, LocalDateTime verifiedAt) {}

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
