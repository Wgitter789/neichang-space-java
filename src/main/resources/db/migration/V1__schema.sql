-- Legacy-compatible schema; UTC epoch milliseconds preserve original business times.
CREATE TABLE IF NOT EXISTS `users` (
`id` BIGINT NOT NULL AUTO_INCREMENT,
`account` VARCHAR(255) NOT NULL,
`name` VARCHAR(255) NOT NULL,
`password` VARCHAR(255) NOT NULL,
`role` VARCHAR(255) NOT NULL,
`avatar_version` VARCHAR(255),
PRIMARY KEY (`id`),
UNIQUE (`account`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
CREATE TABLE IF NOT EXISTS `bookings` (
`id` VARCHAR(191),
`resource_id` VARCHAR(255) NOT NULL,
`user_id` BIGINT NOT NULL,
`start_at` BIGINT NOT NULL,
`end_at` BIGINT NOT NULL,
`people` BIGINT NOT NULL,
`status` VARCHAR(255) NOT NULL,
`created_at` BIGINT NOT NULL,
`request_key` VARCHAR(255),
PRIMARY KEY (`id`),
UNIQUE (`user_id`,`request_key`),
FOREIGN KEY (`user_id`) REFERENCES `users` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
CREATE TABLE IF NOT EXISTS `closures` (
`resource_id` VARCHAR(191),
`reason` VARCHAR(255) NOT NULL,
PRIMARY KEY (`resource_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
CREATE TABLE IF NOT EXISTS `seeded_days` (
`date` VARCHAR(191),
PRIMARY KEY (`date`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
CREATE TABLE IF NOT EXISTS `seat_tags` (
`resource_id` VARCHAR(191),
`token` VARCHAR(255) NOT NULL,
PRIMARY KEY (`resource_id`),
UNIQUE (`token`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
CREATE TABLE IF NOT EXISTS `booking_checkins` (
`booking_id` VARCHAR(191),
`checked_at` BIGINT NOT NULL,
`source` VARCHAR(255) NOT NULL,
PRIMARY KEY (`booking_id`),
FOREIGN KEY (`booking_id`) REFERENCES `bookings` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
CREATE TABLE IF NOT EXISTS `forum_posts` (
`id` BIGINT NOT NULL AUTO_INCREMENT,
`author_id` BIGINT NOT NULL,
`category` VARCHAR(255) NOT NULL,
`title` VARCHAR(255) NOT NULL,
`body` TEXT NOT NULL,
`created_at` BIGINT NOT NULL,
`pinned` BIGINT NOT NULL DEFAULT 0,
`hidden` BIGINT NOT NULL DEFAULT 0,
`deleted_at` BIGINT,
PRIMARY KEY (`id`),
FOREIGN KEY (`author_id`) REFERENCES `users` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
CREATE TABLE IF NOT EXISTS `forum_replies` (
`id` BIGINT NOT NULL AUTO_INCREMENT,
`post_id` BIGINT NOT NULL,
`author_id` BIGINT NOT NULL,
`body` TEXT NOT NULL,
`created_at` BIGINT NOT NULL,
`hidden` BIGINT NOT NULL DEFAULT 0,
`deleted_at` BIGINT,
PRIMARY KEY (`id`),
FOREIGN KEY (`author_id`) REFERENCES `users` (`id`),
FOREIGN KEY (`post_id`) REFERENCES `forum_posts` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
CREATE TABLE IF NOT EXISTS `forum_reports` (
`id` BIGINT NOT NULL AUTO_INCREMENT,
`post_id` BIGINT NOT NULL,
`reply_id` BIGINT,
`reporter_id` BIGINT NOT NULL,
`target` VARCHAR(255) NOT NULL,
`reason` VARCHAR(255) NOT NULL,
`created_at` BIGINT NOT NULL,
`resolution` TEXT,
`resolved_by` BIGINT,
`resolved_at` BIGINT,
PRIMARY KEY (`id`),
UNIQUE (`target`,`reporter_id`),
FOREIGN KEY (`resolved_by`) REFERENCES `users` (`id`),
FOREIGN KEY (`reporter_id`) REFERENCES `users` (`id`),
FOREIGN KEY (`reply_id`) REFERENCES `forum_replies` (`id`),
FOREIGN KEY (`post_id`) REFERENCES `forum_posts` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
CREATE TABLE IF NOT EXISTS `seat_feedback` (
`id` BIGINT NOT NULL AUTO_INCREMENT,
`booking_id` VARCHAR(255) NOT NULL,
`author_id` BIGINT NOT NULL,
`category` VARCHAR(255) NOT NULL,
`body` TEXT NOT NULL,
`created_at` BIGINT NOT NULL,
`resolution` TEXT,
`resolved_by` BIGINT,
`resolved_at` BIGINT,
PRIMARY KEY (`id`),
FOREIGN KEY (`resolved_by`) REFERENCES `users` (`id`),
FOREIGN KEY (`author_id`) REFERENCES `users` (`id`),
FOREIGN KEY (`booking_id`) REFERENCES `bookings` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
CREATE TABLE IF NOT EXISTS `user_avatars` (
`user_id` BIGINT NOT NULL AUTO_INCREMENT,
`mime` VARCHAR(255) NOT NULL,
`image` MEDIUMBLOB NOT NULL,
PRIMARY KEY (`user_id`),
FOREIGN KEY (`user_id`) REFERENCES `users` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
CREATE TABLE IF NOT EXISTS `admin_audit` (
`id` BIGINT NOT NULL AUTO_INCREMENT,
`actor_id` BIGINT NOT NULL,
`action` VARCHAR(255) NOT NULL,
`target` VARCHAR(255) NOT NULL,
`reason` VARCHAR(255) NOT NULL,
`created_at` BIGINT NOT NULL,
PRIMARY KEY (`id`),
FOREIGN KEY (`actor_id`) REFERENCES `users` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
CREATE TABLE IF NOT EXISTS `booking_archives` (
`booking_id` VARCHAR(191),
`actor_id` BIGINT NOT NULL,
`reason` VARCHAR(255) NOT NULL,
`created_at` BIGINT NOT NULL,
PRIMARY KEY (`booking_id`),
FOREIGN KEY (`actor_id`) REFERENCES `users` (`id`),
FOREIGN KEY (`booking_id`) REFERENCES `bookings` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
CREATE TABLE IF NOT EXISTS `library_books` (
`id` BIGINT NOT NULL AUTO_INCREMENT,
`title` VARCHAR(255) NOT NULL,
`author` VARCHAR(255) NOT NULL,
`isbn` VARCHAR(255) NOT NULL DEFAULT '',
`category` VARCHAR(255) NOT NULL,
`location` VARCHAR(255) NOT NULL,
`summary` TEXT NOT NULL,
`total` BIGINT NOT NULL,
`archived` BIGINT NOT NULL DEFAULT 0,
`created_at` BIGINT NOT NULL,
`updated_at` BIGINT NOT NULL,
PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
CREATE TABLE IF NOT EXISTS `library_loans` (
`id` BIGINT NOT NULL AUTO_INCREMENT,
`book_id` BIGINT NOT NULL,
`user_id` BIGINT NOT NULL,
`status` VARCHAR(255) NOT NULL,
`requested_at` BIGINT NOT NULL,
`pickup_by` BIGINT NOT NULL,
`borrowed_at` BIGINT,
`due_at` BIGINT,
`returned_at` BIGINT,
`renewals` BIGINT NOT NULL DEFAULT 0,
`note` VARCHAR(255) NOT NULL DEFAULT '',
PRIMARY KEY (`id`),
FOREIGN KEY (`user_id`) REFERENCES `users` (`id`),
FOREIGN KEY (`book_id`) REFERENCES `library_books` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
CREATE TABLE IF NOT EXISTS resources(id VARCHAR(64) PRIMARY KEY, metadata JSON NOT NULL) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS auth_tokens(jti VARCHAR(64) PRIMARY KEY,user_id BIGINT NOT NULL,expires_at BIGINT NOT NULL,FOREIGN KEY(user_id) REFERENCES users(id));
CREATE TABLE IF NOT EXISTS verification_challenges(id VARCHAR(64) PRIMARY KEY, account VARCHAR(254) NOT NULL,purpose VARCHAR(16) NOT NULL, code_hash VARCHAR(64) NOT NULL,issued_at BIGINT NOT NULL,expires_at BIGINT NOT NULL,failures INT NOT NULL DEFAULT 0,used BOOLEAN NOT NULL DEFAULT FALSE,delivered BOOLEAN NOT NULL DEFAULT FALSE,address VARCHAR(128) NOT NULL);
CREATE INDEX booking_resource_time ON bookings(resource_id,start_at,end_at);
CREATE INDEX booking_user_time ON bookings(user_id,start_at,end_at);
CREATE INDEX loan_book_status ON library_loans(book_id,status);
CREATE INDEX loan_user_status ON library_loans(user_id,status);
