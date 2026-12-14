USE music_dreamer;

CREATE TABLE IF NOT EXISTS user_avatar (
 user_id BIGINT PRIMARY KEY,
 file_id BIGINT NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 只记录启用此表后的真实播放，不从去重历史推算旧播放次数。
CREATE TABLE IF NOT EXISTS song_play_daily (
 song_id BIGINT NOT NULL,
 play_date DATE NOT NULL,
 plays BIGINT NOT NULL DEFAULT 0,
 PRIMARY KEY(song_id,play_date),
 KEY idx_play_date(play_date,song_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

SET @ddl=IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='sys_user' AND column_name='auth_version')=0,'ALTER TABLE sys_user ADD COLUMN auth_version BIGINT NOT NULL DEFAULT 0','SELECT 1');
PREPARE upgrade_stmt FROM @ddl; EXECUTE upgrade_stmt; DEALLOCATE PREPARE upgrade_stmt;
