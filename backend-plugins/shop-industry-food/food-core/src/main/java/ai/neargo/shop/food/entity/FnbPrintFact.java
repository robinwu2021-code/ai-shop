package ai.neargo.shop.food.entity;

import ai.neargo.shop.common.BaseEntity;

import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 餐饮打印事实（TDD-餐饮点餐事件与旁路 P2a）：冻结给打印中心的打印文档。
 *
 * <p>打印中心只认已冻结、摘要对得上的事实；补印、重打都按这一行出，不再回头读出品单或结帐单，
 * 所以文档按文本存（JSON 列会重排键，摘要就对不上）。
 */
@Getter
@Setter
@TableName("fnb_print_fact")
public class FnbPrintFact extends BaseEntity {
    private String entityNo;
    private String printFactNo;
    private String storeNo;
    private String sourceType;
    private String sourceNo;
    /** 出品工位；整单类（结帐、预结）为空串，唯一键才能兜住重复冻结。 */
    private String stationNo;
    private String scene;
    private String triggerType;
    private String bizRevision;
    private String snapshot;
    private String snapshotHash;
    private LocalDateTime occurredAt;
}
