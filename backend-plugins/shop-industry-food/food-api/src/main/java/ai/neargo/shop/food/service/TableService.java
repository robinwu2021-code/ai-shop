package ai.neargo.shop.food.service;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.ArchiveTableReq;
import ai.neargo.shop.food.dto.CreateTableAreaReq;
import ai.neargo.shop.food.dto.CreateTableReq;
import ai.neargo.shop.food.dto.ListTableAreasQuery;
import ai.neargo.shop.food.dto.ListTablesQuery;
import ai.neargo.shop.food.dto.OperationResultVO;
import ai.neargo.shop.food.dto.SaveTableAreaReq;
import ai.neargo.shop.food.dto.SaveTableReq;
import ai.neargo.shop.food.dto.SetStatusTableAreaReq;
import ai.neargo.shop.food.dto.SetStatusTableReq;
import ai.neargo.shop.food.dto.TableAreaResultVO;
import ai.neargo.shop.food.dto.TableAreaVO;
import ai.neargo.shop.food.dto.TableCommands;
import ai.neargo.shop.food.dto.TableOccupancyVO;
import ai.neargo.shop.food.dto.TableRecordVO;
import ai.neargo.shop.food.dto.TableResultVO;
import ai.neargo.shop.food.dto.TableVO;

/** Table and area configuration share one local/remote contract without owning payment or inventory. */
public interface TableService {
    PageData<TableAreaVO> listTableAreas(String entityNo, String storeNo, ListTableAreasQuery query);
    TableAreaResultVO createTableArea(String entityNo, String storeNo, String actorNo,
            CreateTableAreaReq req, String idempotencyKey);
    TableAreaResultVO saveTableArea(String entityNo, String currentStoreNo, String areaNo, String actorNo,
            SaveTableAreaReq req, String idempotencyKey);
    TableAreaResultVO setStatusTableArea(String entityNo, String currentStoreNo, String areaNo, String actorNo,
            SetStatusTableAreaReq req, String idempotencyKey);
    PageData<TableVO> listTables(String entityNo, String storeNo, ListTablesQuery query);
    TableResultVO getTable(String entityNo, String currentStoreNo, String tableNo);
    TableResultVO createTable(String entityNo, String storeNo, String actorNo, CreateTableReq req,
            String idempotencyKey);
    TableResultVO saveTable(String entityNo, String currentStoreNo, String tableNo, String actorNo, SaveTableReq req,
            String idempotencyKey);
    TableResultVO setStatusTable(String entityNo, String currentStoreNo, String tableNo, String actorNo,
            SetStatusTableReq req, String idempotencyKey);
    /** 门店桌台的占用历史，最近开始的在前。 */
    default PageData<TableOccupancyVO> listOccupancies(String entityNo, String storeNo,
            TableCommands.OccupancyList query) {
        throw new UnsupportedOperationException("Table occupancy history is not installed");
    }
    /** 一桌从开台到收款的操作记录，最近的在前；预点单号与先付批次号必须给且只给一个。不带员工姓名。 */
    default PageData<TableRecordVO> listRecords(String entityNo, String storeNo, TableCommands.RecordList query) {
        throw new UnsupportedOperationException("Table records are not installed");
    }
    /**
     * 店员确认已清台：待清 → 空闲；只有先付客人占着的桌也收（客人提早离开），结束占用后直接空闲。
     * 有预点单占着、本来就空闲、版本不对都回冲突。
     */
    default TableResultVO cleanTable(String entityNo, String currentStoreNo, String tableNo, String actorNo,
            long version, String idempotencyKey) {
        throw new UnsupportedOperationException("Table cleaning is not installed");
    }
    /**
     * 先付、已付款的桌换到空桌：批次、会话、购物车跟着换，原桌转待清（TDD-餐饮先付换桌与完成 §2）。
     * 桌已换、其余几步还在补时状态是 {@code RECOVERING}，后台会做完。
     */
    default OperationResultVO transferPrepay(String entityNo, String currentStoreNo, String actorNo,
            TableCommands.PrepayTransfer req, String idempotencyKey) {
        throw new UnsupportedOperationException("Prepaid table transfer is not installed");
    }
    OperationResultVO archiveTable(String entityNo, String currentStoreNo, String tableNo, String actorNo,
            ArchiveTableReq req, String idempotencyKey);
}
