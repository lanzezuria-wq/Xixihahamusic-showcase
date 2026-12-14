package com.musicdreamer.file.service;

import com.musicdreamer.file.entity.FileMetadata;
import org.springframework.core.io.Resource;

/**
 * 文件下载结果：把元数据和磁盘资源一起返回给 Controller，
 * 避免在 Controller 里再做磁盘路径拼接。
 */
public record FileDownloadResult(FileMetadata metadata, Resource resource) {
}
