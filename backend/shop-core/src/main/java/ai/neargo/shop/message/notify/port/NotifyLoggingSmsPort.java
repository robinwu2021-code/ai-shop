package ai.neargo.shop.message.notify.port;

import ai.neargo.shop.event.outbox.OutboxLease;
import ai.neargo.shop.common.otp.OtpScenes;
import ai.neargo.shop.event.outbox.OutboxLeaseLostException;
import ai.neargo.shop.message.entity.SysNotifyLog;
import ai.neargo.shop.message.notify.NotifyLogWriter;
import ai.neargo.shop.spi.notify.NotifyBizType;
import ai.neargo.shop.spi.notify.SendResult;
import ai.neargo.shop.spi.notify.SmsPort;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * 给短信通道套一层发送记录。
 *
 * <p><b>为什么是装饰器而不是写进各实现</b>：实现有四个（桩、阿里云，以及将来
 * 可能的第二家、第三家通道），写进去要各写一遍 —— 而**漏写的那个恰恰是最需要记录的**：
 * 刚接的新通道，正是最不确定「发没发出去」的时候。
 *
 * <p><b>失败也记，且先记后抛</b>：只记成功的话，这张表回答不了
 * 「他为什么没收到」—— 而那正是它存在的全部理由。
 */
@Component
@Primary
public class NotifyLoggingSmsPort implements SmsPort {

    private final SmsPort delegate;
    private final NotifyLogWriter writer;

    public NotifyLoggingSmsPort(@Qualifier("smsGateway") SmsPort delegate, NotifyLogWriter writer) {
        this.delegate = delegate;
        this.writer = writer;
    }

    private static final String TPL_SMS_OTP = "TPL_SMS_OTP";
    /** 来单提醒（TDD-来单四渠道与商家通知设置）。第二条业务模板 */
    private static final String TPL_SMS_ORDER_PAID = "TPL_SMS_ORDER_PAID";
    private static final String TPL_SMS_MCH_AFTER_SALE = "TPL_SMS_MCH_AFTER_SALE";
    /** 发货触达收件人（TDD-收件人物流触达与分享裂变）。第三条业务模板 */
    private static final String TPL_SMS_SHIP = "TPL_SMS_SHIP";

    @Override
    public SendResult sendOtp(String phone, String code) {
        return sendOtp(phone, code, SysNotifyLog.BIZ_OTP, null);
    }

    /**
     * @param bizType    让运营端的「测试发送」与真实 OTP 在记录里分得开 ——
     *                   混在一起的话，看到发送量激增时分不清是有人在刷还是有人在测
     * @param operatorNo 手动触发时是操作人；OTP 这类自动发出的传 null
     */
    @Override public void requireOtpScene(String scene) { delegate.requireOtpScene(scene); }
    @Override public void requireOtpScene(String phone, String scene) { delegate.requireOtpScene(phone, scene); }

    @Override
    public SendResult sendOtp(String phone, String code, String bizType, String operatorNo) {
        return sendOtpForScene(phone, code, OtpScenes.LOGIN, bizType, operatorNo);
    }

    @Override
    public SendResult sendOtpForScene(String phone, String code, String scene, String bizType, String operatorNo) {
        String logicalTemplate = OtpScenes.LOGIN.equals(scene) ? TPL_SMS_OTP : "OTP_" + scene;
        try {
            OutboxLease.check();
            SendResult r = OtpScenes.LOGIN.equals(scene) ? delegate.sendOtp(phone, code)
                    : delegate.sendOtpForScene(phone, code, scene, bizType, operatorNo);
            writer.writeWithContent(SysNotifyLog.SMS, bizType, phone, r.templateCode(),
                    logicalTemplate, SysNotifyLog.SENT, null, r.providerMsgId(), operatorNo, r.content());
            return r;
        } catch (OutboxLeaseLostException e) {
            throw e;
        } catch (RuntimeException e) {
            writer.writeWithContent(SysNotifyLog.SMS, bizType, phone, null,
                    logicalTemplate, SysNotifyLog.FAILED, e.getMessage(), null, operatorNo, e instanceof SmsException sms ? sms.content() : null);
            throw e;
        }
    }

    /**
     * 来单提醒。**先记后抛**，与上面同一个形状 ——
     * 「吞不吞」是调用方的决定（见 {@link SmsPort#sendOrderPaid}）：
     * 来单的四条出口要互不拖累，而店主手动「测试发一条」时要把失败原样给他看。
     */
    @Override
    public SendResult sendOrderPaid(String phone, String subOrderNo, String amountYuan) {
        try {
            OutboxLease.check();
            SendResult r = delegate.sendOrderPaid(phone, subOrderNo, amountYuan);
            writer.writeWithContent(SysNotifyLog.SMS, NotifyBizType.TRADE_NOTIFY, phone, r.templateCode(),
                    TPL_SMS_ORDER_PAID, SysNotifyLog.SENT, null, r.providerMsgId(), null, r.content());
            return r;
        } catch (OutboxLeaseLostException e) {
            throw e;
        } catch (RuntimeException e) {
            writer.writeWithContent(SysNotifyLog.SMS, NotifyBizType.TRADE_NOTIFY, phone, null,
                    TPL_SMS_ORDER_PAID, SysNotifyLog.FAILED, e.getMessage(), null, null, e instanceof SmsException sms ? sms.content() : null);
            throw e;
        }
    }

    @Override
    public SendResult sendAfterSaleApplied(String phone, String afterSaleNo) {
        try {
            OutboxLease.check();
            SendResult r = delegate.sendAfterSaleApplied(phone, afterSaleNo);
            writer.writeWithContent(SysNotifyLog.SMS, NotifyBizType.TRADE_NOTIFY, phone, r.templateCode(),
                    TPL_SMS_MCH_AFTER_SALE, SysNotifyLog.SENT, null, r.providerMsgId(), null, r.content());
            return r;
        } catch (OutboxLeaseLostException e) {
            throw e;
        } catch (RuntimeException e) {
            writer.writeWithContent(SysNotifyLog.SMS, NotifyBizType.TRADE_NOTIFY, phone, null,
                    TPL_SMS_MCH_AFTER_SALE, SysNotifyLog.FAILED, e.getMessage(), null, null, e instanceof SmsException sms ? sms.content() : null);
            throw e;
        }
    }

    /**
     * 发货触达收件人。**先记后抛**，形状同上，bizType 用 {@code SHIP_NOTIFY} ——
     * 运营端据此把发货短信与交易通知分开统计（见 {@link NotifyBizType#SHIP_NOTIFY}）。
     */
    @Override
    public SendResult sendShipToRecipient(String phone, String receiverName, String trackUrl) {
        try {
            OutboxLease.check();
            SendResult r = delegate.sendShipToRecipient(phone, receiverName, trackUrl);
            writer.writeWithContent(SysNotifyLog.SMS, NotifyBizType.SHIP_NOTIFY, phone, r.templateCode(),
                    TPL_SMS_SHIP, SysNotifyLog.SENT, null, r.providerMsgId(), null, r.content());
            return r;
        } catch (OutboxLeaseLostException e) {
            throw e;
        } catch (RuntimeException e) {
            writer.writeWithContent(SysNotifyLog.SMS, NotifyBizType.SHIP_NOTIFY, phone, null,
                    TPL_SMS_SHIP, SysNotifyLog.FAILED, e.getMessage(), null, null, e instanceof SmsException sms ? sms.content() : null);
            throw e;
        }
    }
}
