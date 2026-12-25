package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;

/** 那天改回照平常营业；{@code version} 传查到的版本。 */
public record RemoveCalendarReq(@NotNull LocalDate localDate, @NotNull @Min(1) Long version) {
    /** Identity and unsupported settings cannot be supplied through this public request. */
    @JsonAnySetter
    public void rejectUnknown(String name, Object value) {
        throw new IllegalArgumentException("Unknown calendar field");
    }
}
