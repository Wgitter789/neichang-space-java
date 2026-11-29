CREATE TABLE library_waitlist (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, book_id BIGINT NOT NULL, user_id BIGINT NOT NULL,
 status VARCHAR(20) NOT NULL, loan_id BIGINT NULL, created_at BIGINT NOT NULL, updated_at BIGINT NOT NULL,
 active_user BIGINT GENERATED ALWAYS AS (CASE WHEN status IN ('WAITING','OFFERED') THEN user_id ELSE NULL END) STORED,
 UNIQUE KEY waitlist_unique(book_id,active_user), INDEX waitlist_queue(book_id,status,id),
 FOREIGN KEY(book_id) REFERENCES library_books(id),FOREIGN KEY(user_id) REFERENCES users(id),FOREIGN KEY(loan_id) REFERENCES library_loans(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
CREATE TABLE support_tickets (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,user_id BIGINT NOT NULL,type VARCHAR(20) NOT NULL,
 title VARCHAR(120) NOT NULL,body TEXT NOT NULL,booking_id VARCHAR(191) NULL,loan_id BIGINT NULL,
 status VARCHAR(24) NOT NULL,created_at BIGINT NOT NULL,updated_at BIGINT NOT NULL,
 FOREIGN KEY(user_id) REFERENCES users(id),FOREIGN KEY(booking_id) REFERENCES bookings(id),FOREIGN KEY(loan_id) REFERENCES library_loans(id),INDEX ticket_queue(status,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
CREATE TABLE ticket_events (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,ticket_id BIGINT NOT NULL,actor_id BIGINT NOT NULL,
 status VARCHAR(24) NOT NULL,body TEXT NOT NULL,created_at BIGINT NOT NULL,
 FOREIGN KEY(ticket_id) REFERENCES support_tickets(id),FOREIGN KEY(actor_id) REFERENCES users(id),INDEX ticket_timeline(ticket_id,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
ALTER TABLE forum_reports ADD COLUMN response TEXT NULL;
CREATE TABLE forum_actions (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,user_id BIGINT NOT NULL,post_id BIGINT NOT NULL,reply_id BIGINT NULL,
 action VARCHAR(32) NOT NULL,reason VARCHAR(400) NOT NULL,actor_id BIGINT NOT NULL,created_at BIGINT NOT NULL,
 INDEX forum_feedback(user_id,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
