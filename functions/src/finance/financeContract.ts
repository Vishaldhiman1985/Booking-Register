/** Exact, deliberately narrow Step 2E synthetic finance contract. No accounting mapping. */
import { createHash } from "node:crypto";

export const VERSION = "fixture-v1";
export const MAX_PAISE = Number.MAX_SAFE_INTEGER;
export const BUSINESS_ZONE = "Asia/Kolkata";
export type Side = "DEBIT" | "CREDIT";
export type Line = Readonly<{ accountId: string; side: Side; paise: number }>;
export type Scope = Readonly<{ hotelId: string; propertyId: string }>;
export type Dates = Readonly<{ eventDate: string; postingDate: string; recognitionDate: string }>;
export type Command = Scope & Dates & Readonly<{ operationId: string }> & (
  Readonly<{ kind: "POST"; sourceId: string; sourceRevision: number }> |
  Readonly<{ kind: "REVERSE"; originalEventId: string; reason: string }>
);
export function check(condition: unknown, message: string): asserts condition {
  if (!condition) throw new Error(message);
}
export function id(value: unknown): string {
  check(typeof value === "string" && /^[A-Za-z0-9][A-Za-z0-9_-]{0,127}$/.test(value)
    && !["ALL", "ALL_PROPERTIES", "MAIN_PROPERTY"].includes(value.toUpperCase().replace(/-/g, "_")),
    "INVALID_ID");
  return value;
}
export function paise(value: unknown): number {
  check(typeof value === "number" && Number.isSafeInteger(value) && !Object.is(value, -0), "INVALID_PAISE");
  return value;
}
export function positive(value: unknown): number {
  const amount = paise(value); check(amount > 0, "INVALID_PAISE"); return amount;
}
export function revision(value: unknown): number {
  const n = paise(value); check(n >= 1, "INVALID_REVISION"); return n;
}
export function date(value: unknown): string {
  check(typeof value === "string" && /^\d{4}-\d{2}-\d{2}$/.test(value), "INVALID_DATE");
  const year = Number(value.slice(0, 4));
  check(year >= 1900 && year <= 9998, "INVALID_DATE");
  const parsed = new Date(value + "T00:00:00.000Z");
  check(Number.isFinite(parsed.getTime()) && parsed.toISOString().slice(0, 10) === value, "INVALID_DATE");
  return value;
}
const DAY = 86_400_000;
const iso = (ms: number) => new Date(ms).toISOString().slice(0, 10);
export function managementPeriods(input: unknown) {
  const d = date(input);
  const ms = Date.parse(d + "T00:00:00.000Z");
  const dt = new Date(ms);
  const year = dt.getUTCFullYear(), month = dt.getUTCMonth();
  const monday = ms - ((dt.getUTCDay() + 6) % 7) * DAY;
  const fy = month >= 3 ? year : year - 1;
  return { weekStart: iso(monday), weekEnd: iso(monday + 7 * DAY),
    monthStart: iso(Date.UTC(year, month, 1)), monthEnd: iso(Date.UTC(year, month + 1, 1)),
    fyStart: iso(Date.UTC(fy, 3, 1)), fyEnd: iso(Date.UTC(fy + 1, 3, 1)) };
}
export function businessDate(epochMillis: number): string {
  check(Number.isSafeInteger(epochMillis), "INVALID_INSTANT");
  // India has no DST in the supported management calendar; avoid host timezone inference.
  const parts = new Intl.DateTimeFormat("en-CA", { timeZone: BUSINESS_ZONE,
    year: "numeric", month: "2-digit", day: "2-digit" }).formatToParts(new Date(epochMillis));
  const part = (type: string) => parts.find(p => p.type === type)?.value ?? "";
  return date(part("year") + "-" + part("month") + "-" + part("day"));
}
export function object(value: unknown): Record<string, unknown> {
  check(value !== null && typeof value === "object" && !Array.isArray(value), "INVALID_OBJECT");
  return value as Record<string, unknown>;
}
export function exactKeys(value: Record<string, unknown>, keys: string[]): void {
  check(Object.keys(value).length === keys.length && keys.every(k => Object.prototype.hasOwnProperty.call(value, k)),
    "INVALID_FIELDS");
}
export function command(raw: unknown): Command {
  const v = object(raw);
  const common = ["hotelId", "propertyId", "operationId", "kind", "eventDate", "postingDate", "recognitionDate"];
  const base = { hotelId: id(v.hotelId), propertyId: id(v.propertyId), operationId: id(v.operationId),
    eventDate: date(v.eventDate), postingDate: date(v.postingDate), recognitionDate: date(v.recognitionDate) };
  if (v.kind === "POST") {
    exactKeys(v, [...common, "sourceId", "sourceRevision"]);
    return { ...base, kind: "POST", sourceId: id(v.sourceId), sourceRevision: revision(v.sourceRevision) };
  }
  check(v.kind === "REVERSE", "INVALID_KIND");
  exactKeys(v, [...common, "originalEventId", "reason"]);
  check(typeof v.reason === "string" && v.reason.trim() === v.reason && v.reason.length >= 1 &&
    v.reason.length <= 300 && !/[\u0000-\u001f\u007f]/.test(v.reason), "INVALID_REASON");
  return { ...base, kind: "REVERSE", originalEventId: id(v.originalEventId), reason: v.reason };
}
export function balanced(raw: unknown): Line[] {
  check(Array.isArray(raw) && raw.length >= 2 && raw.length <= 32, "INVALID_LINES");
  let debit = 0n, credit = 0n;
  const lines = raw.map(v => {
    const x = object(v); exactKeys(x, ["accountId", "side", "paise"]);
    check(x.side === "DEBIT" || x.side === "CREDIT", "INVALID_SIDE");
    const line: Line = { accountId: id(x.accountId), side: x.side, paise: positive(x.paise) };
    if (line.side === "DEBIT") debit += BigInt(line.paise); else credit += BigInt(line.paise);
    return line;
  });
  check(debit === credit && debit > 0n && debit <= BigInt(MAX_PAISE), "UNBALANCED_OR_OVERFLOW");
  return lines.sort((a,b) => (a.accountId < b.accountId ? -1 : a.accountId > b.accountId ? 1 : 0)
    || (a.side < b.side ? -1 : a.side > b.side ? 1 : 0) || a.paise - b.paise);
}
export function opposite(lines: readonly Line[]): Line[] {
  return balanced(lines.map(l => ({ ...l, side: l.side === "DEBIT" ? "CREDIT" : "DEBIT" })));
}
export function hash(value: unknown): string {
  return createHash("sha256").update(JSON.stringify(value), "utf8").digest("hex");
}
/** Keys are deterministic for the typed economic identity, not the mutable revision or retry ID. */
export function eventKey(c: Command): string {
  return hash([VERSION, c.hotelId, c.propertyId, c.kind, c.kind === "POST" ? c.sourceId : c.originalEventId]);
}
export function fingerprint(c: Command, actorId: string): string {
  return hash([VERSION, id(actorId), c.hotelId, c.propertyId, c.kind, c.operationId,
    c.eventDate, c.postingDate, c.recognitionDate,
    ...(c.kind === "POST" ? [c.sourceId, c.sourceRevision] : [c.originalEventId, c.reason])]);
}
