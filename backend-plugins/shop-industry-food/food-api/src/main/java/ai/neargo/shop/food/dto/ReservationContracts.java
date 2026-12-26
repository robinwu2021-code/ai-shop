package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

/** Local, exclusive FOOD table appointments; callers cannot assert buyer, external hold or payment authority. */
public final class ReservationContracts {
    private ReservationContracts() { }
    /** 电话：至少 3 位数字，市话、分机、国际格式都收；空字符串只在改预订时有意义，表示清掉 */
    private static final String PHONE = "|(?=(?:[^0-9]*[0-9]){3})[0-9 +()#-]{3,32}";
    /**
     * @param contactRef   预订人姓名
     * @param contactPhone 可空。改预订时不带表示不动；空的不进请求摘要，不带这一项的旧请求换包前后算出来一样
     * @param note         预订备注，可空；不带、清掉都同电话
     */
    public record CreateReq(@NotNull @Min(1) Integer partySize, @NotNull Instant startAt,
            @NotNull Instant endAt, @NotBlank @Size(max=64) String contactRef,
            @NotNull @Size(min=1,max=100) List<@Valid TableVersionReq> tables,
            @JsonInclude(JsonInclude.Include.NON_NULL) @Pattern(regexp=PHONE) String contactPhone,
            @JsonInclude(JsonInclude.Include.NON_NULL) @Size(max=200) String note) {
        public CreateReq { tables=tables==null?null:List.copyOf(tables); }
        public CreateReq(Integer partySize,Instant startAt,Instant endAt,String contactRef,List<TableVersionReq> tables) {
            this(partySize,startAt,endAt,contactRef,tables,null,null);
        }
        @JsonAnySetter public void rejectUnknown(String name,Object value) {
            throw new IllegalArgumentException("Unknown reservation parameter");
        }
    }
    public record ChangeReq(@NotNull @Min(0) Long version, @NotNull @Valid CreateReq appointment,
            @NotBlank @Size(max=255) String reason) {
        @JsonAnySetter public void rejectUnknown(String name,Object value) {
            throw new IllegalArgumentException("Unknown reservation parameter");
        }
    }
    public record TransitionReq(@NotNull @Min(0) Long version,@NotBlank @Size(max=255) String reason) {
        @JsonAnySetter public void rejectUnknown(String name,Object value) {
            throw new IllegalArgumentException("Unknown reservation parameter");
        }
    }
    public record ArriveReq(@NotNull @Min(0) Long version,
            @NotNull @Size(min=1,max=100) List<@Valid TableVersionReq> tables) {
        public ArriveReq { tables=tables==null?null:List.copyOf(tables); }
        @JsonAnySetter public void rejectUnknown(String name,Object value) {
            throw new IllegalArgumentException("Unknown reservation parameter");
        }
    }
    public record DetailVO(ReservationVO reservation,List<String> tableNos) {
        public DetailVO { tableNos=List.copyOf(tableNos); }
    }
}
