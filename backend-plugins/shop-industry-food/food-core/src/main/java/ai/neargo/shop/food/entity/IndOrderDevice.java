package ai.neargo.shop.food.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/** 点餐屏在门店设备表（行业库 {@code ind_store_device}）里的行；只取点餐屏用得到的列，凭证只存哈希。 */
@Getter
@Setter
@TableName("ind_store_device")
public class IndOrderDevice extends BaseEntity {
    /** 点餐屏的设备类型；同一张表里还有厨显、叫号屏等，查询都要带上它。 */
    public static final String TYPE = "ORDER_SCREEN";

    private String entityNo;
    private String storeNo;
    private String deviceNo;
    private String deviceType;
    private String displayName;
    private String status;
    private Long generation;
    private byte[] credentialHash;
}
