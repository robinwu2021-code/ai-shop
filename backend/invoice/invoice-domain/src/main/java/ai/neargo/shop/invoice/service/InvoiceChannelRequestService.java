package ai.neargo.shop.invoice.service;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.invoice.dto.InvoiceChannelRequestDtos.OpsRequestQuery;
import ai.neargo.shop.invoice.dto.InvoiceChannelRequestDtos.RequestView;
import ai.neargo.shop.invoice.dto.InvoiceChannelRequestDtos.SubmitRequestCommand;
import ai.neargo.shop.spi.invoice.InvoicePort.Scope;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** 发票开通代办（台湾发票 P1 S14）。 */
public interface InvoiceChannelRequestService {

    /** 店长提交；同主体同门店同厂商只能有一张未完成的单。先过发票资格检查。 */
    RequestView submit(Scope scope, SubmitRequestCommand command);

    /** 本门店的代办，新的在前。 */
    List<RequestView> mine(Scope scope);

    /** 商家撤销还没被认领的单。 */
    RequestView cancel(Scope scope, String requestNo);

    /** 运营队列；{@code entityNos} 为运营的数据范围，{@code null} = 不限。 */
    PageData<RequestView> list(String tenantNo, Set<String> entityNos, OpsRequestQuery query);

    Optional<RequestView> find(String tenantNo, String requestNo);

    /** 运营认领：SUBMITTED → PROCESSING。 */
    RequestView claim(Scope scope, String requestNo);

    /** 运营驳回：未完成的单 → REJECTED。 */
    RequestView reject(Scope scope, String requestNo, String merchantReason);

    /** 运营代建账户后把账户挂到单上；没认领的顺带认领。 */
    RequestView attachAccount(Scope scope, String requestNo, String accountNo);

    /**
     * 账户已启用并设为使用中：该营业人挂了这个账户的未完成单，以及没挂账户、厂商相同的未完成单，一并 DONE。
     *
     * @return 完成了几张
     */
    int completeForAccount(Scope scope, String accountNo, String channelCode);
}
