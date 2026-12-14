package ai.neargo.shop.invoice.service;

import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.AccountView;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.ActivateCommand;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.CreateAccountCommand;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.CredentialsCommand;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.RouteView;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.SwitchCheckView;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.SwitchCommand;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.VerificationView;
import ai.neargo.shop.invoice.entity.IvcRegimeProfile;
import ai.neargo.shop.spi.invoice.InvoicePort.Scope;
import java.util.List;
import java.util.Optional;

public interface InvoiceChannelService {
    /** 直接开通第一步：建 {@code PENDING} 账户；同一主体、税制、厂商、环境再调一次回原账户。 */
    AccountView createAccount(Scope scope, CreateAccountCommand command);

    /**
     * 直接开通第二步：向厂商核验凭据，通过后启用；带号段与路由版本时同时设为当前账户。
     * 返回当前路由（只核验时是未变的路由，还没有路由时 {@code activeAccountNo} 为空）。
     */
    RouteView submitCredentials(Scope scope, String accountNo, CredentialsCommand command);

    /** 在已启用的账户之间切换当前账户（运营代办）。 */
    RouteView activate(Scope scope, ActivateCommand command);

    /** 商家端设为当前（S1、S5）：从别的账户切过来时先做 {@link #switchCheck} 的检查。 */
    RouteView activate(Scope scope, SwitchCommand command);

    /** 切换预检（S5）：上传积压、各开票门店在目标账户本期有没有可用号段。 */
    SwitchCheckView switchCheck(Scope scope, String accountNo);

    /** 单个账户测试连线（S4）。 */
    VerificationView verify(Scope scope, String accountNo);

    List<AccountView> accounts(Scope scope);
    List<RouteView> routes(Scope scope);

    /** Resolve under the current issuance transaction and keep its route locked until commit. */
    Optional<BoundAccount> activeForIssue(Scope scope, String regimeCode);

    /** Load the original account identity using its latest verified credential revision. */
    Optional<BoundAccount> historical(String tenantNo, String entityNo, String accountNo);

    record BoundAccount(
            String accountNo, String channelCode, String environment, long accountRevision, long routeVersion,
            IvcRegimeProfile profile) {}
}
