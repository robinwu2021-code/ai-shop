package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;

/**
 * Typed response; credential contents are deliberately absent from diagnostic strings.
 *
 * <p>{@code url}：印在桌上的完整网址（{@code shop.food.h5.table-url} 加 {@code #桌码}），由商家接口补上；没配置就没有。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TableTokenVO(String token, Instant expiresAt, String url) {
    public TableTokenVO(String token, Instant expiresAt) { this(token, expiresAt, null); }
    public TableTokenVO withUrl(String page) {
        return page == null || page.isBlank() ? this : new TableTokenVO(token, expiresAt, page + "#" + token);
    }
    @Override public String toString() { return "TableTokenVO[REDACTED]"; }
}
