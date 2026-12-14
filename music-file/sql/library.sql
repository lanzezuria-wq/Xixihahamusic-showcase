USE music_dreamer;
SET @ddl=IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='song' AND column_name='revision')=0,'ALTER TABLE song ADD COLUMN revision INT NOT NULL DEFAULT 1','SELECT 1');
PREPARE upgrade_stmt FROM @ddl; EXECUTE upgrade_stmt; DEALLOCATE PREPARE upgrade_stmt;
SET @ddl=IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='singer' AND column_name='revision')=0,'ALTER TABLE singer ADD COLUMN revision INT NOT NULL DEFAULT 1','SELECT 1');
PREPARE upgrade_stmt FROM @ddl; EXECUTE upgrade_stmt; DEALLOCATE PREPARE upgrade_stmt;
SET @ddl=IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='playlist' AND column_name='cover_file_id')=0,'ALTER TABLE playlist ADD COLUMN cover_file_id BIGINT NULL','SELECT 1');
PREPARE upgrade_stmt FROM @ddl; EXECUTE upgrade_stmt; DEALLOCATE PREPARE upgrade_stmt;
SET @ddl=IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='notice' AND column_name='event_id')=0,'ALTER TABLE notice ADD COLUMN event_id BIGINT NULL','SELECT 1');
PREPARE upgrade_stmt FROM @ddl; EXECUTE upgrade_stmt; DEALLOCATE PREPARE upgrade_stmt;
SET @ddl=IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='notice' AND column_name='target_type')=0,'ALTER TABLE notice ADD COLUMN target_type VARCHAR(16) DEFAULT ''''','SELECT 1');
PREPARE upgrade_stmt FROM @ddl; EXECUTE upgrade_stmt; DEALLOCATE PREPARE upgrade_stmt;
SET @ddl=IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='notice' AND column_name='target_id')=0,'ALTER TABLE notice ADD COLUMN target_id BIGINT NULL','SELECT 1');
PREPARE upgrade_stmt FROM @ddl; EXECUTE upgrade_stmt; DEALLOCATE PREPARE upgrade_stmt;
SET @ddl=IF((SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='notice' AND index_name='uk_notice_event')=0,'ALTER TABLE notice ADD UNIQUE INDEX uk_notice_event(event_id)','SELECT 1');
PREPARE upgrade_stmt FROM @ddl; EXECUTE upgrade_stmt; DEALLOCATE PREPARE upgrade_stmt;
CREATE TABLE IF NOT EXISTS review_event (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 business_type VARCHAR(16) NOT NULL,
 business_id BIGINT NOT NULL,
 revision INT NOT NULL,
 recipient_id BIGINT NOT NULL,
 actor_id BIGINT NOT NULL,
 target_name VARCHAR(100) NOT NULL,
 decision VARCHAR(16) NOT NULL,
 reason VARCHAR(500) NOT NULL DEFAULT '',
 create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 delivered_at DATETIME NULL,
 next_attempt DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 retry_count INT NOT NULL DEFAULT 0,
 last_error VARCHAR(1000) NOT NULL DEFAULT '',
 KEY idx_delivery(delivered_at,next_attempt),
 KEY idx_recipient(recipient_id,create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

SET @ddl=IF((SELECT datetime_precision FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='play_history' AND column_name='play_time')=0,'ALTER TABLE play_history MODIFY play_time DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6)','SELECT 1');
PREPARE upgrade_stmt FROM @ddl; EXECUTE upgrade_stmt; DEALLOCATE PREPARE upgrade_stmt;
