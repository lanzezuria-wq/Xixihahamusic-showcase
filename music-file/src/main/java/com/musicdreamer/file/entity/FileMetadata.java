package com.musicdreamer.file.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 文件元数据实体
 * <p>
 * 对应表 file_metadata：
 *  - id           主键
 *  - original_name 原始上传文件名
 *  - stored_name   磁盘上的文件名（UUID + 原扩展名，避免冲突）
 *  - biz_type      业务类型：image / file / lyric / song
 *  - relative_path 相对存储根的路径，例如 image/2026/09/21/abc.jpg
 *  - content_type  MIME 类型
 *  - size          字节大小
 *  - uploader_id   上传者用户 id（网关从 JWT 解析后写入 X-User-Id 头）
 *  - create_time / update_time / deleted 自动填充
 */
@Data
@TableName("file_metadata")
public class FileMetadata {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 原始文件名（含扩展名） */
    private String originalName;

    /** 磁盘存储名（UUID + 扩展名） */
    @com.fasterxml.jackson.annotation.JsonIgnore
    private String storedName;

    /** 业务类型：image / file / lyric / song */
    private String bizType;

    /** 相对路径：{bizType}/{yyyy}/{MM}/{dd}/{storedName} */
    @com.fasterxml.jackson.annotation.JsonIgnore
    private String relativePath;

    /** MIME 类型 */
    private String contentType;

    /** 文件大小（字节） */
    private Long size;

    /** 上传者用户 id */
    private Long uploaderId;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    /** 逻辑删除 0未删 1已删 */
    @TableLogic
    private Integer deleted;
}
