import { App, initializeApp, deleteApp } from "firebase-admin/app";
import { getFirestore, Timestamp, Firestore } from "firebase-admin/firestore";
import { afterAll, beforeAll, beforeEach, describe, expect, test } from "vitest";
import { DemoFinanceRepository } from "../src/finance/demoFinanceRepository";

const PROJECT = "demo-booking-register";
let app: App, db: Firestore, repo: DemoFinanceRepository;
const actor = {uid:"owner"};
const manager = {uid:"manager"};
const scope = {hotelId:"hotel-a",propertyId:"p"};
const property = "hotels/hotel-a/financeProperties/p";
const eventPath = property + "/events";
const opPath = "hotels/hotel-a/financeOperations";
const date = "2030-04-01";
const later = "2030-04-02";
const validUntil = () => Timestamp.fromMillis(Date.now()+86_400_000);
const command = (overrides: Record<string,unknown> = {}) => ({...scope,kind:"POST",operationId:"op",
  sourceId:"s",sourceRevision:1,eventDate:date,postingDate:date,recognitionDate:date,...overrides});
const reverse = (originalEventId:string, overrides: Record<string,unknown> = {}) => ({...scope,
  kind:"REVERSE",operationId:"reverse",originalEventId,reason:"Synthetic correction",
  eventDate:later,postingDate:later,recognitionDate:later,...overrides});
const window = (overrides: Record<string,unknown> = {}) => ({...scope,start:date,end:"2030-05-01",limit:10,...overrides});
const grantPath = (uid:string,p="p") => "hotelAccounts/hotel-a/financeGrants/"+uid+"/properties/"+p;
async function grant(uid:string,p="p",permissions=["READ","POST","REVERSE"]) {
  await db.doc(grantPath(uid,p)).set({uid,hotelId:"hotel-a",propertyId:p,active:true,expiresAt:validUntil(),permissions});
}
async function source(id:string,p="p",amount=10000) {
  await db.doc("hotels/hotel-a/financeProperties/"+p+"/fixtureSources/"+id)
    .set({hotelId:"hotel-a",propertyId:p,sourceId:id,kind:"SYNTHETIC",active:true,revision:1,paise:amount});
}
async function seedProperty(p:string) {
  await db.doc("hotels/hotel-a/managedProperties/"+p).set({hotelRemoteId:"hotel-a",isDeleted:false});
  await db.doc("hotels/hotel-a/financeProperties/"+p+"/periods/2030-04")
    .set({hotelId:"hotel-a",propertyId:p,month:"2030-04",status:"OPEN"});
}
async function count(path:string) { return (await db.collection(path).get()).size; }
async function empty() {
  expect(await count(eventPath)).toBe(0); expect(await count(opPath)).toBe(0);
  expect(await count(property+"/reversalGuards")).toBe(0);
}
function safety() {
  if(process.env.GCLOUD_PROJECT!==PROJECT || !/^(127\.0\.0\.1|localhost):8080$/.test(process.env.FIRESTORE_EMULATOR_HOST??""))
    throw new Error("DEMO_EMULATOR_ONLY");
}
describe("Step 2E demo-only Firestore finance repository", () => {
  beforeAll(() => { safety(); app=initializeApp({projectId:PROJECT},"finance-step2e"); db=getFirestore(app); repo=new DemoFinanceRepository(app); });
  afterAll(async()=>{if(app) await deleteApp(app);});
  beforeEach(async()=>{
    safety();
    const result=await fetch("http://"+process.env.FIRESTORE_EMULATOR_HOST+"/emulator/v1/projects/"+PROJECT+"/databases/(default)/documents",{method:"DELETE"});
    if(!result.ok) throw new Error("Emulator reset failed");
    await db.doc("hotelAccounts/hotel-a").set({status:"ACTIVE",accessUntil:validUntil()});
    for(const [uid,role] of [["owner","OWNER"],["manager","MANAGER"],["staff","STAFF"],["unknown","UNKNOWN"]]) {
      await db.doc("hotelAccounts/hotel-a/members/"+uid).set({uid,active:true,role});
      await grant(uid);
    }
    await seedProperty("p"); await seedProperty("q"); await source("s"); await source("s","q");
  },30000);

  test("server-built posting and exact replay, no duplicate artifacts",async()=>{
    const a=await repo.submit(actor,command());
    expect(a.replay).toBe(false);
    expect(await repo.submit(actor,command())).toEqual({eventId:a.eventId,replay:true});
    const e=(await db.doc(eventPath+"/"+a.eventId).get()).data()!;
    expect(e.actorId).toBe("owner"); expect(e.lines).toEqual([
      {accountId:"fixture-credit",side:"CREDIT",paise:10000},{accountId:"fixture-debit",side:"DEBIT",paise:10000}]);
    expect(e.createdAt).toBeInstanceOf(Timestamp);
    expect(await count(eventPath)).toBe(1); expect(await count(opPath)).toBe(1);
    expect((await repo.read(actor,window())).completeLedgerWindow).toBe(true);
  },30000);
  test("manager with explicit grant can post; arbitrary lines cannot be submitted",async()=>{
    await expect(repo.submit(manager,command({lines:[]}))).rejects.toThrow("INVALID_FIELDS"); await empty();
    await expect(repo.submit(manager,command())).resolves.toMatchObject({replay:false});
  },30000);
  test("missing auth, staff, unknown role, foreign hotel and ungranted property denied",async()=>{
    for(const [who,c] of [[null,command()],[{uid:"staff"},command()],[{uid:"unknown"},command()],
      [{uid:"outsider"},command()],[actor,command({hotelId:"hotel-b"})],[actor,command({propertyId:"q"})]] as const)
      await expect(repo.submit(who,c)).rejects.toThrow("ACCESS_DENIED");
    await expect(repo.submit(actor,command({propertyId:"ALL"}))).rejects.toThrow("INVALID_ID"); await empty();
  },30000);
  test("inactive and expired accounts, members, grants, deleted or foreign property deny",async()=>{
    const cases:[string,Record<string,unknown>,Record<string,unknown>][]=[
      ["hotelAccounts/hotel-a",{accessUntil:Timestamp.fromMillis(0)},{accessUntil:validUntil()}],
      ["hotelAccounts/hotel-a",{status:"SUSPENDED"},{status:"ACTIVE"}],
      ["hotelAccounts/hotel-a/members/owner",{active:false},{active:true}],
      [grantPath("owner"),{active:false},{active:true}],
      [grantPath("owner"),{expiresAt:Timestamp.fromMillis(0)},{expiresAt:validUntil()}],
      ["hotels/hotel-a/managedProperties/p",{isDeleted:true},{isDeleted:false}],
      ["hotels/hotel-a/managedProperties/p",{hotelRemoteId:"other"},{hotelRemoteId:"hotel-a"}],
    ];
    for(const [path,bad,restore] of cases) {
      await db.doc(path).update(bad); await expect(repo.submit(actor,command())).rejects.toThrow("ACCESS_DENIED");
      await db.doc(path).update(restore);
    }
    await db.doc(grantPath("owner")).delete();
    await expect(repo.submit(actor,command())).rejects.toThrow("ACCESS_DENIED"); await empty();
  },30000);
  test("permissions distinct; replay requires fresh authorization",async()=>{
    await grant("owner","p",["READ"]);
    await expect(repo.submit(actor,command())).rejects.toThrow("ACCESS_DENIED");
    await grant("owner"); await repo.submit(actor,command());
    await db.doc(grantPath("owner")).update({active:false});
    await expect(repo.submit(actor,command())).rejects.toThrow("ACCESS_DENIED");
    await expect(repo.read(actor,window())).rejects.toThrow("ACCESS_DENIED");
    expect(await count(eventPath)).toBe(1);
  },30000);
  test("stale revision, cross-property source, missing and invalid amounts leave no artifacts",async()=>{
    await expect(repo.submit(actor,command({sourceRevision:2}))).rejects.toThrow("SOURCE_CONFLICT");
    await expect(repo.submit(actor,command({sourceId:"missing"}))).rejects.toThrow("SOURCE_CONFLICT");
    const ref=db.doc(property+"/fixtureSources/s");
    await ref.update({propertyId:"q"});
    await expect(repo.submit(actor,command())).rejects.toThrow("SOURCE_CONFLICT");
    await ref.update({propertyId:"p",paise:1.5});
    await expect(repo.submit(actor,command())).rejects.toThrow("INVALID_PAISE");
    await ref.update({paise:Number.MAX_SAFE_INTEGER+1});
    await expect(repo.submit(actor,command())).rejects.toThrow("INVALID_PAISE"); await empty();
  },30000);
  test("closed or missing period denies and does not consume operation id",async()=>{
    const period=db.doc(property+"/periods/2030-04");
    await period.update({status:"CLOSED"});
    await expect(repo.submit(actor,command())).rejects.toThrow("PERIOD_CLOSED_OR_MISSING");
    await period.delete();
    await expect(repo.submit(actor,command())).rejects.toThrow("PERIOD_CLOSED_OR_MISSING"); await empty();
    await seedProperty("p");
    await expect(repo.submit(actor,command())).resolves.toMatchObject({replay:false});
  },30000);
  test("changed payload and duplicate event and cross-property operation reuse reject",async()=>{
    await repo.submit(actor,command());
    await expect(repo.submit(actor,command({recognitionDate:later}))).rejects.toThrow("OPERATION_CONFLICT");
    await expect(repo.submit(manager,command())).rejects.toThrow("OPERATION_CONFLICT");
    await expect(repo.submit(actor,command({operationId:"new"}))).rejects.toThrow("DUPLICATE_EVENT");
    await grant("owner","q");
    await expect(repo.submit(actor,command({propertyId:"q"}))).rejects.toThrow("OPERATION_CONFLICT");
    expect(await count(eventPath)).toBe(1); expect(await count(opPath)).toBe(1);
    expect(await count("hotels/hotel-a/financeProperties/q/events")).toBe(0);
  },30000);
  test("simultaneous exact retries produce one economic event",async()=>{
    const values=await Promise.all([repo.submit(actor,command()),repo.submit(actor,command())]);
    expect(values[0].eventId).toBe(values[1].eventId);
    expect(values.filter(x=>!x.replay)).toHaveLength(1);
    expect(await count(eventPath)).toBe(1); expect(await count(opPath)).toBe(1);
  },30000);
  test("simultaneous different operations for one source cannot double post",async()=>{
    const result=await Promise.allSettled([repo.submit(actor,command()),repo.submit(actor,command({operationId:"other"}))]);
    expect(result.filter(x=>x.status==="fulfilled")).toHaveLength(1);
    expect(await count(eventPath)).toBe(1); expect(await count(opPath)).toBe(1);
  },30000);
  test("full reversal uses original lines, preserves original and rejects partial or duplicate",async()=>{
    const original=await repo.submit(actor,command());
    const ref=db.doc(eventPath+"/"+original.eventId);
    const before=(await ref.get()).data();
    await expect(repo.submit(actor,reverse(original.eventId,{paise:1}))).rejects.toThrow("INVALID_FIELDS");
    const correction=await repo.submit(actor,reverse(original.eventId));
    const after=(await db.doc(eventPath+"/"+correction.eventId).get()).data()!;
    expect(after.originalEventId).toBe(original.eventId);
    expect(after.lines).toEqual([{accountId:"fixture-credit",side:"DEBIT",paise:10000},
      {accountId:"fixture-debit",side:"CREDIT",paise:10000}]);
    expect((await ref.get()).data()).toEqual(before);
    expect((await repo.submit(actor,reverse(original.eventId))).replay).toBe(true);
    await expect(repo.submit(actor,reverse(original.eventId,{operationId:"second"}))).rejects.toThrow();
    await expect(repo.submit(actor,reverse(correction.eventId,{operationId:"third"}))).rejects.toThrow("INVALID_REVERSAL");
    expect(await count(eventPath)).toBe(2); expect(await count(opPath)).toBe(2);
    expect(await count(property+"/reversalGuards")).toBe(1);
  },30000);
  test("wrong-scope and closed-period reversal and missing reverse permission reject",async()=>{
    const a=await repo.submit(actor,command()); await grant("owner","q");
    await expect(repo.submit(actor,reverse(a.eventId,{propertyId:"q"}))).rejects.toThrow("REVERSAL_CONFLICT");
    await grant("owner","p",["READ","POST"]);
    await expect(repo.submit(actor,reverse(a.eventId))).rejects.toThrow("ACCESS_DENIED");
    await grant("owner"); await db.doc(property+"/periods/2030-04").update({status:"CLOSED"});
    await expect(repo.submit(actor,reverse(a.eventId))).rejects.toThrow("PERIOD_CLOSED_OR_MISSING");
    expect(await count(eventPath)).toBe(1); expect(await count(opPath)).toBe(1);
    expect(await count(property+"/reversalGuards")).toBe(0);
  },30000);
  test("two concurrent reversals cannot both succeed",async()=>{
    const a=await repo.submit(actor,command());
    const result=await Promise.allSettled([repo.submit(actor,reverse(a.eventId)),repo.submit(actor,reverse(a.eventId,{operationId:"other"}))]);
    expect(result.filter(x=>x.status==="fulfilled")).toHaveLength(1);
    expect(await count(eventPath)).toBe(2); expect(await count(opPath)).toBe(2);
    expect(await count(property+"/reversalGuards")).toBe(1);
  },30000);
  test("bounded read, stable cursor, half-open dates and no false historical coverage",async()=>{
    await source("t"); await source("u");
    await repo.submit(actor,command());
    await repo.submit(actor,command({sourceId:"t",operationId:"op2"}));
    await repo.submit(actor,command({sourceId:"u",operationId:"op3",postingDate:later}));
    const q=window({end:later,limit:1});
    const first=await repo.read(actor,q);
    expect(first.observations).toHaveLength(1); expect(first.nextCursor).not.toBeNull();
    expect(first.completeLedgerWindow).toBe(false); expect(first.historicalCoverage).toBe(false);
    const second=await repo.read(actor,q,first.nextCursor);
    expect(second.observations).toHaveLength(1);
    expect(second.observations[0].eventId).not.toBe(first.observations[0].eventId);
    expect(second.nextCursor).toBeNull(); expect(second.completeLedgerWindow).toBe(false);
    await expect(repo.read(actor,q,first.nextCursor+"x")).rejects.toThrow("INVALID_CURSOR");
    await expect(repo.read(actor,window({end:later,limit:2}),first.nextCursor)).rejects.toThrow("INVALID_CURSOR");
    await expect(repo.read(manager,q,first.nextCursor)).rejects.toThrow("INVALID_CURSOR");
    await grant("owner","q");
    await expect(repo.read(actor,{...q,propertyId:"q"},first.nextCursor)).rejects.toThrow("INVALID_CURSOR");
    expect((await repo.read(actor,window({limit:100}))).observations).toHaveLength(3);
    await expect(repo.read(actor,window({limit:101}))).rejects.toThrow("INVALID_WINDOW");
    await db.doc(grantPath("owner")).update({active:false});
    await expect(repo.read(actor,q,first.nextCursor)).rejects.toThrow("ACCESS_DENIED");
  },30000);
  test("different project is rejected before Firestore access",async()=>{
    const other=initializeApp({projectId:"demo-unrelated"},"finance-guard");
    try { expect(()=>new DemoFinanceRepository(other)).toThrow("DEMO_EMULATOR_ONLY"); }
    finally { await deleteApp(other); }
  });
});
