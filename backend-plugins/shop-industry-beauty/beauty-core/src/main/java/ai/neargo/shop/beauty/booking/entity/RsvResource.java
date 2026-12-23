package ai.neargo.shop.beauty.booking.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/** 行业库的预约资源：STAFF 为主体级（store_no 空、经 personnel_no 关联平台人员），ROOM/SEAT/DEVICE 归属门店。 */
@Getter
@Setter
@TableName("rsv_resource")
public class RsvResource extends BaseEntity {
    /** 资源状态：在用、停用。 */
    public static final String ACTIVE = "ACTIVE";
    public static final String SUSPENDED = "SUSPENDED";
    private String entityNo;
    private String resourceNo;
    private String storeNo;
    private String resourceType;
    private String personnelNo;
    private String name;
    private Integer capacity;
    private String status;
    private String openOccupationNo;
}
