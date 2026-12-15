package com.fitnote.modules.template;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fitnote.common.BusinessException;
import com.fitnote.entity.SharedTemplate;
import com.fitnote.entity.TemplateTagRel;
import com.fitnote.mapper.SharedTemplateMapper;
import com.fitnote.mapper.TemplateTagRelMapper;
import com.fitnote.mapper.UserTemplateCollectMapper;
import com.fitnote.modules.template.dto.UpdateShareTemplateDTO;
import com.fitnote.modules.template.service.TemplateCountService;
import com.fitnote.modules.template.service.TemplateLoadHelper;
import com.fitnote.modules.template.service.UserTemplateServiceImpl;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserTemplateManagementTest {
    @BeforeAll
    static void initializeTableMetadata() {
        before(SharedTemplate.class, "management-shared-template");
        before(TemplateTagRel.class, "management-template-tag-rel");
    }

    private static void before(Class<?> type, String namespace) {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), namespace),
                type
        );
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void ownerEditReplacesTagsAndReturnsTheShareToPendingReview() {
        SharedTemplateMapper mapper = mock(SharedTemplateMapper.class);
        TemplateTagRelMapper tagMapper = mock(TemplateTagRelMapper.class);
        SharedTemplate existing = ownedShare(41L, 7L, 1);
        when(mapper.selectById(41L)).thenReturn(existing);
        UserTemplateServiceImpl service = service(mapper, tagMapper);
        UpdateShareTemplateDTO update = new UpdateShareTemplateDTO();
        update.setName("新版上肢推");
        update.setDescription("修正后的介绍");
        update.setCoverColor("#112233");
        update.setTagIds(List.of(2L, 3L, 2L));

        service.update(41L, update, 7L);

        ArgumentCaptor<LambdaUpdateWrapper<SharedTemplate>> wrapper =
                ArgumentCaptor.forClass((Class) LambdaUpdateWrapper.class);
        verify(mapper).update(isNull(), wrapper.capture());
        String setSql = wrapper.getValue().getSqlSet();
        assertTrue(setSql.contains("name="));
        assertTrue(setSql.contains("description="));
        assertTrue(setSql.contains("cover_color="));
        assertTrue(setSql.contains("status="));
        assertTrue(setSql.contains("reject_reason="));
        assertTrue(setSql.contains("audit_admin_id="));
        assertTrue(setSql.contains("audit_time="));
        assertTrue(wrapper.getValue().getParamNameValuePairs().values()
                .containsAll(List.of("新版上肢推", "修正后的介绍", "#112233", 0)));
        verify(tagMapper).delete(any());
        ArgumentCaptor<TemplateTagRel> relations = ArgumentCaptor.forClass(TemplateTagRel.class);
        verify(tagMapper, times(2)).insert(relations.capture());
        assertEquals(List.of(2L, 3L), relations.getAllValues().stream()
                .map(TemplateTagRel::getTagId)
                .toList());
        assertTrue(relations.getAllValues().stream()
                .allMatch(relation -> Long.valueOf(41L).equals(relation.getTemplateId())));
    }

    @Test
    void anotherAccountCannotEditOrTakeDownSomebodyElsesShare() {
        SharedTemplateMapper mapper = mock(SharedTemplateMapper.class);
        TemplateTagRelMapper tagMapper = mock(TemplateTagRelMapper.class);
        when(mapper.selectById(42L)).thenReturn(ownedShare(42L, 7L, 1));
        UserTemplateServiceImpl service = service(mapper, tagMapper);
        UpdateShareTemplateDTO update = new UpdateShareTemplateDTO();
        update.setName("越权修改");
        update.setDescription("不应保存");
        update.setCoverColor("#112233");

        BusinessException edit = assertThrows(
                BusinessException.class,
                () -> service.update(42L, update, 99L)
        );
        assertTrue(edit.getMessage().contains("无权"));
        BusinessException offline = assertThrows(
                BusinessException.class,
                () -> service.takeOffline(42L, 99L)
        );
        assertTrue(offline.getMessage().contains("无权"));

        verify(mapper, never()).update(any(), any());
        verify(tagMapper, never()).delete(any());
        verify(tagMapper, never()).insert(any(TemplateTagRel.class));
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void ownerCanWithdrawAnActiveShareWithoutDeletingIt() {
        SharedTemplateMapper mapper = mock(SharedTemplateMapper.class);
        when(mapper.selectById(43L)).thenReturn(ownedShare(43L, 7L, 1));
        UserTemplateServiceImpl service = service(mapper, mock(TemplateTagRelMapper.class));

        service.takeOffline(43L, 7L);

        ArgumentCaptor<LambdaUpdateWrapper<SharedTemplate>> wrapper =
                ArgumentCaptor.forClass((Class) LambdaUpdateWrapper.class);
        verify(mapper).update(isNull(), wrapper.capture());
        assertTrue(wrapper.getValue().getSqlSet().contains("status="));
        assertTrue(wrapper.getValue().getSqlSet().contains("reject_reason="));
        assertTrue(wrapper.getValue().getSqlSet().contains("audit_time="));
        assertTrue(wrapper.getValue().getParamNameValuePairs().values().contains(3));
        verify(mapper, never()).deleteById(any(Long.class));
        verify(mapper, never()).delete(any());
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void voluntarilyOfflineShareCanBeResubmittedButLiveShareCannot() {
        SharedTemplateMapper mapper = mock(SharedTemplateMapper.class);
        SharedTemplate offline = ownedShare(44L, 7L, 3);
        when(mapper.selectById(44L)).thenReturn(offline);
        UserTemplateServiceImpl service = service(mapper, mock(TemplateTagRelMapper.class));

        service.resubmit(44L, 7L);

        ArgumentCaptor<LambdaUpdateWrapper<SharedTemplate>> wrapper =
                ArgumentCaptor.forClass((Class) LambdaUpdateWrapper.class);
        verify(mapper).update(isNull(), wrapper.capture());
        String sql = wrapper.getValue().getSqlSet();
        assertTrue(sql.contains("status="));
        assertTrue(sql.contains("audit_admin_id="));
        assertTrue(sql.contains("audit_time="));
        assertTrue(sql.contains("reject_reason="));
        assertTrue(wrapper.getValue().getParamNameValuePairs().values().contains(0));
        assertFalse(wrapper.getValue().getSqlSet().contains("WHERE"));
    }

    private UserTemplateServiceImpl service(
            SharedTemplateMapper mapper,
            TemplateTagRelMapper tagMapper
    ) {
        return new UserTemplateServiceImpl(
                mapper,
                tagMapper,
                mock(UserTemplateCollectMapper.class),
                mock(TemplateLoadHelper.class),
                mock(TemplateCountService.class)
        );
    }

    private SharedTemplate ownedShare(long id, long owner, int status) {
        SharedTemplate template = new SharedTemplate();
        template.setId(id);
        template.setUserId(owner);
        template.setName("原分享");
        template.setStatus(status);
        return template;
    }
}
