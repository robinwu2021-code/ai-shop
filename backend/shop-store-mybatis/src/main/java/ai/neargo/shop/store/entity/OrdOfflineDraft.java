package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/**
 * 离线草稿单：断网时在设备上签名暂存的订单，联网后转正
 *
 * <p>表 {@code ord_offline_draft}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_offline_draft")
public class OrdOfflineDraft extends BaseEntity {

    /** 商家主体编号（业务发生时的主体快照，不等于账号或支付商户号） */
    private String entityNo;

    /** 门店编号 */
    private String storeNo;

    /** 离线草稿单号 */
    private String draftNo;

    /** 生成草稿的收银设备编号 */
    private String deviceNo;

    /** 设备代次：设备重置或换绑后递增，用于识别旧设备的草稿 */
    private Long deviceGeneration;

    /** 设备签名所用密钥在密钥库中的编号 */
    private String keyNo;

    /** 设备内草稿流水序号 */
    private Long sequenceNo;

    /** 草稿内容：购物车、订单行、离线收款等，订单行在其中 */
    private String payloadJson;

    /** 设备对草稿内容的签名值（用于验真，不是密钥） */
    private String signatureValue;

    /** 状态：PENDING 待上传、APPLIED 已转正、PARTIAL 部分转正、REJECTED 被拒（签名或库存校验失败） */
    private String status;

    /** 离线时的收银会话编号 */
    private String sessionNo;

    /** 转正后生成的购物车编号 */
    private String cartNo;

    /** 已成功转正的行数 */
    private Integer appliedLines;

    /** 被拒或部分转正的原因码 */
    private String reason;

    /** 转正结果回执号（对应生成的订单） */
    private String receiptNo;

    /** 草稿内订单行总数，用于与已转正行数对比 */
    private Integer lineCount;
}
