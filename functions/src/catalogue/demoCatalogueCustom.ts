/** Demo-only organization reference records; no operational catalogue or finance writes. */
import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { createHash } from "node:crypto";
import { getFirestore, Timestamp, FieldValue, Transaction, DocumentSnapshot } from "firebase-admin/firestore";
import { HttpsError, onCall } from "firebase-functions/v2/https";
import { id, object, exactKeys } from "../finance/financeContract";
import { demoOnly } from "./demoCatalogueBoundary";

const VERSION = "finance-reference-v1";
const units = new Set(["kg","gram","litre","ml","piece","packet","box","bottle","dozen",
  "bag","roll","set","pair","carton","ream","service"]);
type Group = { kind: "CUSTOM_GROUP"; name: string; active: boolean };
type Item = { kind: "CUSTOM_ITEM"; name: string; active: boolean; groupId: string; stockUnit: string;
  purchaseUnit: string; aliases: string[] };
type Value = Group | Item;
type Scope = { hotelId: string; customId: string };
type Save = Scope & { action: "SAVE"; operationId: string; expectedRevision: number; reason: string; value: Value };
type Command = (Scope & { action: "READ" }) | Save;
type Row = Scope & { revision: number; operationId: string; actorId: string; reason: string; value: Value };
type SeedRow = { id: string; name: string; categoryId?: string };
type Seed = { groups: SeedRow[]; items: SeedRow[]; historicalItems: SeedRow[] };
let seed: Seed | undefined;

function invalid(): never { throw new HttpsError("invalid-argument","Invalid catalogue request."); }
function deny(): never { throw new HttpsError("permission-denied","Catalogue access denied."); }
function corrupt(): never { throw new HttpsError("failed-precondition","Catalogue record requires review."); }
function conflict(): never { throw new HttpsError("already-exists","Catalogue identity or operation conflict."); }
function sha(value: unknown): string { return createHash("sha256").update(JSON.stringify(value)).digest("hex"); }
export function normalized(s: string): string { return s.toLowerCase().replace(/[^\p{L}\p{M}\p{N}]+/gu," ").trim(); }
function text(v: unknown, max: number): string {
  if (typeof v !== "string" || v.length < 1 || v.length > max || v.trim() !== v ||
      /[\u0000-\u001f\u007f-\u009f]/u.test(v)) invalid();
  return v;
}
function name(v: unknown): string { const s = text(v,100); if (!normalized(s)) invalid(); return s; }
function customId(v: unknown): string {
  const s = id(v); if (!/^custom_[a-z0-9][a-z0-9_-]{0,79}$/.test(s)) invalid(); return s;
}
function master(): Seed {
  if (!seed) {
    const s = JSON.parse(readFileSync(resolve(__dirname,"../../../app/src/main/assets/catalogue/purchase-master.json"),"utf8"));
    if (s.version !== VERSION || s.groups.length !== 28 || s.items.length !== 1318 ||
        s.historicalItems.length !== 19) corrupt();
    seed = {groups:s.groups,items:s.items,historicalItems:s.historicalItems};
  }
  return seed;
}
function value(raw: unknown): Value {
  const v = object(raw);
  if (typeof v.active !== "boolean") invalid();
  const n = name(v.name);
  if (v.kind === "CUSTOM_GROUP") {
    exactKeys(v,["kind","name","active"]);
    return {kind:v.kind,name:n,active:v.active};
  }
  exactKeys(v,["kind","name","active","groupId","stockUnit","purchaseUnit","aliases"]);
  if (v.kind !== "CUSTOM_ITEM" || typeof v.stockUnit !== "string" || typeof v.purchaseUnit !== "string" ||
      !units.has(v.stockUnit) || !units.has(v.purchaseUnit) ||
      (v.stockUnit === "service") !== (v.purchaseUnit === "service") ||
      !Array.isArray(v.aliases) || v.aliases.length > 20) invalid();
  const aliases = v.aliases.map(name);
  if (new Set(aliases.map(normalized)).size !== aliases.length) invalid();
  return {kind:v.kind,name:n,active:v.active,groupId:id(v.groupId),
    stockUnit:v.stockUnit,purchaseUnit:v.purchaseUnit,aliases};
}
function parse(raw: unknown): Command {
  try {
    const v = object(raw), scope = {hotelId:id(v.hotelId),customId:customId(v.customId)};
    if ([...master().groups,...master().items,...master().historicalItems].some(r=>r.id===scope.customId)) invalid();
    const keys = ["hotelId","customId","action"];
    if(v.action==="READ") { exactKeys(v,keys);return {...scope,action:"READ"}; }
    exactKeys(v,[...keys,"operationId","expectedRevision","reason","value"]);
    if(v.action!=="SAVE" || typeof v.expectedRevision!=="number" ||
      !Number.isSafeInteger(v.expectedRevision) || Object.is(v.expectedRevision,-0) ||
      v.expectedRevision<0 || v.expectedRevision>=Number.MAX_SAFE_INTEGER) invalid();
    return {...scope,action:"SAVE",operationId:id(v.operationId),expectedRevision:v.expectedRevision,
      reason:text(v.reason,300),value:value(v.value)};
  } catch(e) { if(e instanceof HttpsError) throw e;invalid(); }
}
export async function authorizeOrganization(tx: Transaction, hotelId: string, uid: string) {
  const account=getFirestore().doc("hotelAccounts/"+hotelId);
  const [a,m,g]=await tx.getAll(account,account.collection("members").doc(uid),
    account.collection("catalogueGrants").doc(uid));
  const now=Date.now(), valid=(v:unknown)=>v instanceof Timestamp && v.toMillis()>now;
  if(!a.exists || !["ACTIVE","TRIALING"].includes(a.get("status")) || !valid(a.get("accessUntil")) ||
    !m.exists || m.get("uid")!==uid || m.get("active")!==true || m.get("role")!=="OWNER" ||
    !g.exists || g.get("uid")!==uid || g.get("hotelId")!==hotelId || g.get("active")!==true ||
    !valid(g.get("expiresAt")) || !Array.isArray(g.get("permissions")) || !g.get("permissions").includes("MANAGE")) deny();
}
export function storedCustom(doc:DocumentSnapshot,s:Scope):Row {
  const v=doc.data();
  if(!v || v.hotelId!==s.hotelId || v.customId!==s.customId || v.seedVersion!==VERSION ||
    !Number.isSafeInteger(v.revision) || v.revision<1) corrupt();
  try { return {...s,revision:v.revision,operationId:id(v.operationId),actorId:id(v.actorId),
    reason:text(v.reason,300),value:value(v.value)}; } catch { corrupt(); }
}
function identity(v:Value):unknown[] {
  return v.kind==="CUSTOM_GROUP" ? [v.kind,v.name] : [v.kind,v.name,v.groupId,v.stockUnit];
}
function nameKey(v:Value):string {
  return sha([v.kind,v.kind==="CUSTOM_ITEM"?v.groupId:null,normalized(v.name)]);
}
function seedDuplicate(v:Value):boolean {
  const s=master(), rows=v.kind==="CUSTOM_GROUP"?s.groups:[...s.items,...s.historicalItems]
    .filter(r=>r.categoryId===v.groupId);
  return rows.some(r=>normalized(r.name)===normalized(v.name));
}
export const demoCatalogueCustom = onCall(async request=>{
  demoOnly();
  if(!request.auth) throw new HttpsError("unauthenticated","Sign in required.");
  let uid:string;
  try { uid=id(request.auth.uid); } catch { deny(); }
  const c=parse(request.data), db=getFirestore(), hotel=db.doc("hotels/"+c.hotelId);
  const records=hotel.collection("catalogueCustomRecords"), target=records.doc(c.customId);
  const scope={hotelId:c.hotelId,customId:c.customId};
  return db.runTransaction(async tx=>{
    await authorizeOrganization(tx,c.hotelId,uid);
    const current=await tx.get(target), old=current.exists?storedCustom(current,scope):null;
    if(c.action==="READ") return {record:old};
    const revision=c.expectedRevision+1, v=c.value;
    const op=hotel.collection("catalogueOperations").doc(c.operationId);
    const rev=target.collection("revisions").doc(String(revision));
    const guard=hotel.collection("catalogueCustomNames").doc(nameKey(v));
    const [operation,history,reservation]=await tx.getAll(op,rev,guard);
    const fingerprint=sha([VERSION,c,uid]);
    if(operation.exists) {
      if(operation.get("fingerprint")!==fingerprint || operation.get("targetId")!==c.customId ||
        operation.get("propertyId")!==null || operation.get("revision")!==revision) conflict();
      const previous=storedCustom(history,scope);
      if(!old || old.revision<revision || previous.revision!==revision ||
        previous.operationId!==c.operationId || previous.actorId!==uid || previous.reason!==c.reason ||
        sha(previous.value)!==sha(v)) corrupt();
      return {record:previous,replay:true};
    }
    if((old?.revision??0)!==c.expectedRevision) throw new HttpsError("aborted","Catalogue revision conflict.");
    if(history.exists) corrupt();
    if(old && sha(identity(old.value))!==sha(identity(v))) invalid();
    if(!old && !v.active) invalid();
    if(seedDuplicate(v)) conflict();
    if(reservation.exists && (reservation.get("customId")!==c.customId ||
      reservation.get("hotelId")!==c.hotelId)) conflict();
    if(old && !reservation.exists) corrupt();
    if(v.kind==="CUSTOM_ITEM" && !master().groups.some(g=>g.id===v.groupId)) {
      const group=await tx.get(records.doc(v.groupId));
      if(!group.exists) invalid();
      const parent=storedCustom(group,{hotelId:c.hotelId,customId:v.groupId});
      if(parent.value.kind!=="CUSTOM_GROUP" || (v.active && !parent.value.active)) invalid();
    }
    const record:Row={...scope,revision,operationId:c.operationId,actorId:uid,reason:c.reason,value:v};
    const data={...record,seedVersion:VERSION,changedAt:FieldValue.serverTimestamp()};
    tx.set(target,data);tx.create(rev,data);
    if(!reservation.exists) tx.create(guard,{hotelId:c.hotelId,customId:c.customId,createdAt:FieldValue.serverTimestamp()});
    tx.create(op,{fingerprint,targetId:c.customId,propertyId:null,revision,actorId:uid,changedAt:FieldValue.serverTimestamp()});
    return {record,replay:false};
  });
});
