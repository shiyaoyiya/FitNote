package com.fitnote.modules.backup;

import com.fitnote.common.PageVO;
import com.fitnote.common.Result;
import com.fitnote.modules.backup.dto.BackupQueryDTO;
import com.fitnote.modules.backup.vo.BackupListVO;
import com.fitnote.modules.backup.vo.BackupPreviewVO;
import com.fitnote.modules.backup.vo.BackupTemplateVO;
import com.fitnote.modules.notification.NotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/admin/backup")
@RequiredArgsConstructor
@Slf4j
public class BackupController {

    private final BackupService backupService;
    private final NotificationService notificationService;

    @GetMapping("/list")
    public Result<PageVO<BackupListVO>> list(@ModelAttribute BackupQueryDTO query) {
        return Result.ok(backupService.page(query));
    }

    @GetMapping("/{id}")
    public Result<BackupListVO> detail(@PathVariable Long id) {
        return Result.ok(backupService.detail(id));
    }

    /** 管理端下载指定备份（不校验所属用户，ADMIN 可以下载任意用户备份） */
    @GetMapping("/{id}/download")
    public ResponseEntity<Resource> download(@PathVariable Long id) {
        ResponseEntity<Resource> response = backupService.downloadBackupAsResponse(id);
        try {
            BackupListVO backup = backupService.detail(id);
            if (backup != null && backup.getUserId() != null) {
                notificationService.notifyBackupDownloaded(
                        backup.getUserId(),
                        backup.getId() == null ? id : backup.getId(),
                        backup.getFileName()
                );
            }
        } catch (Exception e) {
            // 下载已经成功，通知落库失败不能反过来让客户端误以为文件不可下载。
            log.warn("backup download notification failed, backupId={}: {}", id, e.getMessage());
        }
        return response;
    }

    /** 获取备份完整预览数据（概览、模板、训练数据、动作、纪念日） */
    @GetMapping("/{id}/preview")
    public Result<BackupPreviewVO> preview(@PathVariable Long id) {
        return Result.ok(backupService.getBackupPreview(id));
    }

    /** 获取备份中的模板列表（用于在线预览） */
    @GetMapping("/{id}/templates")
    public Result<List<BackupTemplateVO>> getTemplates(@PathVariable Long id) {
        return Result.ok(backupService.getBackupTemplates(id));
    }

    /** 导出备份中的模板为 JSON 格式（兼容备份导入格式） */
    @GetMapping("/{id}/export-templates")
    public ResponseEntity<Resource> exportTemplates(@PathVariable Long id) {
        return backupService.exportTemplatesAsText(id);
    }

    @DeleteMapping("/{id}")
    @org.springframework.security.access.prepost.PreAuthorize("hasPermission('', 'backup:delete')")
    public Result<?> delete(@PathVariable Long id) {
        backupService.delete(id);
        return Result.ok();
    }

    /**
     * 文件体检：检查备份物理文件是否缺失，缺失记录做逻辑删除。
     * 独立于列表查询，需超级管理员手动触发（也由定时任务低频调用）。
     */
    @PostMapping("/scan-missing")
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    public Result<Integer> scanMissing(@RequestParam(defaultValue = "500") Integer batchSize) {
        return Result.ok(backupService.scanMissingFiles(batchSize == null ? 500 : batchSize));
    }
}
