CREATE TABLE space_waitlist (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, user_id BIGINT NOT NULL, resource_id VARCHAR(64) NOT NULL,
 start_at BIGINT NOT NULL,end_at BIGINT NOT NULL,people INT NOT NULL,status VARCHAR(20) NOT NULL,
 booking_id VARCHAR(191) NULL,reason VARCHAR(200) NULL,created_at BIGINT NOT NULL,updated_at BIGINT NOT NULL,
 active_user BIGINT GENERATED ALWAYS AS (CASE WHEN status='WAITING' THEN user_id ELSE NULL END) STORED,
 UNIQUE KEY space_wait_duplicate(active_user,resource_id,start_at,end_at),INDEX space_wait_queue(resource_id,status,id),
 FOREIGN KEY(user_id) REFERENCES users(id),FOREIGN KEY(resource_id) REFERENCES resources(id),FOREIGN KEY(booking_id) REFERENCES bookings(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
