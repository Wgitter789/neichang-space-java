-- Separate ownership metadata: examples can be archived without deleting user activity.
CREATE TABLE demo_content_batches (
  batch_key VARCHAR(100) PRIMARY KEY,
  created_at BIGINT NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
CREATE TABLE demo_content (
  seed_key VARCHAR(120) PRIMARY KEY,
  kind VARCHAR(16) NOT NULL,
  entity_id BIGINT NOT NULL,
  created_at BIGINT NOT NULL,
  retired_at BIGINT NULL,
  UNIQUE KEY demo_entity (kind, entity_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
