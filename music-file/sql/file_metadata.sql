-- ============================================================
-- music-file 文件管理服务 数据库脚本
-- 库名：music_dreamer（与 music-auth/music-user 共用）
-- ============================================================

CREATE DATABASE IF NOT EXISTS `music_dreamer`
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_0900_ai_ci;

USE `music_dreamer`;

-- ------------------------------------------------------------
-- 文件元数据表
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `file_metadata` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键 id',
    `original_name`   VARCHAR(255) NOT NULL                COMMENT '原始上传文件名（含扩展名）',
    `stored_name`     VARCHAR(128) NOT NULL                COMMENT '磁盘存储名（UUID + 扩展名）',
    `biz_type`        VARCHAR(32)  NOT NULL                COMMENT '业务类型：image/file/lyric/song',
    `relative_path`   VARCHAR(512) NOT NULL                COMMENT '相对存储根的路径',
    `content_type`    VARCHAR(128)        DEFAULT NULL     COMMENT 'MIME 类型',
    `size`            BIGINT       NOT NULL DEFAULT 0      COMMENT '文件字节大小',
    `uploader_id`     BIGINT       NOT NULL                COMMENT '上传者用户 id',
    `create_time`     DATETIME              DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`     DATETIME              DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`         TINYINT      NOT NULL DEFAULT 0      COMMENT '逻辑删除 0未删 1已删',
    PRIMARY KEY (`id`),
    KEY `idx_biz_type`        (`biz_type`),
    KEY `idx_uploader_id`     (`uploader_id`),
    KEY `idx_create_time`     (`create_time`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
  COMMENT ='文件元数据表';
