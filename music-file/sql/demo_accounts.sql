-- ============================================================
-- 本机演示账号（幂等脚本：可重复执行，不会覆盖或重复创建）
--
-- 目的：music_dreamer.sql 只建 admin，其余演示账号原本是手工创建的，
--       重灌数据库后会全部丢失。本脚本把它们固化为可重建的种子数据。
--
-- 密码统一为 MusicDemo123!（BCrypt 哈希；管理员 admin 仍由 music_dreamer.sql 创建）
-- 角色说明：role=1 管理员、role=0 普通用户；
--           「音乐人」不是 role，而是 singer 表里一条 status=1 的入驻记录。
--
-- 执行方式：python3 scripts/dev.py start（dev.py 按顺序灌入本文件）
-- ============================================================
USE music_dreamer;

-- ---------- 1) 普通听众 ----------
INSERT INTO sys_user (username, password, nickname, role, status)
SELECT 'listener_demo', '$2a$10$CLgxMi3quJsqZqWzc9kokOV2HgG5bVcjhU9Fd73KDBFrWJHQ2JDHW', '悦享听众', 0, 1
WHERE NOT EXISTS (SELECT 1 FROM sys_user WHERE username = 'listener_demo');

-- ---------- 2) 已通过审核的音乐人：账号 ----------
INSERT INTO sys_user (username, password, nickname, role, status)
SELECT 'creator_demo', '$2a$10$CLgxMi3quJsqZqWzc9kokOV2HgG5bVcjhU9Fd73KDBFrWJHQ2JDHW', '演示音乐人', 0, 1
WHERE NOT EXISTS (SELECT 1 FROM sys_user WHERE username = 'creator_demo');

INSERT INTO sys_user (username, password, nickname, role, status)
SELECT 'music_demo', '$2a$10$CLgxMi3quJsqZqWzc9kokOV2HgG5bVcjhU9Fd73KDBFrWJHQ2JDHW', '悦享演示音乐人', 0, 1
WHERE NOT EXISTS (SELECT 1 FROM sys_user WHERE username = 'music_demo');

INSERT INTO sys_user (username, password, nickname, role, status)
SELECT 'ui_demo_1027', '$2a$10$CLgxMi3quJsqZqWzc9kokOV2HgG5bVcjhU9Fd73KDBFrWJHQ2JDHW', '页面流程音乐人', 0, 1
WHERE NOT EXISTS (SELECT 1 FROM sys_user WHERE username = 'ui_demo_1027');

INSERT INTO sys_user (username, password, nickname, role, status)
SELECT 'open_music_scott', '$2a$10$CLgxMi3quJsqZqWzc9kokOV2HgG5bVcjhU9Fd73KDBFrWJHQ2JDHW', '开放授权曲库导入', 0, 1
WHERE NOT EXISTS (SELECT 1 FROM sys_user WHERE username = 'open_music_scott');

-- ---------- 3) 已通过审核的音乐人：歌手入驻记录（status=1 才能发布作品） ----------
INSERT INTO singer (user_id, singer_name, introduction, status, revision, review_reason)
SELECT u.id, '演示音乐人',
       '课程演示账号。已通过入驻审核，可发布自己的音乐作品。音频为程序合成和弦，仅用于课程演示。',
       1, 1, ''
  FROM sys_user u
 WHERE u.username = 'creator_demo'
   AND NOT EXISTS (SELECT 1 FROM singer s WHERE s.user_id = u.id);

INSERT INTO singer (user_id, singer_name, introduction, status, revision, review_reason)
SELECT u.id, '悦享演示音乐人',
       '课程演示账号。作品为程序合成的原创和弦音频，非商业音乐。',
       1, 1, ''
  FROM sys_user u
 WHERE u.username = 'music_demo'
   AND NOT EXISTS (SELECT 1 FROM singer s WHERE s.user_id = u.id);

INSERT INTO singer (user_id, singer_name, introduction, status, revision, review_reason)
SELECT u.id, '页面流程音乐人',
       '验证完整发布流程。音频为程序合成和弦，仅用于课程演示。',
       1, 1, ''
  FROM sys_user u
 WHERE u.username = 'ui_demo_1027'
   AND NOT EXISTS (SELECT 1 FROM singer s WHERE s.user_id = u.id);

INSERT INTO singer (user_id, singer_name, introduction, status, revision, review_reason)
SELECT u.id, 'Scott Buckley',
       '项目开放授权曲库导入记录，非作者本人账号。音乐来自作者官网的 CC BY 4.0 完整 MP3；保留原名、原作者及逐曲署名。',
       1, 1, ''
  FROM sys_user u
 WHERE u.username = 'open_music_scott'
   AND NOT EXISTS (SELECT 1 FROM singer s WHERE s.user_id = u.id);
