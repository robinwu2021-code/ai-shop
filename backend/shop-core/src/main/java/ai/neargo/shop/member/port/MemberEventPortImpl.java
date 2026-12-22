package ai.neargo.shop.member.port;

import ai.neargo.shop.member.service.MemberService;
import ai.neargo.shop.spi.member.MemberEventPort;
import org.springframework.stereotype.Component;

/**
 * {@link MemberEventPort} 的实现。只做转发。
 */
@Component
public class MemberEventPortImpl implements MemberEventPort {

    private final MemberService memberService;

    public MemberEventPortImpl(MemberService memberService) {
        this.memberService = memberService;
    }

    @Override
    public int onPersonBound(String personNo) {
        return memberService.claimByPerson(personNo);
    }
}
