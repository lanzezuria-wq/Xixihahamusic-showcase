USE music_dreamer;
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='singer' AND column_name='review_reason')=0, 'ALTER TABLE singer ADD COLUMN review_reason VARCHAR(500) DEFAULT ''''', 'SELECT 1');
PREPARE migration FROM @ddl; EXECUTE migration; DEALLOCATE PREPARE migration;
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='song' AND column_name='review_reason')=0, 'ALTER TABLE song ADD COLUMN review_reason VARCHAR(500) DEFAULT ''''', 'SELECT 1');
PREPARE migration FROM @ddl; EXECUTE migration; DEALLOCATE PREPARE migration;
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='song' AND column_name='audio_file_id')=0, 'ALTER TABLE song ADD COLUMN audio_file_id BIGINT NULL', 'SELECT 1');
PREPARE migration FROM @ddl; EXECUTE migration; DEALLOCATE PREPARE migration;
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='song' AND column_name='cover_file_id')=0, 'ALTER TABLE song ADD COLUMN cover_file_id BIGINT NULL', 'SELECT 1');
PREPARE migration FROM @ddl; EXECUTE migration; DEALLOCATE PREPARE migration;
