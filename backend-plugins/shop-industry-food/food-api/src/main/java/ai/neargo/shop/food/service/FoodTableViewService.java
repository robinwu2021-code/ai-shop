package ai.neargo.shop.food.service;

import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.TableContracts.TableAccessVO;
import ai.neargo.shop.food.dto.TableContracts.TableViewVO;

/**
 * 桌面同步（TDD-餐饮点餐事件与旁路 P3）：推送连接核验会话、顾客拉桌面摘要、同步消费者把批次换成预点单。
 * 独立部署时推送连接在网关侧，所以这三件都要能远程调。
 */
public interface FoodTableViewService {
    /** 核验顾客会话（凭证、没撤没过期、挂了预点单就要求预点单还在桌上），认出它的桌与预点单。 */
    TableAccessVO customerAccess(CartAccess access);

    TableViewVO customerView(CartAccess access);

    /** 批次所属的预点单；批次不存在或不属于预点单（自取、外送）时为空。 */
    String checkOfBatch(String entity, String batchNo);
}
