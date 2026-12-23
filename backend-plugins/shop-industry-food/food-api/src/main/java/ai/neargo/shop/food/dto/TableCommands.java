package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;

/**
 * 桌区、桌台接口新格式的请求体（09-API设计 §0.6：一律 POST，路径不放编号）。
 *
 * <p>每个请求体 = 原来在路径里的编号 + 原来的请求体或查询参数，平铺在同一层。原有的请求对象不动
 * （旧路径留给 Pocket 的那几个还在用），这里只在外面加编号，所以字段约束只写一处。
 * {@code storeNo} 可以不传：不传就是当前门店（{@code X-Store-No}）。
 */
public final class TableCommands {
    private TableCommands() {
    }

    public record AreaList(@Size(max = 32) String storeNo, @JsonUnwrapped @Valid ListTableAreasQuery query) {
    }

    public record AreaCreate(
            @Size(max = 32) String storeNo, @JsonUnwrapped @Valid @NotNull CreateTableAreaReq area) {
    }

    public record AreaUpdate(
            @NotBlank @Size(max = 32) String areaNo, @JsonUnwrapped @Valid @NotNull SaveTableAreaReq area) {
    }

    public record AreaSetStatus(
            @NotBlank @Size(max = 32) String areaNo, @JsonUnwrapped @Valid @NotNull SetStatusTableAreaReq change) {
    }

    public record TableList(@Size(max = 32) String storeNo, @JsonUnwrapped @Valid ListTablesQuery query) {
    }

    public record TableCreate(@Size(max = 32) String storeNo, @JsonUnwrapped @Valid @NotNull CreateTableReq table) {
    }

    public record TableGet(@NotBlank @Size(max = 32) String tableNo) {
    }

    public record TableUpdate(
            @NotBlank @Size(max = 32) String tableNo, @JsonUnwrapped @Valid @NotNull SaveTableReq table) {
    }

    public record TableSetStatus(
            @NotBlank @Size(max = 32) String tableNo, @JsonUnwrapped @Valid @NotNull SetStatusTableReq change) {
    }

    public record TableArchive(
            @NotBlank @Size(max = 32) String tableNo, @JsonUnwrapped @Valid @NotNull ArchiveTableReq change) {
    }

    /** 占用历史：tableNo 不传是门店全部桌；from、to 取时间有重叠的 */
    public record OccupancyList(@Size(max = 32) String tableNo, Instant from, Instant to,
            @Min(1) Integer page, @Min(1) @Max(100) Integer size) {
    }

    /** 整桌操作记录：checkNo（先吃后付）、batchNo（先付桌或外带）必须给且只给一个；includeCart 才带购物车加改删 */
    public record RecordList(@Size(max = 64) String checkNo, @Size(max = 64) String batchNo, Boolean includeCart,
            @Min(1) Integer page, @Min(1) @Max(100) Integer size) {
    }

    /** 店员确认已清台 */
    public record TableClean(
            @NotBlank @Size(max = 32) String tableNo, @NotNull @PositiveOrZero Long version) {
    }

    /** 先付桌换到空桌；两张桌都带读到的版本 */
    public record PrepayTransfer(
            @NotBlank @Size(max = 32) String fromTableNo, @NotNull @PositiveOrZero Long fromVersion,
            @NotBlank @Size(max = 32) String toTableNo, @NotNull @PositiveOrZero Long toVersion,
            @NotBlank @Size(max = 255) String reason) {
    }

    public record TableShare(
            @NotBlank @Size(max = 32) String tableNo, @JsonUnwrapped @Valid @NotNull OpenSharedCheckReq check) {
    }

    public record OperationGet(@NotBlank @Size(max = 32) String operationNo) {
    }
}
