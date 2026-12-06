package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.paysync.StoreSyncProperties;
import ai.neargo.shop.payclient.EntityProfileRemoteCalls;
import ai.neargo.shop.payclient.PayStoreOnboardingApi;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 门店照片（台湾 P0 S7b，契约 K3，评审 R2：照片归门店不归主体）。字节存 near-pay {@code mer_material}
 * （{@code owner_type=STORE_PHOTO}），ai-shop 不另建文件表，这里只做属主校验与转发。
 *
 * <p>门店号不传 = 所选门店；传了必须就是所选门店（{@code X-Store-No}，与换主体同一规则）。上传只收 jpeg / png、
 * ≤5MB，整读后清零（同 {@code BizEntityProfileController} 的证件上传）。{@code previewUrl} 一律改写成本服务的
 * 同源代理路径，App 拿不到 near-pay 地址；预览先核门店再取字节，{@code no-store}。
 */
@Profile("api")
@RestController
@Validated
@ConditionalOnProperty(name = "shop.pay.entity-profiles.enabled", havingValue = "true")
public class BizStorePhotoController {
  static final long MAX_BYTES = 5L * 1024 * 1024;
  static final String PURPOSES = "STORE_FRONT|STORE_INSIDE|STORE_SIGN";
  static final String NO = "[A-Za-z0-9_-]{1,64}";
  static final String PREVIEW = "/biz/store/photo/preview?photoNo=";

  private final PayStoreOnboardingApi pay;
  private final StoreSyncProperties properties;

  public BizStorePhotoController(PayStoreOnboardingApi pay, StoreSyncProperties properties) {
    this.pay = pay;
    this.properties = properties;
  }

  @PostMapping(value = "/biz/store/photos", consumes = "multipart/form-data")
  @PreAuthorize("@perm.canBiz('biz:store:admin')")
  public Map<String, Object> upload(
      @RequestHeader("X-Store-No") @NotBlank String selected,
      @RequestParam(required = false) @Pattern(regexp = NO) String storeNo,
      @RequestParam @NotBlank @Pattern(regexp = PURPOSES) String purpose,
      @RequestParam @NotBlank @Pattern(regexp = NO) String requestNo,
      @RequestPart("file") MultipartFile file)
      throws IOException {
    String store = store(storeNo, selected);
    String actor = BizAuthController.personalUser().userNo();
    if (file.isEmpty() || file.getSize() > MAX_BYTES) throw invalid("file", "SIZE");
    byte[] bytes = file.getBytes();
    try {
      if (bytes.length > MAX_BYTES || !image(bytes)) throw invalid("file", "TYPE");
      var resource =
          new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
              return purpose.toLowerCase() + (png(bytes) ? ".png" : ".jpg");
            }
          };
      var result =
          EntityProfileRemoteCalls.call(
              () ->
                  pay.uploadStorePhoto(
                      properties.sourceScope(), actor, store, requestNo, purpose, resource));
      return proxied(result, store);
    } finally {
      Arrays.fill(bytes, (byte) 0);
    }
  }

  @GetMapping("/biz/store/photos")
  @PreAuthorize("@perm.canBiz('biz:store:admin')")
  public Map<String, Object> photos(
      @RequestHeader("X-Store-No") @NotBlank String selected,
      @RequestParam(required = false) @Pattern(regexp = NO) String storeNo) {
    String store = store(storeNo, selected);
    var result = EntityProfileRemoteCalls.call(() -> pay.storePhotos(properties.sourceScope(), store));
    var out = new LinkedHashMap<String, Object>();
    out.put("storeNo", store);
    var photos = new ArrayList<Object>();
    if (result != null && result.get("photos") instanceof List<?> list)
      for (Object p : list) if (p instanceof Map<?, ?> m) photos.add(proxied(m, store));
    out.put("photos", photos);
    return out;
  }

  @GetMapping("/biz/store/photo/preview")
  @PreAuthorize("@perm.canBiz('biz:store:admin')")
  public ResponseEntity<byte[]> preview(
      @RequestHeader("X-Store-No") @NotBlank String selected,
      @RequestParam(required = false) @Pattern(regexp = NO) String storeNo,
      @RequestParam @NotBlank @Pattern(regexp = NO) String photoNo) {
    String store = store(storeNo, selected);
    var remote =
        EntityProfileRemoteCalls.call(() -> pay.storePhoto(properties.sourceScope(), store, photoNo));
    byte[] body = remote == null ? null : remote.getBody();
    if (body == null || body.length == 0) throw BizException.of(ErrorCode.NOT_FOUND);
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .contentType(png(body) ? MediaType.IMAGE_PNG : MediaType.IMAGE_JPEG)
        .body(body);
  }

  /** 门店号不传 = 所选门店；传了必须就是所选门店，且所选门店是过滤器核过的、这个人能进的店。 */
  private static String store(String storeNo, String selected) {
    String store = storeNo == null ? selected : storeNo;
    if (!store.equals(selected) || !store.equals(BizContext.requireStoreNo()))
      throw BizException.of(ErrorCode.FORBIDDEN);
    return store;
  }

  /** near-pay 的照片视图，预览地址换成本服务同源代理；门店号以校验过的为准。 */
  private static Map<String, Object> proxied(Map<?, ?> photo, String store) {
    if (photo == null) throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
    var out = new LinkedHashMap<String, Object>();
    photo.forEach((k, v) -> out.put(String.valueOf(k), v));
    out.put("storeNo", store);
    if (out.get("photoNo") instanceof String no && no.matches(NO))
      out.put("previewUrl", PREVIEW + no);
    else out.remove("previewUrl");
    return out;
  }

  static boolean image(byte[] b) {
    return png(b) || b.length > 3 && (b[0] & 0xff) == 0xFF && (b[1] & 0xff) == 0xD8 && (b[2] & 0xff) == 0xFF;
  }

  static boolean png(byte[] b) {
    return b.length > 8
        && (b[0] & 0xff) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G'
        && b[4] == 0x0D && b[5] == 0x0A && b[6] == 0x1A && b[7] == 0x0A;
  }

  private static BizDetailedException invalid(String field, String reason) {
    return new BizDetailedException(ErrorCode.BAD_REQUEST, Map.of("field", field, "reason", reason));
  }

  @ModelAttribute
  public void privateResponse(HttpServletResponse response) {
    response.setHeader("Cache-Control", "no-store");
  }
}
