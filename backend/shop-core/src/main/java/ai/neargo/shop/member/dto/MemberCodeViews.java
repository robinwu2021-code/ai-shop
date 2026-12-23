package ai.neargo.shop.member.dto;

import java.time.Instant;

/** Public responses deliberately exclude user numbers, phones and any financial facts. */
public final class MemberCodeViews {
    private MemberCodeViews() { }

    public record MemberCodeView(String memberCode, Instant expiresAt) {
        @Override
        public String toString() {
            return "MemberCodeView[memberCode=REDACTED, expiresAt=" + expiresAt + "]";
        }
    }

    /**
     * 扫会员码的结果。
     *
     * @param memberNo 他在这家店的会员号，柜台报价直接用；不是这家店的会员（含线索、已拉黑）时为空，当散客收银
     */
    public record ResolvedMemberCode(String customerRef, String maskedName, Instant expiresAt, String memberNo) {
        public static ResolvedMemberCode of(CustomerReference reference, String memberNo) {
            return new ResolvedMemberCode(reference.customerRef(), reference.maskedName(), reference.expiresAt(), memberNo);
        }

        @Override
        public String toString() {
            return "ResolvedMemberCode[customerRef=REDACTED, expiresAt=" + expiresAt + "]";
        }
    }

    public record CustomerReference(String customerRef, String maskedName, Instant expiresAt) {
        @Override
        public String toString() {
            return "CustomerReference[customerRef=REDACTED, expiresAt=" + expiresAt + "]";
        }
    }
}
