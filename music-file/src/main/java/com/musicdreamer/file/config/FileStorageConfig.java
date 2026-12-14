package com.musicdreamer.file.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;

/**
 * 文件存储相关配置（对应 application.yml 中 music.file.*）
 */
@Data
@Component
@ConfigurationProperties(prefix = "music.file")
public class FileStorageConfig {

    /**
     * 文件存储根目录（相对或绝对路径均可）。
     * 默认 ./data/music-file，程序启动时会自动创建。
     */
    private String storageRoot = "./data/music-file";

    /**
     * 单个文件最大字节数，默认 50MB。
     * 实际还受 spring.servlet.multipart.max-file-size 限制，这里做兜底校验。
     */
    private Long maxFileSize = 50L * 1024 * 1024;

    /**
     * 允许的业务类型。路径会按此分类建子目录。
     * 默认：image（头像/封面）、file（通用文件）、lyric（歌词）、song（歌曲音频）
     */
    private List<String> allowedBizTypes = Arrays.asList("image", "file", "lyric", "song");

    /**
     * 通过 Nginx/网关对外暴露的下载前缀（拼在 fileId 前，方便前端拼接 URL）。
     * 例如：https://cdn.musicdreamer.com/file/download/
     */
    private String downloadUrlPrefix = "";
}
