package ai.neargo.shop.member.mapper;

import ai.neargo.shop.common.config.PlatformTableMapper;
import ai.neargo.shop.member.entity.MbrIdentityTicket;

/** 票据在平台基础库 {@code auth_ticket}，走平台句柄；读时由会员服务显式带租户与用途条件。 */
public interface MemberIdentityTicketMapper extends PlatformTableMapper<MbrIdentityTicket> { }
