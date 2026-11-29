CREATE TABLE library_copies (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, book_id BIGINT NOT NULL, barcode VARCHAR(64) NOT NULL,
 location VARCHAR(80) NOT NULL, status VARCHAR(32) NOT NULL, active_loan_id BIGINT NULL,
 created_at BIGINT NOT NULL, updated_at BIGINT NOT NULL,
 UNIQUE KEY copy_barcode(barcode), UNIQUE KEY copy_active_loan(active_loan_id), INDEX copy_book_status(book_id,status,id),
 FOREIGN KEY(book_id) REFERENCES library_books(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
ALTER TABLE library_loans ADD COLUMN copy_id BIGINT NULL, ADD FOREIGN KEY(copy_id) REFERENCES library_copies(id);
CREATE TABLE copy_events (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, copy_id BIGINT NOT NULL, loan_id BIGINT NULL, actor_id BIGINT NULL,
 from_status VARCHAR(32), to_status VARCHAR(32) NOT NULL, reason VARCHAR(200) NOT NULL, created_at BIGINT NOT NULL,
 FOREIGN KEY(copy_id) REFERENCES library_copies(id), INDEX copy_history(copy_id,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
INSERT INTO library_copies(book_id,barcode,location,status,created_at,updated_at)
SELECT b.id,CONCAT('NCB-',LPAD(b.id,8,'0'),'-',LPAD(n.num,4,'0')),b.location,'AVAILABLE',b.created_at,b.updated_at
FROM library_books b JOIN (
 SELECT 1+a.n+10*c.n+100*d.n+1000*e.n AS num FROM
 (SELECT 0 n UNION SELECT 1 UNION SELECT 2 UNION SELECT 3 UNION SELECT 4 UNION SELECT 5 UNION SELECT 6 UNION SELECT 7 UNION SELECT 8 UNION SELECT 9) a
 CROSS JOIN (SELECT 0 n UNION SELECT 1 UNION SELECT 2 UNION SELECT 3 UNION SELECT 4 UNION SELECT 5 UNION SELECT 6 UNION SELECT 7 UNION SELECT 8 UNION SELECT 9) c
 CROSS JOIN (SELECT 0 n UNION SELECT 1 UNION SELECT 2 UNION SELECT 3 UNION SELECT 4 UNION SELECT 5 UNION SELECT 6 UNION SELECT 7 UNION SELECT 8 UNION SELECT 9) d
 CROSS JOIN (SELECT 0 n UNION SELECT 1 UNION SELECT 2 UNION SELECT 3 UNION SELECT 4 UNION SELECT 5 UNION SELECT 6 UNION SELECT 7 UNION SELECT 8 UNION SELECT 9) e
) n ON n.num<=b.total;
UPDATE library_loans l JOIN (
 SELECT id,book_id,ROW_NUMBER() OVER(PARTITION BY book_id ORDER BY id) ordinal FROM library_loans WHERE status IN ('requested','borrowed','returning')
) ranked ON ranked.id=l.id JOIN library_copies c ON c.barcode=CONCAT('NCB-',LPAD(l.book_id,8,'0'),'-',LPAD(ranked.ordinal,4,'0')) SET l.copy_id=c.id;
UPDATE library_copies c JOIN library_loans l ON l.copy_id=c.id AND l.status IN ('requested','borrowed','returning')
SET c.active_loan_id=l.id,c.status=IF(l.status='requested','RESERVED','BORROWED');
INSERT INTO copy_events(copy_id,loan_id,from_status,to_status,reason,created_at)
SELECT id,active_loan_id,NULL,status,'迁移现有库存；历史已结束借阅无法推断具体单册，不补造对应关系',updated_at FROM library_copies;
