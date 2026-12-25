package com.yushou.api.modules.feishu.adapter;

/**
 * 6.1 云文档上传所需的文件字节来源 SPI。
 *
 * <p>{@code FeishuDocsPort.uploadFile} 只携带平台 {@code fileId}（14.x 文件元数据），真实上传到飞书云文档
 * （{@code drive/v1/files/upload_all}）需要文件二进制内容；B1 文件服务当前端口（{@code FileServicePort}）
 * 仅暴露元数据，故预留本 SPI：由文件存储侧提供按平台 fileId 读取字节的实现；
 * 未注册实现时真实 {@code uploadFile} 快速失败 C0201，不伪造成功。</p>
 */
public interface FeishuFileContentProvider {

    /** 读取平台文件内容；文件不存在时返回 null 或抛 {@code BizException}。 */
    byte[] load(String fileId);
}
