ALTER TABLE forum_replies
  ADD COLUMN parent_reply_id BIGINT NULL,
  ADD CONSTRAINT fk_forum_reply_parent
    FOREIGN KEY (parent_reply_id) REFERENCES forum_replies(id) ON DELETE SET NULL;
