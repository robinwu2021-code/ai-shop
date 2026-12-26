package ai.neargo.shop.portal.biz;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Phones;
import ai.neargo.shop.merchant.paysync.StoreSnapshotReader;
import ai.neargo.shop.merchant.paysync.StoreSyncProperties;
import ai.neargo.shop.merchant.service.EntityRegistrationProjection;
import ai.neargo.shop.merchant.service.MerchantEntityService;
import ai.neargo.shop.payclient.EntityProfileRemoteCalls;
import ai.neargo.shop.payclient.PayEntityProfileApi;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.io.IOException;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import jakarta.validation.groups.Default;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/** Account-owned entity facade. Store selection cannot redirect a material write. */
@Profile("api")
@RestController
@Validated
@ConditionalOnProperty(name = "shop.pay.entity-profiles.enabled", havingValue = "true")
@PreAuthorize("@perm.merchantAccount()")
public class BizEntityProfileController {
  private final MerchantEntityService entities;
  private final PayEntityProfileApi pay;
  private final StoreSyncProperties properties;
  private final EntityRegistrationProjection registration;
  private final StoreSnapshotReader stores;

  public BizEntityProfileController(
      MerchantEntityService entities,
      PayEntityProfileApi pay,
      StoreSyncProperties properties,
      EntityRegistrationProjection registration,
      StoreSnapshotReader stores) {
    this.entities = entities;
    this.pay = pay;
    this.properties = properties;
    this.registration = registration;
    this.stores = stores;
  }

  /** 新路径（09-API设计 §0.6）的主体号在请求体里：只在这一组校验里必填，旧路径从路径取。 */
  public interface EntityInBody {}

  public record Command(
      @NotBlank(groups = EntityInBody.class) @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String entityNo,
      @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String requestNo,
      @Min(0) long expectedVersion,
      @NotBlank @Size(max = 32) String schemaVersion,
      @Size(max = 120)
          Map<@NotBlank @Size(max = 64) String, @NotNull @Size(max = 512) String> fields,
      @Size(max = 30)
          Map<@NotBlank @Size(max = 64) String, @NotBlank @Size(max = 128) String> documents,
      // 台湾 P0 S6a：渠道码不再写死三个，由 near-pay 按渠道目录校验；这里只限形状与个数（near-pay 一次 ≤3，A3 对齐）
      @Size(max = 3) List<@NotBlank @Pattern(regexp = "[A-Z0-9_]{1,32}") String> channels,
      @Size(max = 64) String consentVersion,
      Boolean confirmed,
      @Size(max = 3)
          Map<
                  @NotBlank @Pattern(regexp = "[A-Z0-9_]{1,32}") String,
                  @NotNull @Size(max = 20)
                  Map<@NotBlank @Size(max = 64) String, @NotNull @Size(max = 512) String>>
              channelMaterials,
      // 台湾 P0 S7b（契约 K3）：本次申请为哪家店（首店）与该店照片 purpose → photoNo；送审时由 near-pay 冻结
      @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String storeNo,
      @Size(max = 8)
          Map<
                  @NotBlank @Pattern(regexp = "STORE_FRONT|STORE_INSIDE|STORE_SIGN") String,
                  @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String>
              storePhotos) {
    @Override
    public String toString() {
      return "EntityProfileCommand[REDACTED]";
    }
  }

  private String owner(String entity) {
    var user = BizAuthController.personalUser();
    entities.detail(user.userNo(), entity);
    return user.userNo();
  }

  private Map<String, Object> command(String entity, Command c) {
    String actor = owner(entity);
    var body = new LinkedHashMap<String, Object>();
    body.put("sourceScope", properties.sourceScope());
    body.put("actorRef", actor);
    body.put("requestNo", c.requestNo);
    body.put("expectedVersion", c.expectedVersion);
    body.put("schemaVersion", c.schemaVersion);
    if (c.fields != null) body.put("fields", c.fields);
    if (c.documents != null) body.put("documents", c.documents);
    if (c.channels != null) body.put("channels", c.channels);
    if (c.consentVersion != null) body.put("consentVersion", c.consentVersion);
    if (c.channelMaterials != null) body.put("channelMaterials", c.channelMaterials);
    if (c.storePhotos != null && !c.storePhotos.isEmpty() && c.storeNo == null) throw storeRequired();
    if (c.storeNo != null) {
      // 照片归门店（R2）：只能带这个主体名下的店，别人的店与照片冻不进自己的申请
      boolean own =
          stores.storesOfEntity(entity).stream().anyMatch(st -> c.storeNo.equals(st.storeNo()));
      if (!own) throw BizException.of(ErrorCode.FORBIDDEN);
      body.put("storeNo", c.storeNo);
      if (c.storePhotos != null) body.put("storePhotos", c.storePhotos);
    }
    body.put("confirmed", Boolean.TRUE.equals(c.confirmed));
    return body;
  }

  /** The entity contact (V46): saved outside material revisions, in any review state. */
  public record ContactCommand(
      @NotBlank(groups = EntityInBody.class) @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String entityNo,
      @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String requestNo,
      @Min(0) long expectedContactVersion,
      @NotBlank @Size(max = 32) String schemaVersion,
      @NotBlank @Pattern(regexp = "ACCOUNT|REPRESENTATIVE|OTHER") String contactSource,
      @Size(max = 64) String contactName,
      @Pattern(regexp = Phones.TW_LOCAL_MOBILE) String contactMobile,
      @Email @Size(max = 128) String contactEmail,
      @Email @Size(max = 128) String disputeEmail,
      Boolean contactSameAddress,
      @Size(max = 16) String contactCity,
      @Size(max = 16) String contactArea,
      @Size(max = 128) String contactAddress) {
    @Override
    public String toString() {
      return "EntityContactCommand[REDACTED]";
    }
  }

  /** A Taiwan mobile in local form: {@code +886 912-345-678} → {@code 0912345678}; else null. */
  public static String localMobile(String phone) {
    if (phone == null) return null;
    String digits = phone.replaceAll("[\\s-]", "");
    if (digits.matches(Phones.TW_LOCAL_MOBILE)) return digits;
    var intl = java.util.regex.Pattern.compile("^(?:\\+|00)886(9[0-9]{8})$").matcher(digits);
    return intl.matches() ? "0" + intl.group(1) : null;
  }

  /** 主体号在请求体 {@code entityNo}（09-API设计 §0.6）。 */
  @PostMapping("/biz/entity/contact")
  public Map<String, Object> contact(
      @RequestBody @Validated({Default.class, EntityInBody.class}) ContactCommand c) {
    return contacted(c.entityNo(), c);
  }

  /**
   * 旧路径，pocket/ai-shop-bapp 切换后删除（10-pocket接口对照表）。
   * @deprecated 用 {@code POST /biz/entity/contact}
   */
  @Deprecated
  @PostMapping("/biz/entities/{entity}/contact")
  public Map<String, Object> legacyContact(
      @PathVariable @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String entity,
      @RequestBody @Valid ContactCommand c) {
    return contacted(entity, c);
  }

  private Map<String, Object> contacted(String entity, ContactCommand c) {
    var user = BizAuthController.personalUser();
    var account = entities.ownerContact(user.userNo(), entity);
    String name = c.contactName, mobile = c.contactMobile;
    // 「账号本人」: the account is the source of truth, not the client.
    if ("ACCOUNT".equals(c.contactSource)) {
      if (account.name() != null && !account.name().isBlank()) name = account.name();
      String local = localMobile(account.phone());
      if (local != null) mobile = local;
    }
    var body = new LinkedHashMap<String, Object>();
    body.put("sourceScope", properties.sourceScope());
    body.put("actorRef", user.userNo());
    body.put("requestNo", c.requestNo);
    body.put("expectedContactVersion", c.expectedContactVersion);
    body.put("schemaVersion", c.schemaVersion);
    body.put("contactSource", c.contactSource);
    if (name != null) body.put("contactName", name);
    if (mobile != null) body.put("contactMobile", mobile);
    if (c.contactEmail != null) body.put("contactEmail", c.contactEmail);
    if (c.disputeEmail != null) body.put("disputeEmail", c.disputeEmail);
    body.put("contactSameAddress", !Boolean.FALSE.equals(c.contactSameAddress));
    if (c.contactCity != null) body.put("contactCity", c.contactCity);
    if (c.contactArea != null) body.put("contactArea", c.contactArea);
    if (c.contactAddress != null) body.put("contactAddress", c.contactAddress);
    return EntityProfileRemoteCalls.call(() -> pay.contact(entity, body));
  }

  /** 主体号在请求体 {@code entityNo}（09-API设计 §0.6）。 */
  @PostMapping("/biz/entity/revision-discards")
  public Map<String, Object> discardRevision(
      @RequestBody @Validated({Default.class, EntityInBody.class}) Command c) {
    String entity = c.entityNo();
    return EntityProfileRemoteCalls.call(() -> pay.discardRevision(entity, command(entity, c)));
  }

  /**
   * 旧路径，pocket/ai-shop-bapp 切换后删除（10-pocket接口对照表）。
   * @deprecated 用 {@code POST /biz/entity/revision-discards}
   */
  @Deprecated
  @PostMapping("/biz/entities/{entity}/revision-discards")
  public Map<String, Object> legacyDiscardRevision(
      @PathVariable @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String entity,
      @RequestBody @Valid Command c) {
    return EntityProfileRemoteCalls.call(() -> pay.discardRevision(entity, command(entity, c)));
  }

  /**
   * Owner-only thumbnail; {@code file} is the file id (the reference's 32 hex characters). A
   * {@link org.springframework.core.io.Resource} body is not wrapped in the API envelope.
   */
  @GetMapping("/biz/entity/file/preview")
  public ResponseEntity<org.springframework.core.io.Resource> preview(
      @RequestParam @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String entityNo,
      @RequestParam @Pattern(regexp = "[a-f0-9]{32}") String file) {
    return previewed(entityNo, file);
  }

  /**
   * 旧路径，pocket/ai-shop-bapp 切换后删除（10-pocket接口对照表）。
   * @deprecated 用 {@code GET /biz/entity/file/preview}
   */
  @Deprecated
  @GetMapping("/biz/entities/{entity}/files/{file}/preview")
  public ResponseEntity<org.springframework.core.io.Resource> legacyPreview(
      @PathVariable @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String entity,
      @PathVariable @Pattern(regexp = "[a-f0-9]{32}") String file) {
    return previewed(entity, file);
  }

  private ResponseEntity<org.springframework.core.io.Resource> previewed(String entity, String file) {
    String actor = owner(entity);
    var served =
        EntityProfileRemoteCalls.call(
            () -> pay.preview(entity, file, properties.sourceScope(), actor));
    byte[] bytes = served == null ? null : served.getBody();
    if (bytes == null || bytes.length == 0) return ResponseEntity.noContent().build();
    return ResponseEntity.ok()
        .contentType(MediaType.IMAGE_JPEG)
        .header("Content-Disposition", "inline")
        .header("X-Content-Type-Options", "nosniff")
        .body(new ByteArrayResource(bytes));
  }

  /** 主体号走查询串（09-API设计 §0.6）。 */
  @GetMapping("/biz/entity/profile-template")
  public Map<String, Object> template(
      @RequestParam @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String entityNo) {
    return templated(entityNo);
  }

  /**
   * 旧路径，pocket/ai-shop-bapp 切换后删除（10-pocket接口对照表）。
   * @deprecated 用 {@code GET /biz/entity/profile-template}
   */
  @Deprecated
  @GetMapping("/biz/entities/{entity}/profile-template")
  public Map<String, Object> legacyTemplate(
      @PathVariable @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String entity) {
    return templated(entity);
  }

  private Map<String, Object> templated(String entity) {
    owner(entity);
    return EntityProfileRemoteCalls.call(() -> pay.template(entity, properties.sourceScope()));
  }

  /** 主体号走查询串（09-API设计 §0.6）。 */
  @GetMapping("/biz/entity/profile-draft")
  public Map<String, Object> read(
      @RequestParam @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String entityNo) {
    return draft(entityNo);
  }

  /**
   * 旧路径，pocket/ai-shop-bapp 切换后删除（10-pocket接口对照表）。
   * @deprecated 用 {@code GET /biz/entity/profile-draft}
   */
  @Deprecated
  @GetMapping("/biz/entities/{entity}/profile-draft")
  public Map<String, Object> legacyRead(
      @PathVariable @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String entity) {
    return draft(entity);
  }

  private Map<String, Object> draft(String entity) {
    var user = BizAuthController.personalUser();
    var identity = entities.detail(user.userNo(), entity).entity();
    var result =
        new LinkedHashMap<String, Object>(
            EntityProfileRemoteCalls.call(() -> pay.read(entity, properties.sourceScope())));
    var fields = new LinkedHashMap<String, Object>();
    if (result.get("fields") instanceof Map<?, ?> saved)
      saved.forEach((k, v) -> fields.put((String) k, v));
    fields.putIfAbsent("name", identity.name());
    if (identity.legalForm() != null) fields.putIfAbsent("legalForm", identity.legalForm());
    result.put("fields", fields);
    return result;
  }

  /** 主体号在请求体 {@code entityNo}（09-API设计 §0.6）。 */
  @PostMapping("/biz/entity/profile-draft")
  public Map<String, Object> save(
      @RequestBody @Validated({Default.class, EntityInBody.class}) Command c) {
    String entity = c.entityNo();
    return EntityProfileRemoteCalls.call(() -> pay.save(entity, command(entity, c)));
  }

  /**
   * 旧路径，pocket/ai-shop-bapp 切换后删除（10-pocket接口对照表）。
   * @deprecated 用 {@code POST /biz/entity/profile-draft}
   */
  @Deprecated
  @PostMapping("/biz/entities/{entity}/profile-draft")
  public Map<String, Object> legacySave(
      @PathVariable @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String entity,
      @RequestBody @Valid Command c) {
    return EntityProfileRemoteCalls.call(() -> pay.save(entity, command(entity, c)));
  }

  /** 主体号在请求体 {@code entityNo}（09-API设计 §0.6）。 */
  @PostMapping("/biz/entity/review-submissions")
  public Map<String, Object> submit(
      @RequestBody @Validated({Default.class, EntityInBody.class}) Command c) {
    return submitted(c.entityNo(), c);
  }

  /**
   * 旧路径，pocket/ai-shop-bapp 切换后删除（10-pocket接口对照表）。
   * @deprecated 用 {@code POST /biz/entity/review-submissions}
   */
  @Deprecated
  @PostMapping("/biz/entities/{entity}/review-submissions")
  public Map<String, Object> legacySubmit(
      @PathVariable @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String entity,
      @RequestBody @Valid Command c) {
    return submitted(entity, c);
  }

  /**
   * near-pay 送审与追加渠道都要冻结门店（A3：{@code review-submissions}、{@code channel-requests} 必填 storeNo），
   * 在这里先拦并点名字段，免得 App 只拿到一个不带字段的 10400。
   */
  private static Command requireStore(Command c) {
    if (c.storeNo == null) throw storeRequired();
    return c;
  }

  private static BizDetailedException storeRequired() {
    return new BizDetailedException(ErrorCode.BAD_REQUEST, Map.of("field", "storeNo", "reason", "REQUIRED"));
  }

  private Map<String, Object> submitted(String entity, Command c) {
    var body = command(entity, requireStore(c));
    registration.observe(
        BizAuthController.personalUser().tenantNo(),
        entity,
        (String) body.get("actorRef"),
        c.requestNo());
    return EntityProfileRemoteCalls.call(() -> pay.submit(entity, body));
  }

  /** 主体号与请求号走查询串（09-API设计 §0.6）。 */
  @GetMapping("/biz/entity/command")
  public Map<String, Object> result(
      @RequestParam @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String entityNo,
      @RequestParam @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String requestNo) {
    return EntityProfileRemoteCalls.call(
        () -> pay.result(entityNo, requestNo, properties.sourceScope(), owner(entityNo)));
  }

  /**
   * 旧路径，pocket/ai-shop-bapp 切换后删除（10-pocket接口对照表）。
   * @deprecated 用 {@code GET /biz/entity/command}
   */
  @Deprecated
  @GetMapping("/biz/entities/{entity}/commands/{request}")
  public Map<String, Object> legacyResult(
      @PathVariable @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String entity,
      @PathVariable @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String request) {
    return EntityProfileRemoteCalls.call(
        () -> pay.result(entity, request, properties.sourceScope(), owner(entity)));
  }

  /** 主体号作 multipart 表单字段 {@code entityNo}（09-API设计 §0.6）。 */
  @PostMapping(value = "/biz/entity/files", consumes = "multipart/form-data")
  public Map<String, Object> upload(
      @RequestParam @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String entityNo,
      @RequestParam @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String requestNo,
      @RequestParam @NotBlank @Size(max = 64) String purpose,
      @RequestPart("file") MultipartFile file)
      throws IOException {
    return uploaded(entityNo, requestNo, purpose, file);
  }

  /**
   * 旧路径，pocket/ai-shop-bapp 切换后删除（10-pocket接口对照表）。
   * @deprecated 用 {@code POST /biz/entity/files}
   */
  @Deprecated
  @PostMapping(value = "/biz/entities/{entity}/files", consumes = "multipart/form-data")
  public Map<String, Object> legacyUpload(
      @PathVariable @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String entity,
      @RequestParam @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String requestNo,
      @RequestParam @NotBlank @Size(max = 64) String purpose,
      @RequestPart("file") MultipartFile file)
      throws IOException {
    return uploaded(entity, requestNo, purpose, file);
  }

  private Map<String, Object> uploaded(String entity, String requestNo, String purpose, MultipartFile file)
      throws IOException {
    String actor = owner(entity);
    if (file.getSize() > 5242880) throw BizException.of(ErrorCode.BAD_REQUEST);
    byte[] bytes = file.getBytes();
    var resource =
        new ByteArrayResource(bytes) {
          @Override
          public String getFilename() {
            return file.getOriginalFilename();
          }
        };
    try {
      return EntityProfileRemoteCalls.call(
          () -> pay.upload(entity, properties.sourceScope(), actor, requestNo, purpose, resource));
    } finally {
      Arrays.fill(bytes, (byte) 0);
    }
  }

  /** 主体号在请求体 {@code entityNo}（09-API设计 §0.6）。 */
  @PostMapping("/biz/entity/revisions")
  public Map<String, Object> revise(
      @RequestBody @Validated({Default.class, EntityInBody.class}) Command c) {
    String entity = c.entityNo();
    return EntityProfileRemoteCalls.call(() -> pay.revise(entity, command(entity, c)));
  }

  /**
   * 旧路径，pocket/ai-shop-bapp 切换后删除（10-pocket接口对照表）。
   * @deprecated 用 {@code POST /biz/entity/revisions}
   */
  @Deprecated
  @PostMapping("/biz/entities/{entity}/revisions")
  public Map<String, Object> legacyRevise(
      @PathVariable @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String entity,
      @RequestBody @Valid Command c) {
    return EntityProfileRemoteCalls.call(() -> pay.revise(entity, command(entity, c)));
  }

  /** 主体号在请求体 {@code entityNo}（09-API设计 §0.6）。 */
  @PostMapping("/biz/entity/channel-requests")
  public Map<String, Object> addChannels(
      @RequestBody @Validated({Default.class, EntityInBody.class}) Command c) {
    String entity = c.entityNo();
    return EntityProfileRemoteCalls.call(() -> pay.addChannels(entity, command(entity, requireStore(c))));
  }

  /**
   * 旧路径，pocket/ai-shop-bapp 切换后删除（10-pocket接口对照表）。
   * @deprecated 用 {@code POST /biz/entity/channel-requests}
   */
  @Deprecated
  @PostMapping("/biz/entities/{entity}/channel-requests")
  public Map<String, Object> legacyAddChannels(
      @PathVariable @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String entity,
      @RequestBody @Valid Command c) {
    return EntityProfileRemoteCalls.call(() -> pay.addChannels(entity, command(entity, requireStore(c))));
  }

  @ModelAttribute
  public void privateResponse(HttpServletResponse response) {
    response.setHeader("Cache-Control", "no-store");
  }
}
