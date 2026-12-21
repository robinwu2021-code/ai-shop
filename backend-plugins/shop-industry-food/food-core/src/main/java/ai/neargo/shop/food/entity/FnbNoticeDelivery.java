package ai.neargo.shop.food.entity;

import ai.neargo.shop.common.BaseEntity;

import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 一条待播通知（TDD-餐饮点餐事件与旁路 P4）。
 *
 * <p>同一事件同一目标只有一条（唯一键兜底），发件箱重投不会播两遍；设备领取时拿到租约凭证，凭证过期别的设备可以再领，
 * 确认要凭证对得上；过了 {@code expiresAt} 不再给任何设备。
 */
@Getter
@Setter
@TableName("fnb_notice_delivery")
public class FnbNoticeDelivery extends BaseEntity {
    private String entityNo;
    private String deliveryNo;
    private String storeNo;
    private String sourceEventNo;
    private String targetKind;
    private String targetRef;
    private String text;
    private Integer voice;
    private String status;
    private String leaseToken;
    private LocalDateTime leaseUntil;
    private String claimDeviceNo;
    private String result;
    private LocalDateTime expiresAt;
}
