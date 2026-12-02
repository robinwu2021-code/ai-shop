package ai.neargo.shop.spi.store;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.regex.Pattern;

/**
 * 快照翻页游标与增量水位（syncToken）。
 *
 * <p>游标 = {@code v1|scanStart|lastChangedAt|lastKey}；syncToken = {@code v1|watermark}；都是 Base64URL。
 * {@code scanStart} 第一页定下、随游标传递，最后一页作为 syncToken 交回 —— 翻页期间被改的行下次增量一定出现。
 * 坏格式一律 {@code BAD_REQUEST}，端上据此从头重拉。
 */
public final class SnapshotCursor {
    private static final String V = "v1";
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    /** 解开的游标：同一轮翻页的起点、水位与上一页最后一行。 */
    public record Position(LocalDateTime scanStart, LocalDateTime since, LocalDateTime lastChangedAt, String lastKey) {}

    private SnapshotCursor() {}

    public static String cursor(LocalDateTime scanStart, LocalDateTime since, LocalDateTime lastChangedAt, String lastKey) {
        return encode(String.join("|", V, scanStart.toString(), since == null ? "" : since.toString(),
                lastChangedAt.toString(), lastKey));
    }

    public static String syncToken(LocalDateTime watermark) {
        return encode(V + "|" + watermark);
    }

    public static Position decodeCursor(String cursor) {
        String[] p = decode(cursor).split("\\|", -1);
        if (p.length != 5 || !V.equals(p[0]) || !KEY.matcher(p[4]).matches()) throw bad();
        return new Position(time(p[1]), p[2].isEmpty() ? null : time(p[2]), time(p[3]), p[4]);
    }

    public static LocalDateTime decodeSince(String token) {
        String[] p = decode(token).split("\\|", -1);
        if (p.length != 2 || !V.equals(p[0])) throw bad();
        return time(p[1]);
    }

    private static String encode(String raw) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private static String decode(String token) {
        if (token == null || token.isBlank() || token.length() > 256) throw bad();
        try {
            return new String(Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw bad();
        }
    }

    private static LocalDateTime time(String s) {
        try {
            return LocalDateTime.parse(s);
        } catch (DateTimeParseException e) {
            throw bad();
        }
    }

    private static BizException bad() {
        return BizException.of(ErrorCode.BAD_REQUEST);
    }
}
