package ai.neargo.shop.food.service;

import ai.neargo.shop.food.dto.PrintFactVO;
import ai.neargo.shop.spi.food.DiningServiceEvent;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 餐饮接打印中心（TDD-餐饮点餐事件与旁路 P2a、P2b·K2）：出品单、加菜单、结帐单由事件自动冻结，预结单由店员手动要。
 * 嵌入部署是本进程实现；独立部署时网关侧经内部接口调餐饮服务，冻结与发就绪事件都在餐饮服务里做。
 */
public interface FoodPrintService {
    /** 来源类型 → 打印场景（打印中心的场景目录一对一）；本地与远程的打印来源端口共用。 */
    Map<String, String> SCENE_OF = Map.of("KITCHEN_RELEASE", "KITCHEN", "KITCHEN_ADDITION", "KITCHEN_ADD",
            "FOOD_SETTLEMENT", "CHECKOUT", "FOOD_BILL", "PRE_BILL", "KITCHEN_VOID", "KITCHEN_VOID",
            "KITCHEN_URGE", "URGE", "KITCHEN_HOLD", "KITCHEN_HOLD", "KITCHEN_FIRE", "KITCHEN_FIRE",
            "FOOD_TABLE_TRANSFER", "TABLE_TRANSFER");

    /** 冻结这桌正在收款的那张结帐单的预结单；同一张结帐单重复要回同一张。没有正在收款的结帐单时冲突。 */
    PrintFactVO preBill(String entityNo, String storeNo, String checkNo);

    /**
     * 受理的一批按工位冻结出品单或加菜单并发就绪事件；重复调用读回已冻结的。
     *
     * @return {@code false} 表示出品单还没建好（出品与打印同时收到受理事件），调用方稍后重试
     */
    boolean freezeKitchen(String entityNo, String storeNo, String batchNo);

    /** 付清的后付结帐单冻结一张结帐单并发就绪事件；没付清、不是后付一桌结帐的不打。重复调用读回已冻结的。 */
    void freezeCheckout(String entityNo, String storeNo, String settlementNo);

    /**
     * 后厨对一条制作任务的退菜（{@code VOID}）、催菜（{@code URGE}）、等叫（{@code HOLD}）或叫起（{@code FIRE}）：
     * 冻结一张对应的单并发就绪事件，
     * 原票号填同一批次同一工位的出品单打印事实。别的动作、非制作任务不打。按后厨事件号去重。
     */
    void freezeTaskEvent(String entityNo, String storeNo, String eventNo, String taskNo, String action,
            BigDecimal qty, String reason);

    /** 一次叫起：每个工位冻结一张叫起单，列出这次要做的菜和份数。按 {@code eventNo} 去重，重送读回已冻结的。 */
    void freezeFire(String entityNo, String storeNo, String eventNo, List<DiningServiceEvent.Fired> fired);

    /** 换台：这桌每个还有菜没上的工位冻结一张换台单并发就绪事件；菜都上完的工位不打。按换台操作号去重。 */
    void freezeTransfer(String entityNo, String storeNo, String checkNo, String transferNo,
            List<String> fromTableNos, List<String> toTableNos);

    /** 先付桌换桌：没有预点单，按跟着走的批次出换台单，其余与 {@link #freezeTransfer} 相同。 */
    void freezeBatchTransfer(String entityNo, String storeNo, List<String> batchNos, String transferNo,
            List<String> fromTableNos, List<String> toTableNos);
}
