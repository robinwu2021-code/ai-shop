package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 购物车：谁、在哪家店、哪种履约方式、配送信息；可挂在到店单或预约单上
 *
 * <p>表 {@code ord_cart}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_cart")
public class OrdCart extends BaseEntity {

    /** 商家经营主体编号（业务发生时的主体） */
    private String entityNo;

    /** 购物车号，业务唯一 */
    private String cartNo;

    /** 下单门店编号 */
    private String storeNo;

    /** 挂靠的到店单（台账）编号，堂食开台后加菜时填 */
    private String checkNo;

    /** 挂靠的预约单编号，预约时预点商品时填；与 check_no 至多填一个 */
    private String appointmentNo;

    /** 无台会话编号，未开台的扫码点单会话 */
    private String sessionNo;

    /** 购物车状态：OPEN 可编辑 / SUBMITTING 提交下单中 / CLOSED 已关闭（已下单或作废） */
    private String status;

    /** 买家编号，真实买家或获准的匿名主体 */
    private String buyerNo;

    /** 下单入口：CASHIER 收银台 / WAITER 服务员点单 / QR_H5 扫码 H5 / MINI_APP 小程序 / KIOSK 自助机 */
    private String orderSource;

    /** 履约方式：DINE_IN 堂食 / PICKUP 自取 / DELIVERY 外送 */
    private String fulfillment;

    /** 预约出餐或取货时点，为空表示尽快 */
    private LocalDateTime scheduledAt;

    /** 外送收货人姓名，仅 DELIVERY 时填 */
    private String receiverName;

    /** 外送收货人电话 */
    private String receiverPhone;

    /** 外送详细地址 */
    private String address;

    /** 配送备注（如放门口、按门铃） */
    private String deliveryInstruction;

    /** 收货地址纬度，乘以 10^6 的整数 */
    private Integer latE6;

    /** 收货地址经度，乘以 10^6 的整数 */
    private Integer lngE6;
}
