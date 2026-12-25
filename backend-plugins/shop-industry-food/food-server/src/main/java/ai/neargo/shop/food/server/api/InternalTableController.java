package ai.neargo.shop.food.server.api;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.InternalFailureStatus.Base;
import ai.neargo.shop.common.InternalFailureStatus.On;
import ai.neargo.shop.common.InternalFailureStatus;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.config.ConditionalOnFoodEnabled;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration.PersistenceEnabled;
import ai.neargo.shop.food.dto.OperationResultVO;
import ai.neargo.shop.food.dto.TableOccupancyVO;
import ai.neargo.shop.food.dto.TableRecordVO;
import ai.neargo.shop.food.dto.TableResultVO;
import ai.neargo.shop.food.dto.TableVO;
import ai.neargo.shop.food.service.TableService;
import ai.neargo.shop.food.spi.TableInternalApi;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Conditional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Internal table transport reuses the platform service token without introducing a user session. */
@RestController
@Validated
@ConditionalOnFoodEnabled
@Conditional(PersistenceEnabled.class)
@InternalFailureStatus(base = Base.BASIC, on = {
        @On(status = 421, codes = ErrorCode.FOOD_TABLE_NOT_PREPAID),
        @On(status = 422, codes = {ErrorCode.FOOD_TABLE_TARGET_BUSY, ErrorCode.FOOD_TABLE_RESERVED}),
        @On(status = 423, codes = ErrorCode.FOOD_TABLE_PAYING),
        @On(status = 424, codes = ErrorCode.FOOD_TABLE_TARGET_ORDERING),
        @On(status = 425, codes = ErrorCode.FOOD_TABLE_MOVING)})
public class InternalTableController {
    private final TableService service;
    public InternalTableController(TableService service) { this.service=service; }
    @PostMapping(TableInternalApi.TABLE_LIST_PATH)
    public PageData<TableVO> listTables(@Valid @RequestBody TableInternalApi.TableLookup c) {
        return service.listTables(c.entityNo(), c.storeNo(), c.query());
    }
    @PostMapping(TableInternalApi.TABLE_GET_PATH)
    public TableResultVO getTable(@Valid @RequestBody TableInternalApi.TableIdentity c) {
        return service.getTable(c.entityNo(), c.storeNo(), c.tableNo());
    }
    @PostMapping(TableInternalApi.TABLE_CREATE_PATH)
    public TableResultVO createTable(@Valid @RequestBody TableInternalApi.TableCreateCommand c) {
        return service.createTable(c.entityNo(), c.storeNo(), c.actorNo(), c.table(), c.idempotencyKey());
    }
    @PostMapping(TableInternalApi.TABLE_SAVE_PATH)
    public TableResultVO saveTable(@Valid @RequestBody TableInternalApi.TableSaveCommand c) {
        return service.saveTable(c.entityNo(), c.storeNo(), c.tableNo(), c.actorNo(),
                c.table(), c.idempotencyKey());
    }
    @PostMapping(TableInternalApi.TABLE_STATUS_PATH)
    public TableResultVO setStatusTable(@Valid @RequestBody TableInternalApi.TableStatusCommand c) {
        return service.setStatusTable(c.entityNo(), c.storeNo(), c.tableNo(), c.actorNo(),
                c.table(), c.idempotencyKey());
    }
    @PostMapping(TableInternalApi.TABLE_OCCUPANCY_LIST_PATH)
    public PageData<TableOccupancyVO> listOccupancies(
            @Valid @RequestBody TableInternalApi.TableOccupancyLookup c) {
        return service.listOccupancies(c.entityNo(), c.storeNo(), c.query());
    }
    @PostMapping(TableInternalApi.TABLE_RECORD_LIST_PATH)
    public PageData<TableRecordVO> listRecords(@Valid @RequestBody TableInternalApi.TableRecordLookup c) {
        return service.listRecords(c.entityNo(), c.storeNo(), c.query());
    }
    @PostMapping(TableInternalApi.TABLE_CLEAN_PATH)
    public TableResultVO cleanTable(@Valid @RequestBody TableInternalApi.TableCleanCommand c) {
        return service.cleanTable(c.entityNo(), c.storeNo(), c.tableNo(), c.actorNo(), c.version(),
                c.idempotencyKey());
    }
    @PostMapping(TableInternalApi.TABLE_TRANSFER_PREPAY_PATH)
    public OperationResultVO transferPrepay(@Valid @RequestBody TableInternalApi.TablePrepayTransferCommand c) {
        return service.transferPrepay(c.entityNo(), c.storeNo(), c.actorNo(), c.transfer(), c.idempotencyKey());
    }
    @PostMapping(TableInternalApi.TABLE_ARCHIVE_PATH)
    public OperationResultVO archiveTable(@Valid @RequestBody TableInternalApi.TableArchiveCommand c) {
        return service.archiveTable(c.entityNo(), c.storeNo(), c.tableNo(), c.actorNo(),
                c.table(), c.idempotencyKey());
    }
}
