import { initializeApp, deleteApp, FirebaseApp } from "firebase/app";
import { getAuth, connectAuthEmulator, createUserWithEmailAndPassword } from "firebase/auth";
import { getFunctions, connectFunctionsEmulator, httpsCallable } from "firebase/functions";
import { getFirestore as clientFirestore, connectFirestoreEmulator, doc, getDoc, setDoc } from "firebase/firestore";
import { initializeApp as adminInit, deleteApp as adminDelete, App } from "firebase-admin/app";
import { getFirestore, Timestamp, Firestore } from "firebase-admin/firestore";
import { beforeAll, afterAll, beforeEach, test, expect } from "vitest";
import { readFileSync } from "node:fs";
import { resolve } from "node:path";

const PROJECT = "demo-booking-register";
const apps: FirebaseApp[] = [];
let admin: App, db: Firestore, seq = 0;
const scope = {hotelId:"catalogue-fixture",propertyId:"p",categoryId:"HC02"};
const path = "hotels/catalogue-fixture/catalogueProperties/p/records/CATEGORY_HC02";
const until = () => Timestamp.fromMillis(Date.now() + 60_000);
const read = (extra: object = {}) => ({...scope, action:"READ", ...extra});
const save = (extra: object = {}) => ({...scope,action:"SAVE",operationId:"op",expectedRevision:0,
  activation:"OFF",reason:"Demo review",...extra});
function safety() {
  if (process.env.GCLOUD_PROJECT !== PROJECT ||
      !/^(127\.0\.0\.1|localhost):8080$/.test(process.env.FIRESTORE_EMULATOR_HOST ?? "") ||
      !/^(127\.0\.0\.1|localhost):9099$/.test(process.env.FIREBASE_AUTH_EMULATOR_HOST ?? ""))
    throw new Error("Demo emulator required");
}
async function client(role: string | null = "OWNER", permissions = ["READ","CONFIGURE"]) {
  const app = initializeApp({projectId:PROJECT, apiKey:"demo-api-key", authDomain:"localhost"}, "catalogue-client-"+(++seq));
  apps.push(app);
  const auth = getAuth(app);
  connectAuthEmulator(auth,"http://127.0.0.1:9099",{disableWarnings:true});
  let uid = "";
  if (role) {
    uid = (await createUserWithEmailAndPassword(auth,"catalogue-"+seq+"@example.test","password123")).user.uid;
    await db.doc("hotelAccounts/catalogue-fixture/members/"+uid).set({uid,role,active:true});
    await db.doc("hotelAccounts/catalogue-fixture/catalogueGrants/"+uid+"/properties/p")
      .set({uid,hotelId:"catalogue-fixture",propertyId:"p",active:true,expiresAt:until(),permissions});
  }
  const functions = getFunctions(app,"asia-south1");
  connectFunctionsEmulator(functions,"127.0.0.1",5001);
  return {uid, app, call: async (data: unknown) => (await httpsCallable(functions,"demoCatalogueCategory")(data)).data};
}
beforeAll(()=>{safety(); admin=adminInit({projectId:PROJECT},"catalogue-step3c");db=getFirestore(admin);});
beforeEach(async()=>{
  safety();
  const response=await fetch("http://"+process.env.FIRESTORE_EMULATOR_HOST+"/emulator/v1/projects/"+PROJECT+"/databases/(default)/documents",{method:"DELETE"});
  if(!response.ok) throw new Error("Emulator reset failed");
  await db.doc("hotelAccounts/catalogue-fixture").set({status:"ACTIVE",accessUntil:until()});
  for(const p of ["p","q"]) await db.doc("hotels/catalogue-fixture/managedProperties/"+p).set({hotelRemoteId:"catalogue-fixture",isDeleted:false});
},30000);
afterAll(async()=>{await Promise.all(apps.map(deleteApp));if(admin)await adminDelete(admin);});
test("actual Auth callable: seed categories, revision zero, exact validation",async()=>{
  const c=await client();
  const seed=JSON.parse(readFileSync(resolve(__dirname,"../../app/src/main/assets/catalogue/expense-master.json"),"utf8"));
  for(const category of seed.categories) expect(await c.call(read({categoryId:category.code})))
    .toMatchObject({record:{categoryId:category.code,revision:0,activation:"DEFAULT"}});
  await expect(c.call(read({categoryId:"HC99"}))).rejects.toMatchObject({code:"functions/invalid-argument"});
  await expect(c.call(save({actorId:"forged"}))).rejects.toMatchObject({code:"functions/invalid-argument"});
},30000);
test("unauthenticated, staff, missing grant and foreign scope are denied",async()=>{
  const anonymous=await client(null), staff=await client("STAFF"), owner=await client();
  await expect(anonymous.call(read())).rejects.toMatchObject({code:"functions/unauthenticated"});
  await expect(staff.call(read())).rejects.toMatchObject({code:"functions/permission-denied"});
  await expect(owner.call(read({propertyId:"q"}))).rejects.toMatchObject({code:"functions/permission-denied"});
  await expect(owner.call(read({hotelId:"other"}))).rejects.toMatchObject({code:"functions/permission-denied"});
});
test("read grant does not authorize save; expired and revoked grants deny replay",async()=>{
  const reader=await client("MANAGER",["READ"]), owner=await client();
  await expect(reader.call(save())).rejects.toMatchObject({code:"functions/permission-denied"});
  await owner.call(save());
  const grant=db.doc("hotelAccounts/catalogue-fixture/catalogueGrants/"+owner.uid+"/properties/p");
  await grant.update({expiresAt:Timestamp.fromMillis(Date.now()-1)});
  await expect(owner.call(save())).rejects.toMatchObject({code:"functions/permission-denied"});
  await grant.update({expiresAt:until(),active:false});
  await expect(owner.call(read())).rejects.toMatchObject({code:"functions/permission-denied"});
});
test("atomic revisions, exact replay, operation conflict and historical preservation",async()=>{
  const c=await client("MANAGER");
  expect(await c.call(save())).toMatchObject({record:{revision:1,activation:"OFF",actorId:c.uid},replay:false});
  expect(await c.call(save())).toMatchObject({record:{revision:1},replay:true});
  await expect(c.call(save({activation:"ON"}))).rejects.toMatchObject({code:"functions/already-exists"});
  await expect(c.call(save({operationId:"stale"}))).rejects.toMatchObject({code:"functions/aborted"});
  expect(await c.call(save({operationId:"op2",expectedRevision:1,activation:"ON"}))).toMatchObject({record:{revision:2},replay:false});
  expect((await db.doc(path+"/revisions/1").get()).get("activation")).toBe("OFF");
  expect((await db.doc(path).get()).get("activation")).toBe("ON");
  expect(await c.call(save())).toMatchObject({record:{revision:1,activation:"OFF"},replay:true});
  expect((await db.collection(path+"/revisions").get()).size).toBe(2);
});
test("concurrent edits commit at most one revision",async()=>{
  const c=await client();
  const results=await Promise.allSettled([c.call(save()),c.call(save({operationId:"op2",activation:"ON"}))]);
  expect(results.filter(r=>r.status==="fulfilled")).toHaveLength(1);
  expect(results.filter(r=>r.status==="rejected")).toHaveLength(1);
  expect((await db.collection(path+"/revisions").get()).size).toBe(1);
  expect((await db.collection("hotels/catalogue-fixture/catalogueOperations").get()).size).toBe(1);
});
test("owner cannot bypass callable via direct Firestore reads or writes",async()=>{
  const c=await client();
  await c.call(save());
  const firestore=clientFirestore(c.app);
  connectFirestoreEmulator(firestore,"127.0.0.1",8080);
  for(const target of [path,path+"/revisions/1","hotels/catalogue-fixture/catalogueOperations/op",
      "hotelAccounts/catalogue-fixture/catalogueGrants/"+c.uid+"/properties/p"]) {
    await expect(getDoc(doc(firestore,target))).rejects.toMatchObject({code:"permission-denied"});
    await expect(setDoc(doc(firestore,target),{active:true})).rejects.toMatchObject({code:"permission-denied"});
  }
},30000);
