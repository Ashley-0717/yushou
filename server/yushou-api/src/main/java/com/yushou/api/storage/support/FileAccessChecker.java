package com.yushou.api.storage.support;

import com.yushou.model.entity.FileObject;

/**
 * 文件业务访问授权扩展点（接口设计文档 14.2/14.3）。
 *
 * <p>除了上传者本人，任务参与者、会议参会人等业务对象授权访问由对应模块实现此接口；
 * 未提供实现时只允许上传者本人访问。</p>
 */
@FunctionalInterface
public interface FileAccessChecker {

    boolean canAccess(long tenantId, long userId, FileObject file);
}
