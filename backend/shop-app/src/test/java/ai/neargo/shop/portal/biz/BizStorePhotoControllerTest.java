package ai.neargo.shop.portal.biz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.Realm;
import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.paysync.StoreSyncProperties;
import ai.neargo.shop.payclient.PayStoreOnboardingApi;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** 台湾 P0 S7b（契约 K3）：照片归所选门店；只收 jpeg/png ≤5MB 且读后清零；预览走同源代理。 */
class BizStorePhotoControllerTest {
  static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 1, 2, 3, 4};
  static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0};
  final PayStoreOnboardingApi pay = mock(PayStoreOnboardingApi.class);
  final StoreSyncProperties properties = mock(StoreSyncProperties.class);
  final BizStorePhotoController controller = new BizStorePhotoController(pay, properties);

  @BeforeEach
  void selectedStore() {
    var user = new LoginUser(Realm.MERCHANT, SubjectKind.USR, "U1", "o", List.of(), List.of(), null, null);
    SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    BizContext.set(new BizContext("E1", Set.of(), Set.of()).withStore("S1"));
    when(properties.sourceScope()).thenReturn("SCOPE");
  }

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
    BizContext.clear();
  }

  @Test
  void uploadForwardsTheSelectedStoreRewritesPreviewAndWipesTheBuffer() throws Exception {
    var file = ArgumentCaptor.forClass(Resource.class);
    when(pay.uploadStorePhoto(eq("SCOPE"), eq("U1"), eq("S1"), eq("R1"), eq("STORE_FRONT"), file.capture()))
        .thenReturn(Map.of("photoNo", "SP1", "purpose", "STORE_FRONT", "storeNo", "S1",
            "previewUrl", "http://near-pay.internal/x"));
    var data = controller.upload("S1", null, "STORE_FRONT", "R1",
        new MockMultipartFile("file", "a.jpg", "image/jpeg", JPEG.clone()));
    assertThat(data).containsEntry("photoNo", "SP1").containsEntry("storeNo", "S1")
        .containsEntry("previewUrl", "/biz/store/photo/preview?photoNo=SP1");
    byte[] sent = file.getValue().getContentAsByteArray();
    assertThat(sent).containsOnly((byte) 0); // 转发后整块清零
    assertThat(file.getValue().getFilename()).isEqualTo("store_front.jpg");
  }

  @Test
  void onlyTheSelectedStoreAndRealSmallImages() {
    assertThatThrownBy(() -> controller.upload("S1", "S2", "STORE_FRONT", "R1",
            new MockMultipartFile("file", "a.jpg", "image/jpeg", JPEG)))
        .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    assertThatThrownBy(() -> controller.upload("S2", null, "STORE_FRONT", "R1",
            new MockMultipartFile("file", "a.jpg", "image/jpeg", JPEG)))
        .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    assertThatThrownBy(() -> controller.upload("S1", null, "STORE_FRONT", "R1",
            new MockMultipartFile("file", "a.pdf", "image/jpeg", "%PDF-1.7".getBytes())))
        .isInstanceOfSatisfying(BizDetailedException.class, e -> assertThat(e.details()).containsEntry("reason", "TYPE"));
    assertThatThrownBy(() -> controller.upload("S1", null, "STORE_FRONT", "R1",
            new MockMultipartFile("file", "big.jpg", "image/jpeg", new byte[(int) BizStorePhotoController.MAX_BYTES + 1])))
        .isInstanceOfSatisfying(BizDetailedException.class, e -> assertThat(e.details()).containsEntry("reason", "SIZE"));
    verifyNoInteractions(pay);
  }

  @Test
  void listAndPreviewGoThroughTheSameStoreCheck() {
    when(pay.storePhotos("SCOPE", "S1")).thenReturn(Map.of("photos", List.of(
        Map.of("photoNo", "SP2", "purpose", "STORE_INSIDE", "uploadedAt", 1L))));
    var list = controller.photos("S1", null);
    assertThat(list).containsEntry("storeNo", "S1");
    assertThat((List<?>) list.get("photos")).singleElement()
        .satisfies(p -> assertThat(((Map<?, ?>) p).get("previewUrl")).isEqualTo("/biz/store/photo/preview?photoNo=SP2"));

    when(pay.storePhoto("SCOPE", "S1", "SP2")).thenReturn(ResponseEntity.ok(PNG));
    var preview = controller.preview("S1", null, "SP2");
    assertThat(preview.getHeaders().getContentType()).isEqualTo(MediaType.IMAGE_PNG);
    assertThat(preview.getHeaders().getCacheControl()).isEqualTo("no-store");
    assertThat(preview.getBody()).isEqualTo(PNG);

    when(pay.storePhoto("SCOPE", "S1", "GONE")).thenReturn(ResponseEntity.noContent().build());
    assertThatThrownBy(() -> controller.preview("S1", null, "GONE"))
        .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    assertThatThrownBy(() -> controller.preview("S1", "S9", "SP2"))
        .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
  }
}
