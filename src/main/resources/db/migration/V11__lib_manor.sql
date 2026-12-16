-- Growth begins at this migration. Existing historical activity is not rewarded.
CREATE TABLE island_metadata(name VARCHAR(60) PRIMARY KEY,value BIGINT NOT NULL);
INSERT INTO island_metadata VALUES('activated_at',CAST(UNIX_TIMESTAMP(CURRENT_TIMESTAMP(3))*1000 AS UNSIGNED));
ALTER TABLE library_loans ADD COLUMN return_requested_at BIGINT NULL;
CREATE TABLE user_islands (
 user_id BIGINT PRIMARY KEY,experience BIGINT NOT NULL DEFAULT 0,earned_experience BIGINT NOT NULL DEFAULT 0,
 version BIGINT NOT NULL DEFAULT 0,created_at BIGINT NOT NULL,updated_at BIGINT NOT NULL,
 FOREIGN KEY(user_id) REFERENCES users(id),CHECK(experience>=0),CHECK(earned_experience>=0)
);
CREATE TABLE island_daily_growth (
 user_id BIGINT NOT NULL,reward_day DATE NOT NULL,study_minutes INT NOT NULL DEFAULT 0,
 study_awarded INT NOT NULL DEFAULT 0,loan_awarded INT NOT NULL DEFAULT 0,
 PRIMARY KEY(user_id,reward_day),FOREIGN KEY(user_id) REFERENCES users(id)
);
CREATE TABLE island_events (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,user_id BIGINT NOT NULL,event_key VARCHAR(191) NOT NULL,
 type VARCHAR(32) NOT NULL,source_id VARCHAR(191) NOT NULL,reward_day DATE NULL,
 experience_delta BIGINT NOT NULL,business_at BIGINT NOT NULL,created_at BIGINT NOT NULL,
 actor_id BIGINT NULL,reason VARCHAR(200) NOT NULL,rule_version VARCHAR(32) NOT NULL,
 UNIQUE KEY island_event_once(user_id,event_key),INDEX island_event_history(user_id,id),
 FOREIGN KEY(user_id) REFERENCES users(id),FOREIGN KEY(actor_id) REFERENCES users(id)
);
