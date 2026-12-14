package com.musicdreamer.common.vo;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 文件信息 VO（上传成功 / 列表 / 详情返回）
 * <p>
 * 放在 common 中，music-file 作为返回值、其他服务（如 music-singer）通过 Feign 调用时
 * 直接复用同一个类型，避免各服务各自定义一份。
 */
@Data
@Builder
@lombok.NoArgsConstructor
@lombok.AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class FileVO {

    /** 文件 id */
    private Long id;

    /** 原始文件名 */
    private String originalName;

    /** 业务类型：image / file / lyric / song */
    private String bizType;

    /** MIME 类型 */
    private String contentType;

    /** 文件字节大小 */
    private Long size;

    /** 上传者 id */
    private Long uploaderId;

    /** 后端下载/预览接口路径（前端可直接拼域名） */
    private String url;

    /** 预览接口路径（用于图片/歌词 inline 展示） */
    private String previewUrl;

    /** 创建时间 */
    private LocalDateTime createTime;
}
