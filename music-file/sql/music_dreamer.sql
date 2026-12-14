-- ====================== 1. 创建数据库 ======================
CREATE DATABASE IF NOT EXISTS music_dreamer
DEFAULT CHARACTER SET utf8mb4
DEFAULT COLLATE utf8mb4_0900_ai_ci;

USE music_dreamer;

-- ====================== 2. 用户表 sys_user ======================
CREATE TABLE IF NOT EXISTS sys_user (
  id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '用户id',
  username VARCHAR(50) NOT NULL UNIQUE COMMENT '账号',
  password VARCHAR(100) NOT NULL COMMENT '加密密码（BCrypt）',
  nickname VARCHAR(50) NOT NULL COMMENT '用户昵称',
  avatar VARCHAR(255) DEFAULT '' COMMENT '头像地址',
  phone VARCHAR(11) DEFAULT '' COMMENT '手机号',
  email VARCHAR(100) DEFAULT '' COMMENT '邮箱',
  status TINYINT DEFAULT 1 COMMENT '账号状态：0禁用，1正常',
  role TINYINT DEFAULT 0 COMMENT '角色：0普通用户，1管理员',
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  update_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  deleted TINYINT DEFAULT 0 COMMENT '逻辑删除：0未删除，1已删除'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='用户表';

-- ====================== 3. 歌手表 singer ======================
CREATE TABLE IF NOT EXISTS singer (
  id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '歌手id',
  user_id BIGINT NOT NULL COMMENT '关联用户id',
  singer_name VARCHAR(50) NOT NULL COMMENT '歌手艺名',
  singer_avatar VARCHAR(255) DEFAULT '' COMMENT '歌手头像',
  introduction VARCHAR(1000) DEFAULT '' COMMENT '歌手简介',
  status TINYINT DEFAULT 0 COMMENT '审核状态：0待审核，1审核通过，2驳回',
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  update_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  deleted TINYINT DEFAULT 0 COMMENT '逻辑删除：0未删除，1已删除',
  UNIQUE KEY uk_user_id (user_id) COMMENT '一个用户只能申请一个歌手账号',
  KEY idx_user_id (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='歌手信息表';

-- ====================== 4. 歌曲表 song ======================
CREATE TABLE IF NOT EXISTS song (
  id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '歌曲id',
  singer_id BIGINT NOT NULL COMMENT '歌手ID',
  song_name VARCHAR(100) NOT NULL COMMENT '歌曲名称',
  song_cover VARCHAR(255) DEFAULT '' COMMENT '歌曲封面图片地址',
  song_url VARCHAR(255) NOT NULL COMMENT '音频文件地址',
  duration INT DEFAULT 0 COMMENT '歌曲时长，单位秒',
  lyric TEXT COMMENT '歌词',
  status TINYINT DEFAULT 0 COMMENT '歌曲状态：0待审核，1上架，2下架',
  play_count BIGINT DEFAULT 0 COMMENT '播放量',
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  update_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  deleted TINYINT DEFAULT 0 COMMENT '逻辑删除：0未删除，1已删除',
  KEY idx_singer_id (singer_id),
  KEY idx_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='歌曲表';

-- ====================== 5. 歌单表 playlist ======================
CREATE TABLE IF NOT EXISTS playlist (
  id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '歌单id',
  user_id BIGINT NOT NULL COMMENT '创建用户id',
  playlist_name VARCHAR(100) NOT NULL COMMENT '歌单名称',
  playlist_cover VARCHAR(255) DEFAULT '' COMMENT '歌单封面',
  description VARCHAR(1000) DEFAULT '' COMMENT '歌单简介',
  visibility TINYINT DEFAULT 1 COMMENT '可见性：0私有，1公开',
  play_count BIGINT DEFAULT 0 COMMENT '歌单播放量',
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  update_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  deleted TINYINT DEFAULT 0 COMMENT '逻辑删除：0未删除，1已删除',
  KEY idx_user_id (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='歌单表';

-- ====================== 6. 歌单歌曲中间表 playlist_song ======================
CREATE TABLE IF NOT EXISTS playlist_song (
  id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '主键id',
  playlist_id BIGINT NOT NULL COMMENT '歌单id',
  song_id BIGINT NOT NULL COMMENT '歌曲id',
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '加入歌单时间',
  deleted TINYINT DEFAULT 0 COMMENT '逻辑删除：0未删除，1已删除',
  UNIQUE KEY uk_pl_song (playlist_id, song_id) COMMENT '同一首歌不能重复加入同一个歌单',
  KEY idx_song_id (song_id),
  KEY idx_playlist_id (playlist_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='歌单-歌曲关联表';

-- ====================== 7. 用户收藏表 user_collect ======================
CREATE TABLE IF NOT EXISTS user_collect (
  id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '主键id',
  user_id BIGINT NOT NULL COMMENT '用户id',
  target_id BIGINT NOT NULL COMMENT '收藏对象ID：歌曲ID / 歌单ID',
  type TINYINT NOT NULL COMMENT '收藏类型：1歌曲，2歌单',
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '收藏时间',
  deleted TINYINT DEFAULT 0 COMMENT '逻辑删除：0未删除，1已删除',
  UNIQUE KEY uk_user_target (user_id, target_id, type) COMMENT '防止重复收藏',
  KEY idx_user_id (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='用户收藏表';

-- ====================== 8. 用户播放历史表 play_history ======================
CREATE TABLE IF NOT EXISTS play_history (
  id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '主键id',
  user_id BIGINT NOT NULL COMMENT '用户id',
  song_id BIGINT NOT NULL COMMENT '歌曲id',
  play_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '最后播放时间',
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  update_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  deleted TINYINT DEFAULT 0 COMMENT '逻辑删除：0未删除，1已删除',
  UNIQUE KEY uk_user_song (user_id, song_id) COMMENT '同一用户同一首歌只保留一条，更新播放时间',
  KEY idx_user_id (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='播放历史表';

-- ====================== 9. 消息通知表 notice ======================
CREATE TABLE IF NOT EXISTS notice (
  id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '消息id',
  user_id BIGINT NOT NULL COMMENT '接收用户id',
  title VARCHAR(100) NOT NULL COMMENT '消息标题',
  content TEXT NOT NULL COMMENT '消息内容',
  is_read TINYINT DEFAULT 0 COMMENT '是否已读：0未读，1已读',
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  update_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  deleted TINYINT DEFAULT 0 COMMENT '逻辑删除：0未删除，1已删除',
  KEY idx_user_id (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='消息通知表';

-- ====================== 10. 数据字典表 dict（可选扩展） ======================
CREATE TABLE IF NOT EXISTS dict (
  id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '主键',
  dict_type VARCHAR(50) NOT NULL COMMENT '字典类型',
  dict_label VARCHAR(100) NOT NULL COMMENT '字典名称',
  dict_value VARCHAR(100) NOT NULL COMMENT '字典值',
  sort INT DEFAULT 0 COMMENT '排序',
  status TINYINT DEFAULT 1 COMMENT '状态',
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  update_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  deleted TINYINT DEFAULT 0 COMMENT '逻辑删除：0未删除，1已删除'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='数据字典表';

-- 仅供本地开发的初始管理员，账号 admin；初始密码见 README「默认管理员」一节，已有账号不覆盖。
INSERT INTO sys_user (username, password, nickname, role, status)
SELECT 'admin', '$2a$10$zNvwFyJdpFfkkkxvqSxv/uyB7aQIsre4L2JTOdCWPaTk3mQPYL3dK', '平台管理员', 1, 1
WHERE NOT EXISTS (SELECT 1 FROM sys_user WHERE username = 'admin');
