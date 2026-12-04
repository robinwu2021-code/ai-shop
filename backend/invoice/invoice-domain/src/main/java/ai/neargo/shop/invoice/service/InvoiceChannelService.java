package ai.neargo.shop.invoice.service;

import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.AccountView;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.ActivateCommand;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.CreateAccountCommand;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.CredentialsCommand;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.RouteView;
import ai.neargo.shop.invoice.entity.IvcRegimeProfile;
import ai.neargo.shop.spi.invoice.InvoicePort.Scope;
import java.util.List;
import java.util.Optional;

public interface InvoiceChannelService {
    /** 直接开通第一步：建 {@code PENDING} 账户；同一主体、税制、厂商、环境再调一次回原账户。 */
    AccountView createAccount(Scope scope, CreateAccountCommand command);

    /** 直接开通第二步：向厂商核验凭据，通过后启用并设为当前账户。 */
    RouteView submitCredentials(Scope scope, String accountNo, CredentialsCommand command);

    /** 在已启用的账户之间切换当前账户（运营代办）。 */
    RouteView activate(Scope scope, ActivateCommand command);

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
