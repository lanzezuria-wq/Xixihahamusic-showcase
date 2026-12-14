-- ============================================================
-- 评论模块（第三轮增量）：comment / comment_like
-- 幂等脚本：可重复执行，不会清空既有数据
-- 执行方式：python3 scripts/dev.py start（dev.py 会自动灌入本文件）
-- ============================================================

-- 必须显式 USE：dev.py 每次执行脚本都是新开的 mysql 会话，
-- 不写这行会报 ERROR 1046 (No database selected)，导致 start 中断。
-- dev.py 会把这个库名替换成 .env.local 里的 MYSQL_DATABASE。
USE music_dreamer;

CREATE TABLE IF NOT EXISTS comment (
  id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '评论id',
  song_id BIGINT NOT NULL COMMENT '歌曲id',
  user_id BIGINT NOT NULL COMMENT '评论人id',
  content VARCHAR(500) NOT NULL COMMENT '评论内容',
  like_count INT NOT NULL DEFAULT 0 COMMENT '点赞数（冗余字段，与 comment_like 同事务维护）',
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  update_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  deleted TINYINT DEFAULT 0 COMMENT '逻辑删除：0未删除，1已删除',
  KEY idx_song (song_id, deleted, id),
  KEY idx_user (user_id, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='作品评论表';

CREATE TABLE IF NOT EXISTS comment_like (
  id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '点赞id',
  comment_id BIGINT NOT NULL COMMENT '评论id',
  user_id BIGINT NOT NULL COMMENT '点赞人id',
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  UNIQUE KEY uk_comment_user (comment_id, user_id) COMMENT '同一用户对同一评论只能点赞一次',
  KEY idx_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='评论点赞表';
