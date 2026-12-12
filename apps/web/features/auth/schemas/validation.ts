/** UI validation only. Identity remains authoritative when API integration is added. */
export function passwordError(value: string): string | undefined {
  if (!value.trim()) return "Enter a password.";
  if (/[\uD800-\uDFFF]/u.test(value)) return "Use valid Unicode characters.";
  if (Array.from(value).length < 15) return "Use at least 15 characters.";
  if (new TextEncoder().encode(value).length > 72) return "Use no more than 72 UTF-8 bytes. Some characters use more than one byte.";
  return undefined;
}

export function emailError(value: string): string | undefined {
  if (!value.trim() || value.trim().length > 255) return "Enter an email address of up to 255 characters.";
  if (!/^[^\s@]+@[^\s@]+$/.test(value.trim())) return "Enter a valid email address.";
  return undefined;
}
