export function bookCoverUrl(isbn: unknown): string {
  const code = String(isbn ?? '').replace(/[\s-]/g, '').toUpperCase();
  if (!/^(?:\d{9}[0-9X]|97[89]\d{10})$/.test(code)) return '';
  const digits = [...code].map(digit => digit === 'X' ? 10 : Number(digit));
  const valid = code.length === 10
    ? digits.reduce((sum, digit, index) => sum + digit * (10 - index), 0) % 11 === 0
    : digits.reduce((sum, digit, index) => sum + digit * (index % 2 === 0 ? 1 : 3), 0) % 10 === 0;
  return valid ? `https://covers.openlibrary.org/b/isbn/${code}-M.jpg?default=false` : '';
}
