package com.fitnote.modules.notification;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fitnote.common.PageVO;
import com.fitnote.entity.Notification;
import com.fitnote.entity.SysUser;
import com.fitnote.mapper.NotificationMapper;
import com.fitnote.mapper.SysUserMapper;
import com.fitnote.modules.notification.vo.NotificationVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 站内通知服务实现：通知落库，用户端通过 API 拉取自己的通知列表。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationServiceImpl implements NotificationService {

    private final NotificationMapper notificationMapper;
    private final SysUserMapper userMapper;

    @Override
    public void notifyTemplateRejected(Long userId, Long templateId, String templateName, String rejectReason) {
        createNotification(userId, 1, "模板审核未通过",
                "您的模板「" + (templateName == null ? "" : templateName) + "」未通过审核。原因：" + nvl(rejectReason),
                templateId, templateName);
    }

    @Override
    public void notifyTemplateOffline(Long userId, Long templateId, String templateName, String rejectReason) {
        createNotification(userId, 2, "模板已下架",
                "您的模板「" + (templateName == null ? "" : templateName) + "」已被管理员下架。原因：" + nvl(rejectReason),
                templateId, templateName);
    }

    @Override
    public void notifyAnnouncement(Long announcementId, String title, String content) {
        if (announcementId == null) return;
        String safeTitle = title == null ? "" : title.trim();
        // 列表卡片会直接展示正文，太长的公告截断，避免一条通知撑满整屏
        String safeContent = content == null ? "" : content.trim();
        if (safeContent.length() > 300) {
            safeContent = safeContent.substring(0, 300) + "…";
        }
        List<SysUser> users = userMapper.selectList(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getStatus, 1)
                .select(SysUser::getId));
        for (SysUser u : users) {
            // 幂等：同一公告同一用户只保留一条通知
            Long exists = notificationMapper.selectCount(new LambdaQueryWrapper<Notification>()
                    .eq(Notification::getUserId, u.getId())
                    .eq(Notification::getType, 4)
                    .eq(Notification::getRelatedId, announcementId));
            if (exists != null && exists > 0) continue;
            createNotification(u.getId(), 4, "系统公告：" + safeTitle, safeContent,
                    announcementId, safeTitle);
        }
    }

    @Override
    public PageVO<NotificationVO> myNotifications(Long userId, Integer page, Integer size, Integer isRead) {
        int p = page == null || page < 1 ? 1 : page;
        int s = size == null || size < 1 ? 10 : size;
        LambdaQueryWrapper<Notification> w = new LambdaQueryWrapper<>();
        w.eq(Notification::getUserId, userId);
        // 系统公告（type=4）只在「系统公告」页展示，不进「我的通知」列表；
        // 这里仍保留 type=4 记录用于按用户记录公告已读状态。
        w.ne(Notification::getType, 4);
        if (isRead != null) {
            w.eq(Notification::getIsRead, isRead);
        }
        w.orderByDesc(Notification::getCreateTime);
        Page<Notification> pr = notificationMapper.selectPage(new Page<>(p, s), w);
        List<Notification> records = pr.getRecords();
        if (records.isEmpty()) {
            return new PageVO<>(pr.getTotal(), Collections.emptyList());
        }
        List<NotificationVO> vos = records.stream().map(this::toVO).collect(Collectors.toList());
        return new PageVO<>(pr.getTotal(), vos);
    }

    @Override
    public void markRead(Long userId, Long id) {
        Notification n = notificationMapper.selectById(id);
        if (n == null || !userId.equals(n.getUserId())) return;
        if (n.getIsRead() != null && n.getIsRead() == 1) return;
        Notification up = new Notification();
        up.setId(id);
        up.setIsRead(1);
        notificationMapper.updateById(up);
    }

    @Override
    public void markAllRead(Long userId) {
        Notification entity = new Notification();
        entity.setIsRead(1);
        // 「我的通知」里看不到公告，所以"全部已读"也不应顺带清掉公告未读；
        // 公告红点由打开「系统公告」页时的 markReadByType(4) 负责熄灭。
        notificationMapper.update(entity,
                new LambdaUpdateWrapper<Notification>()
                        .eq(Notification::getUserId, userId)
                        .eq(Notification::getIsRead, 0)
                        .ne(Notification::getType, 4));
    }

    @Override
    public void markReadByType(Long userId, Integer type) {
        if (type == null) return;
        Notification entity = new Notification();
        entity.setIsRead(1);
        notificationMapper.update(entity,
                new LambdaUpdateWrapper<Notification>()
                        .eq(Notification::getUserId, userId)
                        .eq(Notification::getType, type)
                        .eq(Notification::getIsRead, 0));
    }

    @Override
    public long unreadCount(Long userId) {
        LambdaQueryWrapper<Notification> w = new LambdaQueryWrapper<>();
        w.eq(Notification::getUserId, userId).eq(Notification::getIsRead, 0);
        return notificationMapper.selectCount(w);
    }

    @Override
    public long unreadCountByType(Long userId, Integer type) {
        if (type == null) return 0;
        LambdaQueryWrapper<Notification> w = new LambdaQueryWrapper<>();
        w.eq(Notification::getUserId, userId)
                .eq(Notification::getType, type)
                .eq(Notification::getIsRead, 0);
        return notificationMapper.selectCount(w);
    }

    /* ----------- 内部辅助 ----------- */

    private void createNotification(Long userId, int type, String title, String content,
                                    Long relatedId, String relatedLabel) {
        if (userId == null) return;
        try {
            Notification n = new Notification();
            n.setUserId(userId);
            n.setType(type);
            n.setTitle(title);
            n.setContent(content);
            n.setRelatedId(relatedId);
            n.setRelatedLabel(relatedLabel);
            n.setIsRead(0);
            notificationMapper.insert(n);
        } catch (Exception e) {
            // 通知落库失败不影响主流程（审核/下架）
            log.warn("createNotification failed userId={} type={} relatedId={}: {}",
                    userId, type, relatedId, e.getMessage());
        }
    }

    private NotificationVO toVO(Notification n) {
        NotificationVO vo = new NotificationVO();
        vo.setId(n.getId());
        vo.setType(n.getType());
        vo.setTypeText(typeText(n.getType()));
        vo.setTitle(n.getTitle());
        vo.setContent(n.getContent());
        vo.setRelatedId(n.getRelatedId());
        vo.setRelatedLabel(n.getRelatedLabel());
        vo.setIsRead(n.getIsRead());
        vo.setCreateTime(n.getCreateTime());
        return vo;
    }

    private String typeText(Integer t) {
        if (t == null) return "系统消息";
        switch (t) {
            case 1: return "模板审核驳回";
            case 2: return "模板强制下架";
            case 3: return "反馈处理结果";
            case 4: return "系统公告";
            default: return "系统消息";
        }
    }

    private String nvl(String s) {
        return s == null ? "" : s;
    }
}
