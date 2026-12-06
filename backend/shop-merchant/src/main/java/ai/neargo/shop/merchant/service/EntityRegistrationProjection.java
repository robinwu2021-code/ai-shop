package ai.neargo.shop.merchant.service;

import java.util.List;

/**
 * Version-bound projection of reviewed registration; never creates a store, staff, plan or payment
 * route.
 */
public interface EntityRegistrationProjection {
  /** 一次观察到的提交：请求号 + 操作人认出它是不是主体上最近观察到的那一次 */
  record Target(String tenantNo, String entityNo, String actorRef, String requestNo) {}

  record Approved(
      String entityNo,
      String market,
      long revision,
      String revisionRef,
      String name,
      String legalForm,
      String registrationNo,
      String evidenceRef,
      // Natural person only (no registration): masked ID and its SHA-256. Omitted from JSON when
      // null so the facts hash of company registrations stays what it was.
      @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
          String identityMasked,
      @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
          String identityHash,
      // 台湾发票 P1 S8：发票使用类型（UNIFORM_INVOICE / EXEMPT_SMALL / NONE_NATURAL_PERSON；null = 未申报）。
      // 同样 NON_NULL：旧修订没有这个键，facts hash 不变。
      @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
          String invoiceUsage) {
    public Approved(
        String entityNo, String market, long revision, String revisionRef, String name,
        String legalForm, String registrationNo, String evidenceRef) {
      this(entityNo, market, revision, revisionRef, name, legalForm, registrationNo, evidenceRef, null, null);
    }

    public Approved(
        String entityNo, String market, long revision, String revisionRef, String name,
        String legalForm, String registrationNo, String evidenceRef, String identityMasked,
        String identityHash) {
      this(entityNo, market, revision, revisionRef, name, legalForm, registrationNo, evidenceRef,
          identityMasked, identityHash, null);
    }

    public boolean naturalPerson() {
      return "NATURAL_PERSON".equals(legalForm);
    }
  }

  void lockLegacyWrite(String tenant, String entity);

  boolean managed(String tenant, String entity);

  void observe(String tenant, String entity, String actorRef, String requestNo);

  List<Target> pending();

  void checked(Target target);

  void apply(Target target, Approved approved, long targetRevision);

  /**
   * 台湾 P0 S5c：支付侧对这次提交的审核结论不是「通过」时也回写。{@code platformReview} 取 near-pay 命令结果的
   * {@code REJECTED} / {@code SUPPLEMENT_REQUIRED}，分别记成 {@code REJECTED} / {@code NEED_MORE}；
   * 只改仍在等这次提交的主体（过时的结论不动），其余值不动。商户号一并记下。
   */
  void reviewed(Target target, String platformReview, String merchantNo);

  /**
   * 记下主体的 near-pay 支付商户号（{@code mch_entity.pay_merchant_no}，一对一）。空值不动；
   * 已记的号与新号不同时报冲突、不覆盖。
   */
  void recordMerchant(String tenant, String entity, String merchantNo);
}
