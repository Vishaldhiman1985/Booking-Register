/** INTERNAL DEMO-ONLY prototype. Not imported/exported by functions/src/index.ts. */
import { App } from "firebase-admin/app";
import { FieldPath, FieldValue, Firestore, Timestamp, Transaction, getFirestore } from "firebase-admin/firestore";
import { createHmac, randomBytes, timingSafeEqual } from "node:crypto";
import { VERSION, Command, Scope, Line, balanced, check, command, date, eventKey, fingerprint,
  id, positive, revision, opposite, object, exactKeys, hash } from "./financeContract";

const PROJECT = "demo-booking-register";
function demoOnly(app: App): void {
  check(app.options.projectId === PROJECT && process.env.GCLOUD_PROJECT === PROJECT &&
    /^(127\.0\.0\.1|localhost):8080$/.test(process.env.FIRESTORE_EMULATOR_HOST ?? "") &&
    !process.env.GOOGLE_APPLICATION_CREDENTIALS && !process.env.FIREBASE_TOKEN,
    "DEMO_EMULATOR_ONLY");
}
type Permission = "READ" | "POST" | "REVERSE";
/** Test-only trusted actor context. A future callable must derive this from verified auth. */
export type FixtureActor = Readonly<{ uid: string }>;
type PageRequest = Scope & Readonly<{ start: string; end: string; limit: number }>;
type Cursor = { binding: string; lastDate: string; lastId: string };
type Event = Scope & {
  eventId: string; kind: "POST" | "REVERSE"; operationId: string; actorId: string;
  policyVersion: string; sourceId: string; sourceRevision: number;
  eventDate: string; postingDate: string; recognitionDate: string;
  originalEventId: string | null; reason: string | null; lines: Line[];
};

export class DemoFinanceRepository {
  private readonly db: Firestore;
  private readonly cursorKey = randomBytes(32);
  constructor(private readonly app: App) {
    demoOnly(app);
    this.db = getFirestore(app);
  }
  private account(s: Scope) { return this.db.collection("hotelAccounts").doc(s.hotelId); }
  private hotel(s: Scope) { return this.db.collection("hotels").doc(s.hotelId); }
  private property(s: Scope) { return this.hotel(s).collection("financeProperties").doc(s.propertyId); }
  private async authorize(tx: Transaction, s: Scope, actor: FixtureActor | null, permission: Permission) {
    check(actor !== null, "ACCESS_DENIED");
    const uid = id(actor.uid);
    const account = this.account(s);
    const [a,m,p,g] = await tx.getAll(account, account.collection("members").doc(uid),
      this.hotel(s).collection("managedProperties").doc(s.propertyId),
      account.collection("financeGrants").doc(uid).collection("properties").doc(s.propertyId));
    const now = Date.now();
    const validUntil = (v: unknown) => v instanceof Timestamp && v.toMillis() > now;
    check(a.exists && ["TRIALING","ACTIVE"].includes(a.get("status")) && validUntil(a.get("accessUntil")) &&
      m.exists && m.get("uid") === uid && m.get("active") === true &&
      ["OWNER","MANAGER"].includes(m.get("role")) &&
      p.exists && p.get("hotelRemoteId") === s.hotelId && p.get("isDeleted") === false &&
      g.exists && g.get("uid") === uid && g.get("hotelId") === s.hotelId &&
      g.get("propertyId") === s.propertyId && g.get("active") === true &&
      validUntil(g.get("expiresAt")) && Array.isArray(g.get("permissions")) &&
      g.get("permissions").includes(permission), "ACCESS_DENIED");
    return uid;
  }
  private scope(s: Scope): Scope { return { hotelId: id(s.hotelId), propertyId: id(s.propertyId) }; }
  private verifyEvent(data: unknown, s: Scope, key: string): Event {
    const e = object(data);
    check(e.hotelId === s.hotelId && e.propertyId === s.propertyId && e.eventId === key &&
      e.policyVersion === VERSION, "CORRUPT_EVENT");
    id(e.operationId); id(e.actorId); id(e.sourceId); revision(e.sourceRevision);
    date(e.eventDate); date(e.postingDate); date(e.recognitionDate);
    check(e.kind === "POST" || e.kind === "REVERSE", "CORRUPT_EVENT");
    if (e.kind === "POST") check(e.originalEventId === null && e.reason === null, "CORRUPT_EVENT");
    else { id(e.originalEventId); check(typeof e.reason === "string" && e.reason.length > 0, "CORRUPT_EVENT"); }
    balanced(e.lines);
    const c: Command = e.kind === "POST"
      ? { ...s, kind: "POST", operationId: id(e.operationId), sourceId: id(e.sourceId),
          sourceRevision: revision(e.sourceRevision), eventDate: date(e.eventDate), postingDate: date(e.postingDate),
          recognitionDate: date(e.recognitionDate) }
      : { ...s, kind: "REVERSE", operationId: id(e.operationId), originalEventId: id(e.originalEventId),
          reason: e.reason as string, eventDate: date(e.eventDate), postingDate: date(e.postingDate),
          recognitionDate: date(e.recognitionDate) };
    check(eventKey(c) === key, "CORRUPT_EVENT");
    // Return only defined contract fields, no hidden document metadata.
    return { ...s, eventId: key, kind: c.kind, operationId: c.operationId, actorId: id(e.actorId),
      policyVersion: VERSION, sourceId: id(e.sourceId), sourceRevision: revision(e.sourceRevision),
      eventDate: c.eventDate, postingDate: c.postingDate, recognitionDate: c.recognitionDate,
      originalEventId: c.kind === "REVERSE" ? c.originalEventId : null,
      reason: c.kind === "REVERSE" ? c.reason : null, lines: balanced(e.lines) };
  }
  async submit(actor: FixtureActor | null, raw: unknown): Promise<{ eventId: string; replay: boolean }> {
    demoOnly(this.app);
    const c = command(raw), s = this.scope(c), key = eventKey(c);
    const prop = this.property(s), events = prop.collection("events");
    const opRef = this.hotel(s).collection("financeOperations").doc(c.operationId);
    const eventRef = events.doc(key);
    return this.db.runTransaction(async tx => {
      const uid = await this.authorize(tx, s, actor, c.kind === "POST" ? "POST" : "REVERSE");
      const digest = fingerprint(c, uid);
      const [op, existing] = await tx.getAll(opRef, eventRef);
      if (op.exists) {
        check(op.get("hotelId") === s.hotelId && op.get("propertyId") === s.propertyId &&
          op.get("fingerprint") === digest && op.get("eventId") === key && existing.exists, "OPERATION_CONFLICT");
        const event = this.verifyEvent(existing.data(), s, key);
        check(event.operationId === c.operationId && event.actorId === uid, "CORRUPT_EVENT");
        return { eventId: key, replay: true };
      }
      check(!existing.exists, "DUPLICATE_EVENT");
      const period = await tx.get(prop.collection("periods").doc(c.postingDate.slice(0,7)));
      check(period.exists && period.get("hotelId") === s.hotelId && period.get("propertyId") === s.propertyId &&
        period.get("month") === c.postingDate.slice(0,7) && period.get("status") === "OPEN", "PERIOD_CLOSED_OR_MISSING");
      let lines: Line[], sourceId: string, sourceRevision: number;
      let reversalGuard: FirebaseFirestore.DocumentReference | null = null;
      if (c.kind === "POST") {
        const source = await tx.get(prop.collection("fixtureSources").doc(c.sourceId));
        check(source.exists && source.get("hotelId") === s.hotelId && source.get("propertyId") === s.propertyId &&
          source.get("sourceId") === c.sourceId && source.get("kind") === "SYNTHETIC" &&
          source.get("active") === true && source.get("revision") === c.sourceRevision, "SOURCE_CONFLICT");
        // No arbitrary user journal. Only this fixed synthetic server mapping is supported.
        const amount = positive(source.get("paise"));
        lines = balanced([{ accountId: "fixture-debit", side: "DEBIT", paise: amount },
          { accountId: "fixture-credit", side: "CREDIT", paise: amount }]);
        sourceId = c.sourceId; sourceRevision = c.sourceRevision;
      } else {
        reversalGuard = prop.collection("reversalGuards").doc(c.originalEventId);
        const [target, guard] = await tx.getAll(events.doc(c.originalEventId), reversalGuard);
        check(target.exists && !guard.exists, "REVERSAL_CONFLICT");
        const original = this.verifyEvent(target.data(), s, c.originalEventId);
        check(original.kind === "POST" && c.postingDate >= original.postingDate, "INVALID_REVERSAL");
        lines = opposite(original.lines);
        sourceId = original.sourceId; sourceRevision = original.sourceRevision;
      }
      const event: Event = { ...s, eventId: key, kind: c.kind, operationId: c.operationId, actorId: uid,
        policyVersion: VERSION, sourceId, sourceRevision, eventDate: c.eventDate, postingDate: c.postingDate,
        recognitionDate: c.recognitionDate, originalEventId: c.kind === "REVERSE" ? c.originalEventId : null,
        reason: c.kind === "REVERSE" ? c.reason : null, lines };
      // All reads occur before these creates. Never update or delete an existing event.
      tx.create(eventRef, { ...event, createdAt: FieldValue.serverTimestamp() });
      tx.create(opRef, { ...s, eventId: key, fingerprint: digest, createdAt: FieldValue.serverTimestamp() });
      if (reversalGuard) tx.create(reversalGuard, { ...s, eventId: key, createdAt: FieldValue.serverTimestamp() });
      return { eventId: key, replay: false };
    });
  }
  private sign(c: Cursor): string {
    const payload = Buffer.from(JSON.stringify(c)).toString("base64url");
    return payload + "." + createHmac("sha256", this.cursorKey).update(payload).digest("base64url");
  }
  private parseCursor(token: string, binding: string): Cursor {
    check(typeof token === "string" && token.length <= 1024 && /^[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+$/.test(token), "INVALID_CURSOR");
    const [payload, mac] = token.split(".");
    const actual = Buffer.from(mac, "base64url");
    const expected = createHmac("sha256", this.cursorKey).update(payload).digest();
    check(actual.length === expected.length && timingSafeEqual(actual, expected), "INVALID_CURSOR");
    const c = object(JSON.parse(Buffer.from(payload,"base64url").toString("utf8")));
    exactKeys(c, ["binding","lastDate","lastId"]);
    check(c.binding === binding, "INVALID_CURSOR");
    return { binding, lastDate: date(c.lastDate), lastId: id(c.lastId) };
  }
  /** Read-only transaction gives a page snapshot. Separate pages do not share a snapshot. */
  async read(actor: FixtureActor | null, raw: unknown, token: string | null = null) {
    demoOnly(this.app);
    const x = object(raw); exactKeys(x, ["hotelId","propertyId","start","end","limit"]);
    const q: PageRequest = { hotelId: id(x.hotelId), propertyId: id(x.propertyId), start: date(x.start),
      end: date(x.end), limit: positive(x.limit) };
    check(q.start < q.end && q.limit <= 100, "INVALID_WINDOW");
    const s = this.scope(q);
    return this.db.runTransaction(async tx => {
      const uid = await this.authorize(tx, s, actor, "READ");
      const binding = hash([VERSION, uid, q.hotelId, q.propertyId, q.start, q.end, q.limit]);
      const cursor = token === null ? null : this.parseCursor(token, binding);
      let query = this.property(s).collection("events").where("postingDate",">=",q.start)
        .where("postingDate","<",q.end).orderBy("postingDate").orderBy(FieldPath.documentId()).limit(q.limit + 1);
      if (cursor) query = query.startAfter(cursor.lastDate, cursor.lastId);
      const snapshot = await tx.get(query);
      const docs = snapshot.docs.slice(0,q.limit);
      const observations = docs.map(d => this.verifyEvent(d.data(),s,d.id));
      const hasMore = snapshot.size > q.limit;
      const last = observations[observations.length - 1];
      return { observations, nextCursor: hasMore ? this.sign({ binding,lastDate:last.postingDate,lastId:last.eventId }) : null,
        completeLedgerWindow: token === null && !hasMore, historicalCoverage: false,
        freshness: "SERVER_PAGE" as const };
    });
  }
}
