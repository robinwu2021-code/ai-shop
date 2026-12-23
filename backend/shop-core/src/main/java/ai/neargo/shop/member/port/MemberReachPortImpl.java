package ai.neargo.shop.member.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.member.entity.MbrMember;
import ai.neargo.shop.member.entity.MbrReachLog;
import ai.neargo.shop.member.mapper.MemberMappers.MemberMapper;
import ai.neargo.shop.member.mapper.MemberRows;
import ai.neargo.shop.member.service.ScheduledReachService;
import ai.neargo.shop.member.service.ScheduledReachService.Message;
import ai.neargo.shop.spi.member.MemberQueryPort.AudienceItem;
import ai.neargo.shop.spi.member.MemberReachPort;
import ai.neargo.shop.spi.user.PersonPort;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** 账号换成本店会员号，再走商家发消息的同一条路（{@link ScheduledReachService}）。 */
@Component
public class MemberReachPortImpl implements MemberReachPort {

    private static final String SYSTEM = "SYSTEM";

    private final ScheduledReachService reach;
    private final MemberMapper members;
    private final PersonPort persons;

    public MemberReachPortImpl(ScheduledReachService reach, MemberMapper members, PersonPort persons) {
        this.reach = reach;
        this.members = members;
        this.persons = persons;
    }

    @Override
    public boolean couponNotice(String entityNo, Collection<String> userNos, Notice notice, String requestKey) {
        List<String> personNos = userNos.stream().map(persons::findByUser).flatMap(Optional::stream)
                .map(PersonPort.PersonView::personNo).distinct().toList();
        if (personNos.isEmpty()) return false;
        List<AudienceItem> audience = members.selectList(MemberRows.ofEntity(entityNo)
                        .in(MbrMember::getPersonNo, personNos).orderByAsc(MbrMember::getId)).stream()
                .map(member -> new AudienceItem(AudienceItem.MEMBER, member.getMemberNo())).toList();
        if (audience.isEmpty()) return false;
        try {
            reach.sendNow(entityNo, new Message(audience, notice.audienceDesc(), MbrReachLog.SCENE_COUPON,
                    notice.title(), notice.body()), SYSTEM, requestKey, Duration.ZERO);
            return true;
        } catch (BizException e) {
            // 同键不同内容：上次发过之后有人用掉了券，名单变了。已经发过，不再发
            if (e.errorCode() == ErrorCode.CONFLICT) return false;
            throw e;
        }
    }
}
