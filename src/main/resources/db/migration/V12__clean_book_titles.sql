-- Normalize the legacy title marker while preserving book IDs, loans and provenance.
UPDATE library_books
SET title = TRIM(REPLACE(REPLACE(title, '（模拟书目）', ''), '(模拟书目)', ''))
WHERE INSTR(title, '（模拟书目）') > 0 OR INSTR(title, '(模拟书目)') > 0;
