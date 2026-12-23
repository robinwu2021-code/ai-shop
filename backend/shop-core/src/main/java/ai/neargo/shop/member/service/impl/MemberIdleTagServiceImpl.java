package ai.neargo.shop.member.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.member.dto.MemberVOs.BatchTagVO;
import ai.neargo.shop.member.dto.MemberVOs.IdleTagVO;
import ai.neargo.shop.member.dto.MemberVOs.MemberQuery;
import ai.neargo.shop.member.entity.MbrMember;
import ai.neargo.shop.member.entity.MbrMemberTag;
import ai.neargo.shop.member.entity.MbrTag;
import ai.neargo.shop.member.mapper.MemberMappers.MemberTagMapper;
import ai.neargo.shop.member.mapper.MemberMappers.TagMapper;
import ai.neargo.shop.member.service.MemberIdleTagService;
import ai.neargo.shop.member.service.MemberService;
import ai.neargo.shop.member.service.MemberTagService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 见 {@link MemberIdleTagService}。调用方负责绕开数据域：每条查询都带主体号。 */
@Service
public class MemberIdleTagServiceImpl implements MemberIdleTagService {

    private final TagMapper tags;
    private final MemberTagMapper memberTags;
    private final MemberService members;
    private final MemberTagService tagging;

    public MemberIdleTagServiceImpl(TagMapper tags, MemberTagMapper memberTags, MemberService members,
                                    MemberTagService tagging) {
        this.tags = tags;
        this.memberTags = memberTags;
        this.members = members;
        this.tagging = tagging;
    }

    @Override
    @Transactional(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public IdleTagVO saveRule(String entityNo, String tagNo, Integer idleDays) {
        MbrTag tag = tags.selectOne(Wrappers.<MbrTag>lambdaQuery()
                .eq(MbrTag::getEntityNo, entityNo).eq(MbrTag::getTagNo, tagNo));
        if (tag == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        if (MbrTag.SYS.equals(tag.getTagType())) {
            throw BizException.of(ErrorCode.MEMBER_TAG_SYSTEM_READONLY);
        }
        if (idleDays != null && !MbrTag.ACTIVE.equals(tag.getStatus())) {
            // 与手工打标同一条：停用、已合并的标签打上去，在任何筛选里都看不见
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        tag.setAutoIdleDays(idleDays);
        // updateById 会跳过空值，停掉规则就写不进去
        tags.update(Wrappers.<MbrTag>lambdaUpdate().eq(MbrTag::getId, tag.getId())
                .set(MbrTag::getAutoIdleDays, idleDays));
        return idleDays == null ? new IdleTagVO(tagNo, null, 0, 0, 0) : apply(tag);
    }

    @Override
    public int applyAll() {
        List<MbrTag> ruled = tags.selectList(Wrappers.<MbrTag>lambdaQuery()
                .isNotNull(MbrTag::getAutoIdleDays).eq(MbrTag::getStatus, MbrTag.ACTIVE).orderByAsc(MbrTag::getId));
        ruled.forEach(this::apply);
        return ruled.size();
    }

    private IdleTagVO apply(MbrTag tag) {
        List<String> idle = members.match(tag.getEntityNo(), MemberQuery.idle(MbrMember.ACTIVE, tag.getAutoIdleDays()));
        Set<String> stillIdle = new HashSet<>(idle);
        List<String> back = memberTags.selectList(Wrappers.<MbrMemberTag>lambdaQuery()
                        .eq(MbrMemberTag::getEntityNo, tag.getEntityNo()).eq(MbrMemberTag::getTagNo, tag.getTagNo())
                        .eq(MbrMemberTag::getTaggedBy, MbrMemberTag.BY_SYSTEM))
                .stream().map(MbrMemberTag::getMemberNo).filter(no -> !stillIdle.contains(no)).toList();
        BatchTagVO removed = tagging.batch(tag.getEntityNo(), back, tag.getTagNo(), false, true, MbrMemberTag.BY_SYSTEM);
        BatchTagVO added = tagging.batch(tag.getEntityNo(), idle, tag.getTagNo(), true, true, MbrMemberTag.BY_SYSTEM);
        return new IdleTagVO(tag.getTagNo(), tag.getAutoIdleDays(), added.willChange(), removed.willChange(),
                added.skippedFull());
    }
}
