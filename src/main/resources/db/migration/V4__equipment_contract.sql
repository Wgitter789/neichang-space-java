-- Independent v1 equipment contract; no existing user credentials are changed.
CREATE TABLE contract_users (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  username VARCHAR(32) NOT NULL UNIQUE,
  password_hash VARCHAR(100) NOT NULL,
  role VARCHAR(24) NOT NULL,
  CHECK (role IN ('STUDENT', 'EQUIPMENT_ADMIN', 'ADMIN'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

CREATE TABLE contract_equipments (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  name VARCHAR(64) NOT NULL,
  model VARCHAR(64) NOT NULL,
  category VARCHAR(32),
  status VARCHAR(16) NOT NULL,
  total_quantity INT NOT NULL,
  remark VARCHAR(255),
  created_at DATETIME(6) NOT NULL,
  updated_at DATETIME(6) NOT NULL,
  UNIQUE KEY uq_equipment_name_model (name, model),
  CHECK (total_quantity BETWEEN 1 AND 999),
  CHECK (status IN ('AVAILABLE', 'MAINTENANCE', 'RETIRED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_ci;

CREATE TABLE contract_borrow_requests (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  equipment_id BIGINT NOT NULL,
  user_id BIGINT NOT NULL,
  quantity INT NOT NULL,
  start_time DATETIME(6) NOT NULL,
  end_time DATETIME(6) NOT NULL,
  purpose VARCHAR(200) NOT NULL,
  state VARCHAR(16) NOT NULL,
  reviewer_id BIGINT,
  review_time DATETIME(6),
  reject_reason VARCHAR(200),
  pickup_time DATETIME(6),
  return_time DATETIME(6),
  created_at DATETIME(6) NOT NULL,
  updated_at DATETIME(6) NOT NULL,
  FOREIGN KEY (equipment_id) REFERENCES contract_equipments(id),
  FOREIGN KEY (user_id) REFERENCES contract_users(id),
  FOREIGN KEY (reviewer_id) REFERENCES contract_users(id),
  INDEX idx_equipment_state_start (equipment_id, state, start_time),
  INDEX idx_user_created (user_id, created_at, id),
  INDEX idx_created (created_at, id),
  CHECK (quantity BETWEEN 1 AND 999 AND end_time > start_time),
  CHECK (state IN ('PENDING', 'APPROVED', 'REJECTED', 'CANCELLED', 'BORROWED', 'RETURNED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

CREATE TABLE contract_idempotency_records (
  user_id BIGINT NOT NULL,
  request_key VARBINARY(255) NOT NULL,
  fingerprint CHAR(64) CHARACTER SET ascii NOT NULL,
  response_json JSON,
  expires_at DATETIME(6),
  PRIMARY KEY (user_id, request_key),
  INDEX idx_expires (expires_at),
  FOREIGN KEY (user_id) REFERENCES contract_users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
