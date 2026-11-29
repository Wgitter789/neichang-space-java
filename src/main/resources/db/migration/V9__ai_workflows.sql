-- AI adds derived/user-controlled data; existing circulation records are preserved.
CREATE TABLE ai_metadata(name VARCHAR(80) PRIMARY KEY, value BIGINT NOT NULL);
INSERT INTO ai_metadata VALUES('coverage_start',CAST(UNIX_TIMESTAMP(CURRENT_TIMESTAMP(3))*1000 AS UNSIGNED));
CREATE TABLE resource_closure_events (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,resource_id VARCHAR(64) NOT NULL,closed BOOLEAN NOT NULL,
 created_at BIGINT NOT NULL,INDEX closure_history(resource_id,created_at,id)
);
INSERT INTO resource_closure_events(resource_id,closed,created_at)
 SELECT resource_id,TRUE,(SELECT value FROM ai_metadata WHERE name='coverage_start') FROM closures;
ALTER TABLE bookings ADD COLUMN usage_end_at BIGINT NULL, ADD COLUMN usage_end_source VARCHAR(32) NULL;
CREATE INDEX loan_borrowed_time ON library_loans(borrowed_at,book_id,user_id);
CREATE INDEX loan_returned_time ON library_loans(returned_at);
CREATE INDEX booking_start_status ON bookings(start_at,status,user_id);
CREATE TABLE book_tags(book_id BIGINT NOT NULL,tag VARCHAR(40) NOT NULL,PRIMARY KEY(book_id,tag),FOREIGN KEY(book_id) REFERENCES library_books(id));
-- Categories are verified existing metadata; thematic tags are explicitly maintained later.
INSERT INTO book_tags(book_id,tag) SELECT id,category FROM library_books WHERE category<>'';
CREATE TABLE user_book_favorites(user_id BIGINT NOT NULL,book_id BIGINT NOT NULL,created_at BIGINT NOT NULL,
 PRIMARY KEY(user_id,book_id),FOREIGN KEY(user_id) REFERENCES users(id),FOREIGN KEY(book_id) REFERENCES library_books(id));
CREATE TABLE user_interest_preferences(user_id BIGINT PRIMARY KEY,positive_tags JSON NOT NULL,negative_tags JSON NOT NULL,
 reset_at BIGINT NOT NULL DEFAULT 0,updated_at BIGINT NOT NULL,FOREIGN KEY(user_id) REFERENCES users(id));
CREATE TABLE recommendation_runs(id VARCHAR(64) PRIMARY KEY,user_id BIGINT NOT NULL,created_at BIGINT NOT NULL,
 rule_version VARCHAR(40) NOT NULL,INDEX recommendation_owner(user_id,created_at),FOREIGN KEY(user_id) REFERENCES users(id));
CREATE TABLE recommendation_items(run_id VARCHAR(64) NOT NULL,book_id BIGINT NOT NULL,position INT NOT NULL,
 evidence_json JSON NOT NULL,PRIMARY KEY(run_id,book_id),FOREIGN KEY(run_id) REFERENCES recommendation_runs(id),FOREIGN KEY(book_id) REFERENCES library_books(id));
CREATE TABLE recommendation_feedback(user_id BIGINT NOT NULL,book_id BIGINT NOT NULL,action VARCHAR(24) NOT NULL,
 run_id VARCHAR(64) NOT NULL,created_at BIGINT NOT NULL,PRIMARY KEY(user_id,book_id,action),
 FOREIGN KEY(user_id) REFERENCES users(id),FOREIGN KEY(book_id) REFERENCES library_books(id),FOREIGN KEY(run_id,book_id) REFERENCES recommendation_items(run_id,book_id));
CREATE TABLE ai_runs(id VARCHAR(64) PRIMARY KEY,user_id BIGINT NOT NULL,agent VARCHAR(16) NOT NULL,status VARCHAR(24) NOT NULL,
 created_at BIGINT NOT NULL,duration_ms BIGINT NOT NULL,INDEX ai_run_owner(user_id,created_at),FOREIGN KEY(user_id) REFERENCES users(id));
