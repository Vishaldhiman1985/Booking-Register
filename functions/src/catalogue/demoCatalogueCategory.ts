/** Step 3C first slice: authenticated demo-only category activation. Never deploy. */
import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { createHash } from "node:crypto";
import { getFirestore, FieldValue, Timestamp, Transaction, DocumentSnapshot } from "firebase-admin/firestore";
import { HttpsError, onCall } from "firebase-functions/v2/https";
import { id, object, exactKeys } from "../finance/financeContract";

const PROJECT = "demo-booking-register";
const VERSION = "finance-reference-v1";
const activation = ["DEFAULT", "ON", "OFF"] as const;
type Activation = typeof activation[number];
type Scope = { hotelId: string; propertyId: string; categoryId: string };
type Save = Scope & { action: "SAVE"; operationId: string; expectedRevision: number; reason: string; activation: Activation };
type Command = (Scope & { action: "READ" }) | Save;
type RecordValue = Scope & { revision: number; activation: Activation; operationId: string; actorId: string; reason: string };
function deny(): never { throw new HttpsError("permission-denied", "Catalogue access denied."); }
function invalid(): never { throw new HttpsError("invalid-argument", "Invalid catalogue request."); }
function corrupted(): never { throw new HttpsError("failed-precondition", "Catalogue record requires review."); }
function demoOnly(): void {
  if (process.env.FUNCTIONS_EMULATOR !== "true" || process.env.GCLOUD_PROJECT !== PROJECT ||
      !/^(127\.0\.0\.1|localhost):8080$/.test(process.env.FIRESTORE_EMULATOR_HOST ?? "") ||
      !/^(127\.0\.0\.1|localhost):9099$/.test(process.env.FIREBASE_AUTH_EMULATOR_HOST ?? "") ||
      process.env.GOOGLE_APPLICATION_CREDENTIALS || process.env.FIREBASE_TOKEN) {
    throw new HttpsError("failed-precondition", "Demo emulator only.");
  }
}
let seedCategories: Set<string> | undefined;
function categories(): Set<string> {
  // Use the original packaged asset, not an independently editable second master.
  if (!seedCategories) {
    const seed = JSON.parse(readFileSync(resolve(__dirname,
      "../../../app/src/main/assets/catalogue/expense-master.json"), "utf8"));
    const codes: unknown[] = seed.categories.map((c: {code: unknown}) => c.code);
    if (codes.length !== 18 || new Set(codes).size !== 18 ||
        !codes.every(c => typeof c === "string" && /^HC\d{2}$/.test(c))) {
      throw new HttpsError("failed-precondition", "Invalid catalogue seed.");
    }
    seedCategories = new Set(codes as string[]);
  }
  return seedCategories;
}
function parse(raw: unknown): Command {
  try {
    const v = object(raw);
    const scope = { hotelId: id(v.hotelId), propertyId: id(v.propertyId), categoryId: id(v.categoryId) };
    const keys = ["hotelId", "propertyId", "categoryId", "action"];
    if (!categories().has(scope.categoryId)) invalid();
    if (v.action === "READ") {
      exactKeys(v, keys);
      return { ...scope, action: "READ" };
    }
    exactKeys(v, [...keys, "operationId", "expectedRevision", "reason", "activation"]);
    if (v.action !== "SAVE" || typeof v.expectedRevision !== "number" ||
        !Number.isSafeInteger(v.expectedRevision) || Object.is(v.expectedRevision, -0) ||
        v.expectedRevision < 0 || v.expectedRevision >= Number.MAX_SAFE_INTEGER ||
        typeof v.reason !== "string" || v.reason !== v.reason.trim() ||
        v.reason.length < 1 || v.reason.length > 300 || /[\u0000-\u001f\u007f-\u009f]/.test(v.reason) ||
        !activation.includes(v.activation as Activation)) invalid();
    return { ...scope, action: "SAVE", operationId: id(v.operationId),
      expectedRevision: v.expectedRevision, reason: v.reason, activation: v.activation as Activation };
  } catch (e) {
    if (e instanceof HttpsError) throw e;
    invalid();
  }
}
async function authorize(tx: Transaction, s: Scope, uid: string, permission: "READ" | "CONFIGURE") {
  const db = getFirestore();
  const account = db.doc("hotelAccounts/" + s.hotelId);
  const [a, m, p, g] = await tx.getAll(account, account.collection("members").doc(uid),
    db.doc("hotels/" + s.hotelId + "/managedProperties/" + s.propertyId),
    account.collection("catalogueGrants").doc(uid).collection("properties").doc(s.propertyId));
  const now = Date.now();
  const valid = (v: unknown) => v instanceof Timestamp && v.toMillis() > now;
  if (!a.exists || !["ACTIVE", "TRIALING"].includes(a.get("status")) || !valid(a.get("accessUntil")) ||
      !m.exists || m.get("uid") !== uid || m.get("active") !== true || !["OWNER", "MANAGER"].includes(m.get("role")) ||
      !p.exists || p.get("hotelRemoteId") !== s.hotelId || p.get("isDeleted") !== false ||
      !g.exists || g.get("uid") !== uid || g.get("hotelId") !== s.hotelId ||
      g.get("propertyId") !== s.propertyId || g.get("active") !== true || !valid(g.get("expiresAt")) ||
      !Array.isArray(g.get("permissions")) || !g.get("permissions").includes(permission)) deny();
}
function stored(doc: DocumentSnapshot, s: Scope): RecordValue {
  const v = doc.data();
  if (!v || v.seedVersion !== VERSION || v.kind !== "CATEGORY" || v.hotelId !== s.hotelId ||
      v.propertyId !== s.propertyId || v.categoryId !== s.categoryId ||
      !Number.isSafeInteger(v.revision) || v.revision < 1 || !activation.includes(v.activation) ||
      typeof v.reason !== "string" || v.reason.length < 1 || v.reason.length > 300) corrupted();
  let operationId: string, actorId: string;
  try { operationId = id(v.operationId); actorId = id(v.actorId); } catch { corrupted(); }
  return { hotelId: s.hotelId, propertyId: s.propertyId, categoryId: s.categoryId,
    revision: v.revision, activation: v.activation, operationId, actorId, reason: v.reason };
}
function digest(c: Save, uid: string) {
  return createHash("sha256").update(JSON.stringify([VERSION, "CATEGORY", c.hotelId, c.propertyId,
    c.categoryId, c.operationId, c.expectedRevision, c.activation, c.reason, uid])).digest("hex");
}
export const demoCatalogueCategory = onCall(async request => {
  // No client-supplied actor, token fallback, or access before guard.
  demoOnly();
  if (!request.auth) throw new HttpsError("unauthenticated", "Sign in required.");
  let uid: string;
  try { uid = id(request.auth.uid); } catch { deny(); }
  const c = parse(request.data);
  const db = getFirestore();
  const hotel = db.doc("hotels/" + c.hotelId);
  const target = hotel.collection("catalogueProperties").doc(c.propertyId)
    .collection("records").doc("CATEGORY_" + c.categoryId);
  return db.runTransaction(async tx => {
    await authorize(tx, c, uid, c.action === "READ" ? "READ" : "CONFIGURE");
    const current = await tx.get(target);
    const scope = { hotelId: c.hotelId, propertyId: c.propertyId, categoryId: c.categoryId };
    const existing = current.exists ? stored(current, c) : null;
    if (c.action === "READ") return { record: existing ?? { ...scope, revision: 0, activation: "DEFAULT" } };
    const op = hotel.collection("catalogueOperations").doc(c.operationId);
    const operation = await tx.get(op);
    const fingerprint = digest(c, uid);
    const nextRevision = c.expectedRevision + 1;
    const revisionRef = target.collection("revisions").doc(String(nextRevision));
    const history = await tx.get(revisionRef);
    if (operation.exists) {
      if (operation.get("fingerprint") !== fingerprint || operation.get("revision") !== nextRevision ||
          operation.get("propertyId") !== c.propertyId || operation.get("targetId") !== target.id) {
        throw new HttpsError("already-exists", "Operation conflict.");
      }
      const previous = stored(history, c);
      if (!existing || existing.revision < nextRevision || previous.revision !== nextRevision ||
          previous.operationId !== c.operationId || previous.actorId !== uid ||
          previous.reason !== c.reason || previous.activation !== c.activation) corrupted();
      return { record: previous, replay: true };
    }
    if ((existing?.revision ?? 0) !== c.expectedRevision) {
      throw new HttpsError("aborted", "Catalogue revision conflict.");
    }
    if (history.exists) corrupted();
    const record: RecordValue = { ...scope, revision: nextRevision, activation: c.activation,
      operationId: c.operationId, actorId: uid, reason: c.reason };
    const persisted = { ...record, kind: "CATEGORY", seedVersion: VERSION, changedAt: FieldValue.serverTimestamp() };
    tx.set(target, persisted);
    tx.create(revisionRef, persisted);
    tx.create(op, { fingerprint, revision: nextRevision, propertyId: c.propertyId,
      targetId: target.id, actorId: uid, changedAt: FieldValue.serverTimestamp() });
    return { record, replay: false };
  });
});
