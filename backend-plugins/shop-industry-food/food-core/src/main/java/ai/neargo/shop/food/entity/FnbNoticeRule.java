package ai.neargo.shop.food.entity;

import ai.neargo.shop.common.BaseEntity;

import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Getter;
import lombok.Setter;

/**
 * 门店通知规则（TDD-餐饮点餐事件与旁路 P4）：哪种事件的哪个动作播给谁、用什么文案。
 *
 * <p>一条规则由（门店, 事件, 动作, 目标种类, 目标）认定，保存按版本号改；停用不删，免得重新启用时丢了文案。
 */
@Getter
@Setter
@TableName("fnb_notice_rule")
public class FnbNoticeRule extends BaseEntity {
    private String entityNo;
    private String storeNo;
    private String eventType;
    private String action;
    private String targetKind;
    /** 工位号或设备号；收银、服务员为空串表示任一台，唯一键才兜得住。 */
    private String targetRef;
    private String template;
    private Integer voice;
    private Integer enabled;
}
