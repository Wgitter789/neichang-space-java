export interface ContentCategory { code: string; label: string; tone?: string }
export interface ContentCategories { books: ContentCategory[]; forum: ContentCategory[] }
let current: ContentCategories = { books: [], forum: [] };
export function configureCategories(value: ContentCategories) { current = value; }
export function bookCategories() { return current.books; }
export function forumCategories() { return current.forum; }
