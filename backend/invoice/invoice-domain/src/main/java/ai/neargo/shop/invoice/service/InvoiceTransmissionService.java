package ai.neargo.shop.invoice.service;

import ai.neargo.shop.invoice.gateway.ReceiptCapability;

import java.util.List;

import ai.neargo.shop.invoice.dto.InvoiceDtos.ProviderCheckVO;
import ai.neargo.shop.invoice.dto.InvoiceDtos.UploadBacklogVO;
import ai.neargo.shop.job.RecoveryBatch;
import ai.neargo.shop.spi.invoice.InvoicePort.Scope;
import java.time.Duration;
import java.time.Instant;

/** 把到期的上传任务送到开票通道；失败按种类分级处理，不改发票号码与金额（TDD-发票模块 §12）。 */
public interface InvoiceTransmissionService {

    /** 送达的算完成；没传成的（含被拒、账号有问题）算失败；主体已暂停、别处正在发的不计 */
    RecoveryBatch.Tally transmitDue(int limit);

    /** 账号核验通过后解除主体的上传暂停，把 HELD 任务放回待发。@return 放回的条数 */
    int releaseHeld(String tenantNo, String entityNo, String regimeCode);

    /**
     * 使用中账户重新提交凭据后（发票设置优化 S3）：清营业人暂停，并把挂在这个账户上、被暂停的上传放回 PENDING。
     */
    int releaseHeld(String tenantNo, String entityNo, String regimeCode, String accountNo);

    /** 把一张发票（含其折让）待人工处理的上传任务放回待发；不是本店的票 404，没有可重传的任务时拒绝。@return 放回的条数 */
    int retry(Scope scope, String invoiceNo);

    /** 同步上传：这张票（含折让）待传的任务立刻送出，返回被通道接受的条数（shop.invoice.transmission.sync）。 */
    int transmitNow(Scope scope, String invoiceNo);

    /**
     * 业务动作（开立 / 作废 / 折让）已提交后的同步上传：没开 shop.invoice.transmission.sync 时什么都不做；
     * 失败只记日志（事件名、单号、动作、异常类名），不抛，任务留在库里由重试补发。
     * @param type 触发的业务动作，只进日志
     * @return 是否做了同步上传（做了，发票的上传状态可能已变）
     */
    boolean transmitAfterAction(Scope scope, String invoiceNo, String type);

    /**
     * 期限巡检：未送达的任务到预警时点告警一次（WARN），过了法定期限再告警一次（ERROR）。
     * @return [新预警条数, 新逾期条数]
     */
    int[] checkDeadlines(int limit);

    /**
     * 向加值中心查一张发票的状态并对账：服务商已收到而本地上传任务未标送达的，补记为已送达；
     * 与本地状态不一致且没有待补传的任务时告警。只对服务商类通道（鲸跃）可用。
     */
    ProviderCheckVO checkWithProvider(Scope scope, String invoiceNo);

    /**
     * 注销进度巡检（TDD-发票-注销与同号重开 §3.2）：注销中且注销报文已送达的发票，每隔 {@code interval} 向服务商查一次；
     * 完成 → REVOKED（释放号码与来源单），失败 → 回到 ISSUED；超过 {@code pendingAlert} 仍未结束告警一次；
     * 已注销未重开且距期末不足 {@code reissueAlertBefore} 时提醒一次。
     * @return [完成数, 服务商回注销失败数, 告警数, 没查成数]；一张没查成不影响其余
     */
    int[] checkRevocations(Instant now, Duration interval, Duration pendingAlert,
            Duration reissueAlertBefore);

    /** 本门店的上传积压概览（B 端列表页提示用）。 */
    UploadBacklogVO backlog(Scope scope);

    /**
     * 处理一批回执（TDD-发票中等项 §2.3），状态只在这里推进：退件把已送达的任务转待人工、确认把未送达的补记为送达；
     * 早于任务最后一次更新的旧回执不处理。
     *
     * @return [退件转待人工, 补记送达, 未对上]
     */
    int[] applyReceipts(String gatewayCode, List<ReceiptCapability.Receipt> receipts);

    /** 向每个能拉回执的供应商取 {@code since} 之后的回执并处理。@return 前三项同 {@link #applyReceipts} 的合计，第四项是没取到的供应商数 */
    int[] pollReceipts(Instant since);
}
