package ai.neargo.shop.portal.common;

import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.auth.TokenStores;
import ai.neargo.shop.channel.media.api.BizUploadController;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.media.MediaStore;
import ai.neargo.shop.media.MediaUploadService;
import ai.neargo.shop.portal.mp.MpAvatarController;
import ai.neargo.shop.portal.mp.MpUploadController;
import ai.neargo.shop.spi.user.MerchantOperatorAccessPort;
import ai.neargo.shop.user.service.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 三个直传入口的收图口径：大小上限各自不同，格式、错误码、key 规则固定。 */
class ImageUploadEntriesTest {

    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    private static final byte[] GIF = "GIF89a".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] WEBP = "RIFF0000WEBP".getBytes(StandardCharsets.US_ASCII);

    private final MediaStore store = mock(MediaStore.class);
    private final MediaUploadService uploads = mock(MediaUploadService.class);

    enum Entry {
        AVATAR(2 * 1024 * 1024, "_USER/U1/avatar/\\d{6}/[0-9a-f]{32}\\."),
        EVIDENCE(5 * 1024 * 1024, "_USER/U1/evidence/review/\\d{6}/[0-9a-f]{32}\\."),
        GOODS(5 * 1024 * 1024, "E1/S1/goods/\\d{6}/[0-9a-f]{32}\\.");

        final int maxBytes;
        final String keyPrefix;

        Entry(int maxBytes, String keyPrefix) {
            this.maxBytes = maxBytes;
            this.keyPrefix = keyPrefix;
        }
    }

    @BeforeEach
    void signedIn() {
        var user = new LoginUser(Realm.MERCHANT, SubjectKind.USR, "U1", "o", List.of(), List.of(), null, null);
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
        BizContext.set(new BizContext("E1", Set.of(), Set.of()).withStore("S1"));
        when(store.publicUrl(anyString())).thenAnswer(call -> "/uploads/" + call.getArgument(0));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        BizContext.clear();
    }

    @ParameterizedTest
    @EnumSource(Entry.class)
    @DisplayName("五种后缀、刚好到上限都收；后缀不分大小写，按原后缀进 key；存储类型按内容，不用客户端报的")
    void accepted(Entry entry) throws IOException {
        accept(entry, "a.jpg", JPEG, "jpg", 64);
        accept(entry, "a.jpeg", JPEG, "jpeg", 64);
        accept(entry, "照片.最终.PNG", PNG, "png", 64);
        accept(entry, "a.gif", GIF, "gif", 64);
        accept(entry, "a.webp", WEBP, "webp", 64);
        accept(entry, "a.jpg", JPEG, "jpg", entry.maxBytes);
    }

    @ParameterizedTest
    @EnumSource(Entry.class)
    @DisplayName("缺文件、空文件、超大、后缀不认、后缀与内容对不上，一律 BAD_REQUEST 且不落盘")
    void rejected(Entry entry) {
        reject(entry, null);
        reject(entry, file("a.jpg", new byte[0], 0));
        reject(entry, file("a.jpg", JPEG, entry.maxBytes + 1));
        reject(entry, file("a.jpg", JPEG, 11));
        reject(entry, file("a.bmp", "BM".getBytes(StandardCharsets.US_ASCII), 64));
        reject(entry, file("a.svg", "<svg>".getBytes(StandardCharsets.US_ASCII), 64));
        reject(entry, file("noext", JPEG, 64));
        reject(entry, file("a.", JPEG, 64));
        reject(entry, file(null, JPEG, 64));
        reject(entry, file("a.png", JPEG, 64));
        reject(entry, file("a.jpg", PNG, 64));
        reject(entry, file("a.png", "plain text".getBytes(StandardCharsets.US_ASCII), 64));
        verifyNoInteractions(uploads);
    }

    private void accept(Entry entry, String name, byte[] head, String ext, int size) throws IOException {
        clearInvocations(uploads);
        call(entry, file(name, head, size));
        var key = ArgumentCaptor.forClass(String.class);
        verify(uploads).store(key.capture(), any(), eq((long) size),
                eq("image/" + ("jpg".equals(ext) ? "jpeg" : ext)), anyString(), anyString(), anyString(),
                anyString());
        assertThat(key.getValue()).matches(entry.keyPrefix + ext);
    }

    private void reject(Entry entry, MultipartFile file) {
        assertThatThrownBy(() -> call(entry, file)).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
    }

    private void call(Entry entry, MultipartFile file) throws IOException {
        switch (entry) {
            case AVATAR -> new MpAvatarController(store, uploads, mock(UserService.class)).uploadAvatar(file);
            case EVIDENCE -> new MpUploadController(store, uploads).uploadImage(file, "review");
            case GOODS -> new BizUploadController(store, uploads, mock(TokenStores.class),
                    mock(MerchantOperatorAccessPort.class)).upload(file, null);
        }
    }

    private static MockMultipartFile file(String name, byte[] head, int size) {
        return new MockMultipartFile("file", name, "text/html", Arrays.copyOf(head, size));
    }
}
