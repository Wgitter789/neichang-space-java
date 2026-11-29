CREATE TABLE IF NOT EXISTS operation_keys (
 user_id BIGINT NOT NULL, request_key VARBINARY(255) NOT NULL, fingerprint CHAR(64) NOT NULL,
 response_json JSON, expires_at BIGINT, PRIMARY KEY(user_id,request_key),
 FOREIGN KEY(user_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
CREATE TABLE IF NOT EXISTS notifications (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, user_id BIGINT NOT NULL, event_key VARCHAR(191) NOT NULL,
 title VARCHAR(160) NOT NULL, body TEXT NOT NULL, href VARCHAR(255) NOT NULL,
 created_at BIGINT NOT NULL, read_at BIGINT NULL, UNIQUE KEY notification_event(user_id,event_key),
 INDEX notification_inbox(user_id,created_at,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
CREATE TABLE IF NOT EXISTS staff_permissions (
 user_id BIGINT NOT NULL, permission VARCHAR(40) NOT NULL, granted_by BIGINT NOT NULL, created_at BIGINT NOT NULL,
 PRIMARY KEY(user_id,permission), FOREIGN KEY(user_id) REFERENCES users(id), FOREIGN KEY(granted_by) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
CREATE TABLE IF NOT EXISTS opening_events (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, scope_type VARCHAR(16) NOT NULL, scope_id VARCHAR(64) NOT NULL,
 kind VARCHAR(16) NOT NULL, start_at BIGINT NOT NULL, end_at BIGINT NOT NULL, reason VARCHAR(200) NOT NULL,
 actor_id BIGINT NOT NULL, created_at BIGINT NOT NULL, disabled_at BIGINT NULL,
 INDEX opening_scope(scope_type,scope_id,start_at,end_at), CHECK(end_at>start_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
SET @alter_booking = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='bookings' AND column_name='planned_end_at')=0, 'ALTER TABLE bookings ADD COLUMN planned_end_at BIGINT NULL, ADD COLUMN ended_at BIGINT NULL', 'SELECT 1');
PREPARE booking_stmt FROM @alter_booking;
EXECUTE booking_stmt;
DEALLOCATE PREPARE booking_stmt;
UPDATE bookings SET planned_end_at=end_at WHERE planned_end_at IS NULL;
CREATE TABLE IF NOT EXISTS booking_changes (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, booking_id VARCHAR(191) NOT NULL,
 old_resource VARCHAR(64) NOT NULL, old_start BIGINT NOT NULL, old_end BIGINT NOT NULL,
 new_resource VARCHAR(64) NOT NULL, new_start BIGINT NOT NULL, new_end BIGINT NOT NULL,
 actor_id BIGINT NOT NULL, created_at BIGINT NOT NULL, FOREIGN KEY(booking_id) REFERENCES bookings(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

