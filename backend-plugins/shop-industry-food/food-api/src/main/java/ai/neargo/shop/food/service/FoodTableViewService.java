package ai.neargo.shop.food.service;

import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.TableBillVO;
import ai.neargo.shop.food.dto.TableContracts.TableAccessVO;
import ai.neargo.shop.food.dto.TableContracts.TableViewVO;

import java.util.Set;

/**
 * 桌面同步（TDD-餐饮点餐事件与旁路 P3）：推送连接核验会话、顾客拉桌面摘要、同步消费者把批次换成预点单。
 * 独立部署时推送连接在网关侧，所以这几件都要能远程调。
 */
public interface FoodTableViewService {
    /** 核验顾客会话（凭证、没撤没过期、挂了预点单就要求预点单还在桌上），认出它的桌与预点单。 */
    TableAccessVO customerAccess(CartAccess access);

    TableViewVO customerView(CartAccess access);

    /** 先吃后付的整桌帐单（TDD-餐饮整桌帐单）；只读，会话没挂预点单（没开台、先付桌）、失效或已清台都回未找到。 */
    TableBillVO customerBill(CartAccess access);

    /** 批次所属的预点单；批次不存在或不属于预点单（自取、外送）时为空。 */
    String checkOfBatch(String entity, String batchNo);

    /**
     * 先付堂食批次所在的桌（冻结在批次上，TDD-餐饮先付堂食 §2.1）；挂预点单的、自取外送的为空。
     */
    default String tableOfBatch(String entity, String batchNo) {
        return null;
    }

    /** 批次的取餐方式（{@code DINE_IN}、{@code PICKUP}、{@code DELIVERY}）；批次不存在时为空。 */
    default String fulfillmentOfBatch(String entity, String batchNo) {
        return null;
    }

    /**
     * 先付门店里估计有人在用餐的桌（TDD-餐饮先付堂食 §2.3 甲，推算、不占台）：桌上有待付的先付堂食批次，
     * 或最近 {@code 90} 分钟内受理过，或有没过期的先付桌码会话。
     */
    default Set<String> prepayDiningTables(String entity, String store) {
        return Set.of();
    }
}
