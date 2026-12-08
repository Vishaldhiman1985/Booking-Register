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
  return {uid, app, call: async (data: unknown, endpoint = "demoCatalogueCategory") => (await httpsCallable(functions,endpoint)(data)).data};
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

const customPath="hotels/catalogue-fixture/catalogueCustomRecords/";
const customGrant=(uid:string)=>db.doc("hotelAccounts/catalogue-fixture/catalogueGrants/"+uid);
async function manage(role="OWNER") {
  const c=await client(role);
  await customGrant(c.uid).set({uid:c.uid,hotelId:"catalogue-fixture",active:true,expiresAt:until(),permissions:["MANAGE"]});
  return c;
}
const groupValue={kind:"CUSTOM_GROUP",name:"Demo special group",active:true};
const itemValue={kind:"CUSTOM_ITEM",name:"Demo special item",active:true,groupId:"custom_group",
  stockUnit:"piece",purchaseUnit:"box",aliases:["Sample item"]};
const customSave=(extra:object={})=>({hotelId:"catalogue-fixture",customId:"custom_group",
  action:"SAVE",operationId:"custom-op",expectedRevision:0,reason:"Demo review",value:groupValue,...extra});
const customRead=(extra:object={})=>({hotelId:"catalogue-fixture",customId:"custom_group",action:"READ",...extra});
test("custom records require explicit active owner organization grant, even for read",async()=>{
  const owner=await client(),manager=await manage("MANAGER"),staff=await manage("STAFF"),valid=await manage();
  for(const c of [owner,manager,staff]) await expect(c.call(customRead(),"demoCatalogueCustom"))
    .rejects.toMatchObject({code:"functions/permission-denied"});
  await expect(valid.call(customRead({hotelId:"other"}),"demoCatalogueCustom"))
    .rejects.toMatchObject({code:"functions/permission-denied"});
  await valid.call(customSave(),"demoCatalogueCustom");
  await customGrant(valid.uid).update({active:false});
  await expect(valid.call(customSave(),"demoCatalogueCustom")).rejects.toMatchObject({code:"functions/permission-denied"});
});
test("custom group archive/reactivate and immutable name, historical replay",async()=>{
  const c=await manage(),call=(v:unknown)=>c.call(v,"demoCatalogueCustom");
  expect(await call(customRead())).toEqual({record:null});
  expect(await call(customSave())).toMatchObject({record:{revision:1,value:groupValue},replay:false});
  await expect(call(customSave({operationId:"rename",expectedRevision:1,value:{...groupValue,name:"Changed"}})))
    .rejects.toMatchObject({code:"functions/invalid-argument"});
  await call(customSave({operationId:"archive",expectedRevision:1,value:{...groupValue,active:false}}));
  expect(await call(customSave())).toMatchObject({record:{revision:1,value:groupValue},replay:true});
  await call(customSave({operationId:"restore",expectedRevision:2}));
  expect((await db.doc(customPath+"custom_group/revisions/2").get()).get("value.active")).toBe(false);
  expect(await call(customRead())).toMatchObject({record:{revision:3,value:{active:true}}});
});
test("normalized group name unique across concurrent writes and archived records; seed names reserved",async()=>{
  const c=await manage(),call=(v:unknown)=>c.call(v,"demoCatalogueCustom");
  await expect(call(customSave({value:{...groupValue,name:"GROCERY"}}))).rejects.toMatchObject({code:"functions/already-exists"});
  const both=await Promise.allSettled([call(customSave()),call(customSave({customId:"custom_second",operationId:"second",
    value:{...groupValue,name:"DEMO--special group"}}))]);
  expect(both.filter(x=>x.status==="fulfilled")).toHaveLength(1);
  const winner=(await db.collection(customPath.slice(0,-1)).get()).docs[0].id;
  const current=(await db.doc(customPath+winner).get()).get("value");
  await call(customSave({customId:winner,operationId:"archive-winner",expectedRevision:1,value:{...current,active:false}}));
  await expect(call(customSave({customId:"custom_third",operationId:"third"}))).rejects.toMatchObject({code:"functions/already-exists"});
});
test("custom item parent, stable identity, units, aliases, duplicate name and ID checks",async()=>{
  const c=await manage(),call=(v:unknown)=>c.call(v,"demoCatalogueCustom");
  const item=(extra:object={})=>customSave({customId:"custom_item",operationId:"item-op",value:itemValue,...extra});
  await expect(call(item())).rejects.toMatchObject({code:"functions/invalid-argument"});
  await call(customSave());
  await expect(call(item({value:{...itemValue,purchaseUnit:"service"}}))).rejects.toMatchObject({code:"functions/invalid-argument"});
  await expect(call(item({value:{...itemValue,aliases:["Test","TEST"]}}))).rejects.toMatchObject({code:"functions/invalid-argument"});
  await call(item());
  await expect(call(item({customId:"custom_other",operationId:"other-item"}))).rejects.toMatchObject({code:"functions/already-exists"});
  await expect(call(item({operationId:"unit-change",expectedRevision:1,value:{...itemValue,stockUnit:"kg"}})))
    .rejects.toMatchObject({code:"functions/invalid-argument"});
  await expect(call(item({customId:"custom_group",operationId:"collision",expectedRevision:1})))
    .rejects.toMatchObject({code:"functions/invalid-argument"});
  await call(item({operationId:"purchase-change",expectedRevision:1,value:{...itemValue,purchaseUnit:"packet"}}));
  await call(customSave({operationId:"archive-parent",expectedRevision:1,value:{...groupValue,active:false}}));
  await expect(call(item({customId:"custom_new",operationId:"new-item",value:{...itemValue,name:"New item"}})))
    .rejects.toMatchObject({code:"functions/invalid-argument"});
  await call(item({operationId:"archive-child",expectedRevision:2,value:{...itemValue,purchaseUnit:"packet",active:false}}));
  expect((await db.doc(customPath+"custom_item/revisions/1").get()).get("value.purchaseUnit")).toBe("box");
});
test("organization operation IDs cannot replay across category and custom endpoints",async()=>{
  const c=await manage();
  await c.call(save());
  await expect(c.call(customSave({operationId:"op"}),"demoCatalogueCustom")).rejects.toMatchObject({code:"functions/already-exists"});
  await c.call(customSave(),"demoCatalogueCustom");
  await expect(c.call(save({operationId:"custom-op",expectedRevision:1}))).rejects.toMatchObject({code:"functions/already-exists"});
});
test("direct custom record, revision, uniqueness guard and organization grant access denied",async()=>{
  const c=await manage();
  await c.call(customSave(),"demoCatalogueCustom");
  const keys=(await db.collection("hotels/catalogue-fixture/catalogueCustomNames").get()).docs;
  const fs=clientFirestore(c.app);connectFirestoreEmulator(fs,"127.0.0.1",8080);
  for(const p of [customPath+"custom_group",customPath+"custom_group/revisions/1",keys[0].ref.path,customGrant(c.uid).path]){
    await expect(getDoc(doc(fs,p))).rejects.toMatchObject({code:"permission-denied"});
    await expect(setDoc(doc(fs,p),{active:true})).rejects.toMatchObject({code:"permission-denied"});
  }
},30000);

const prefScope={hotelId:"catalogue-fixture",propertyId:"p",kind:"ITEM",targetId:"rice"};
const prefRead=(extra:object={})=>({...prefScope,action:"READ",...extra});
const itemPref={activation:"ON",purchaseUnit:"bag",stockOwner:"Kitchen"};
const prefSave=(extra:object={})=>({...prefScope,action:"SAVE",operationId:"pref-op",expectedRevision:0,
  reason:"Demo review",preference:itemPref,...extra});
test("property item defaults, exact revisions and sibling property isolation",async()=>{
  const c=await client("MANAGER"),call=(v:unknown)=>c.call(v,"demoCataloguePreference");
  expect(await call(prefRead())).toMatchObject({record:{revision:0,preference:{activation:"DEFAULT",purchaseUnit:"kg",stockOwner:"Kitchen"}},physicalSelectable:true});
  expect(await call(prefSave())).toMatchObject({record:{revision:1,preference:itemPref},replay:false});
  expect(await call(prefSave())).toMatchObject({record:{revision:1},replay:true});
  await expect(call(prefSave({preference:{...itemPref,activation:"OFF"}}))).rejects.toMatchObject({code:"functions/already-exists"});
  await expect(call(prefRead({propertyId:"q"}))).rejects.toMatchObject({code:"functions/permission-denied"});
  await db.doc("hotelAccounts/catalogue-fixture/catalogueGrants/"+c.uid+"/properties/q")
    .set({uid:c.uid,hotelId:"catalogue-fixture",propertyId:"q",active:true,expiresAt:until(),permissions:["READ"]});
  expect(await call(prefRead({propertyId:"q"}))).toMatchObject({record:{revision:0,preference:{purchaseUnit:"kg"}}});
  await expect(call(prefSave({propertyId:"q",operationId:"other"}))).rejects.toMatchObject({code:"functions/permission-denied"});
});
test("property group OFF masks explicit item ON without deleting item history",async()=>{
  const c=await client(),call=(v:unknown)=>c.call(v,"demoCataloguePreference");
  await call(prefSave());
  await call(prefSave({kind:"GROUP",targetId:"grocery",operationId:"group-off",preference:{activation:"OFF"}}));
  expect(await call(prefRead())).toMatchObject({record:{revision:1,preference:{activation:"ON"}},effectiveActive:false,physicalSelectable:false});
  await call(prefSave({kind:"GROUP",targetId:"grocery",operationId:"group-default",expectedRevision:1,preference:{activation:"DEFAULT"}}));
  expect(await call(prefRead())).toMatchObject({physicalSelectable:true});
});
test("service cannot become physical and exact legacy unit conflicts remain quarantined",async()=>{
  const c=await client(),call=(v:unknown)=>c.call(v,"demoCataloguePreference");
  const seed=JSON.parse(readFileSync(resolve(__dirname,"../../app/src/main/assets/catalogue/purchase-master.json"),"utf8"));
  const service=seed.items.find((i:{unit:string})=>i.unit==="service").id;
  expect(await call(prefRead({targetId:service}))).toMatchObject({physicalSelectable:false});
  await expect(call(prefSave({targetId:service}))).rejects.toMatchObject({code:"functions/invalid-argument"});
  expect(await call(prefRead({targetId:"master_0942"}))).toMatchObject({unitReview:true,physicalSelectable:false});
  await expect(call(prefSave({targetId:"master_0942"}))).rejects.toMatchObject({code:"functions/failed-precondition"});
  await expect(call(prefSave({preference:{...itemPref,purchaseUnit:"service"}}))).rejects.toMatchObject({code:"functions/invalid-argument"});
  await expect(call(prefRead({targetId:"not-found"}))).rejects.toMatchObject({code:"functions/not-found"});
});
test("archived custom group masks active item; property override cannot revive parent",async()=>{
  const c=await manage(),custom=(v:unknown)=>c.call(v,"demoCatalogueCustom"),call=(v:unknown)=>c.call(v,"demoCataloguePreference");
  await custom(customSave());
  await custom(customSave({customId:"custom_item",operationId:"custom-item",value:itemValue}));
  await call(prefSave({targetId:"custom_item"}));
  expect(await call(prefRead({targetId:"custom_item"}))).toMatchObject({physicalSelectable:true});
  await custom(customSave({operationId:"archive-parent",expectedRevision:1,value:{...groupValue,active:false}}));
  await call(prefSave({kind:"GROUP",targetId:"custom_group",operationId:"parent-on",preference:{activation:"ON"}}));
  expect(await call(prefRead({targetId:"custom_item"}))).toMatchObject({effectiveActive:false,physicalSelectable:false});
  expect(await call(prefSave({targetId:"custom_item"}))).toMatchObject({replay:true});
});
test("preference operations share org guard and direct records remain inaccessible",async()=>{
  const c=await client(),call=(v:unknown)=>c.call(v,"demoCataloguePreference");
  await c.call(save());
  await expect(call(prefSave({operationId:"op"}))).rejects.toMatchObject({code:"functions/already-exists"});
  await call(prefSave());
  const fs=clientFirestore(c.app);connectFirestoreEmulator(fs,"127.0.0.1",8080);
  const p="hotels/catalogue-fixture/catalogueProperties/p/records/ITEM_rice";
  for(const target of [p,p+"/revisions/1"]){
    await expect(getDoc(doc(fs,target))).rejects.toMatchObject({code:"permission-denied"});
    await expect(setDoc(doc(fs,target),{active:true})).rejects.toMatchObject({code:"permission-denied"});
  }
});

const typeScope={hotelId:"catalogue-fixture",propertyId:"p",kind:"TYPE",targetId:"HE0201"};
const typeRead=(extra:object={})=>({...typeScope,action:"READ",...extra});
const typePref={activation:"ON",classification:"VARIABLE",department:"Kitchen",stockable:true,groupIds:["grocery"]};
const typeSave=(extra:object={})=>({...typeScope,action:"SAVE",operationId:"type-op",expectedRevision:0,
  reason:"Demo type configuration",preference:typePref,...extra});
test("type defaults preserve approved stock links and require classification review",async()=>{
  const c=await client("MANAGER"),call=(v:unknown)=>c.call(v,"demoCataloguePreference");
  expect(await call(typeRead())).toMatchObject({record:{revision:0,preference:{classification:"REVIEW_REQUIRED",department:"Kitchen",stockable:true}},physicalSelectable:true});
  expect(await call(typeSave())).toMatchObject({record:{revision:1,preference:typePref},replay:false});
  expect(await call(typeSave())).toMatchObject({replay:true});
  await expect(call(typeSave({preference:{...typePref,classification:"UNKNOWN"}}))).rejects.toMatchObject({code:"functions/invalid-argument"});
  await expect(call(typeRead({targetId:"HE9999"}))).rejects.toMatchObject({code:"functions/not-found"});
});
test("category off masks type on; manpower never becomes a vendor expense",async()=>{
  const c=await client(),call=(v:unknown)=>c.call(v,"demoCataloguePreference");
  await call(typeSave());
  await c.call(save());
  expect(await call(typeRead())).toMatchObject({effectiveActive:false,vendorExpenseSelectable:false,physicalSelectable:false});
  expect(await call(typeRead({targetId:"HE0101"}))).toMatchObject({vendorExpenseSelectable:false});
});
test("stockable writes require a valid active physical witness and never guess empty bar stock",async()=>{
  const c=await client(),call=(v:unknown)=>c.call(v,"demoCataloguePreference");
  expect(await call(typeRead({targetId:"HE0203"}))).toMatchObject({stockReview:true,physicalSelectable:false});
  await expect(call(typeSave({preference:{...typePref,groupIds:["services"]}}))).rejects.toMatchObject({code:"functions/failed-precondition"});
  await expect(call(typeSave({preference:{...typePref,groupIds:[]}}))).rejects.toMatchObject({code:"functions/failed-precondition"});
  await call(prefSave({kind:"GROUP",targetId:"grocery",operationId:"group-off",preference:{activation:"OFF"}}));
  await expect(call(typeSave())).rejects.toMatchObject({code:"functions/failed-precondition"});
  await call(typeSave({preference:{...typePref,stockable:false,classification:"FIXED"}}));
  expect(await call(typeRead())).toMatchObject({record:{preference:{stockable:false,classification:"FIXED"}},physicalSelectable:false});
});
test("custom physical group supports stockable type; archive masks it without rewriting history",async()=>{
  const c=await manage(),custom=(v:unknown)=>c.call(v,"demoCatalogueCustom"),call=(v:unknown)=>c.call(v,"demoCataloguePreference");
  await custom(customSave());
  await custom(customSave({customId:"custom_item",operationId:"custom-item",value:itemValue}));
  const p={...typePref,groupIds:["custom_group"]};
  await call(typeSave({preference:p}));
  expect(await call(typeRead())).toMatchObject({physicalSelectable:true});
  await custom(customSave({operationId:"archive-parent",expectedRevision:1,value:{...groupValue,active:false}}));
  expect(await call(typeRead())).toMatchObject({physicalSelectable:false,stockReview:true,record:{revision:1,preference:p}});
  expect(await call(typeSave({preference:p}))).toMatchObject({replay:true});
});
test("fuel types retain only approved legacy garden fuel item identities",async()=>{
  const {fuelAllows}=await import("../src/catalogue/demoCatalogueTypePolicy");
  expect(fuelAllows("HE0604",{id:"fuel_diesel",categoryId:"fuel"})).toBe(false);
  expect(fuelAllows("HE0605",{id:"fuel_lpg_refill",categoryId:"fuel"})).toBe(false);
  expect(fuelAllows("HE0606",{id:"master_1126",categoryId:"garden"})).toBe(true);
  expect(fuelAllows("HE0610",{id:"ordinary-garden",categoryId:"garden"})).toBe(false);
  expect(fuelAllows("HE0201",{id:"ordinary-garden",categoryId:"garden"})).toBe(true);
});

const pageScope={hotelId:"catalogue-fixture",propertyId:"p",action:"PROPERTY_OVERRIDES",limit:1,afterId:null};
test("bounded property override pages are sparse, ordered and scoped",async()=>{
  const c=await client(),call=(v:unknown)=>c.call(v,"demoCataloguePage");
  expect(await call(pageScope)).toMatchObject({rows:[],nextAfterId:null,propertyId:"p",snapshotAcrossPages:false});
  await c.call(save());
  await c.call(prefSave(),"demoCataloguePreference");
  const first=await call(pageScope) as {rows:{kind:string;targetId:string}[];nextAfterId:string|null};
  expect(first.rows).toHaveLength(1);expect(first.rows[0].kind).toBe("CATEGORY");
  expect(first.nextAfterId).toBe("CATEGORY_HC02");
  expect(await call({...pageScope,afterId:first.nextAfterId})).toMatchObject({rows:[{kind:"ITEM",targetId:"rice"}],nextAfterId:null});
  await expect(call({...pageScope,limit:101})).rejects.toMatchObject({code:"functions/invalid-argument"});
  await expect(call({...pageScope,propertyId:"q"})).rejects.toMatchObject({code:"functions/permission-denied"});
  await expect(call({...pageScope,propertyId:"ALL"})).rejects.toMatchObject({code:"functions/invalid-argument"});
});
test("numeric immutable property history pages retain revision 10 and enforce fresh grants",async()=>{
  const c=await client(),call=(v:unknown)=>c.call(v,"demoCataloguePage");
  for(let i=0;i<11;i++)await c.call(save({operationId:"r"+i,expectedRevision:i,activation:i%2===0?"OFF":"ON"}));
  const request={hotelId:"catalogue-fixture",propertyId:"p",action:"PROPERTY_HISTORY",kind:"CATEGORY",targetId:"HC02",limit:2,afterRevision:8};
  expect(await call(request)).toMatchObject({currentRevision:11,rows:[{record:{revision:9,activation:"OFF"}},{record:{revision:10,activation:"ON"}}],nextAfterRevision:10});
  expect(await call({...request,afterRevision:10})).toMatchObject({rows:[{record:{revision:11}}],nextAfterRevision:null});
  await db.doc("hotelAccounts/catalogue-fixture/catalogueGrants/"+c.uid+"/properties/p").update({active:false});
  await expect(call({...request,afterRevision:10})).rejects.toMatchObject({code:"functions/permission-denied"});
});
test("organization custom overview and property custom scope use separate grants",async()=>{
  const owner=await manage(),reader=await client("MANAGER",["READ"]);
  await owner.call(customSave(),"demoCatalogueCustom");
  await owner.call(customSave({customId:"custom_item",operationId:"item-page",value:itemValue}),"demoCatalogueCustom");
  const org={hotelId:"catalogue-fixture",action:"ORGANIZATION_CUSTOM",limit:1,afterId:null};
  expect(await owner.call(org,"demoCataloguePage")).toMatchObject({rows:[{targetId:"custom_group"}],nextAfterId:"custom_group"});
  await expect(reader.call(org,"demoCataloguePage")).rejects.toMatchObject({code:"functions/permission-denied"});
  const property={...org,action:"PROPERTY_CUSTOM",propertyId:"p",afterId:"custom_group"};
  expect(await reader.call(property,"demoCataloguePage")).toMatchObject({rows:[{targetId:"custom_item"}],nextAfterId:null,propertyId:"p"});
  await expect(reader.call({...property,hotelId:"foreign"},"demoCataloguePage")).rejects.toMatchObject({code:"functions/permission-denied"});
});
test("custom audit history is bounded and fails closed on missing immutable revision",async()=>{
  const c=await manage(),call=(v:unknown)=>c.call(v,"demoCataloguePage");
  await c.call(customSave(),"demoCatalogueCustom");
  await c.call(customSave({operationId:"archive",expectedRevision:1,value:{...groupValue,active:false}}),"demoCatalogueCustom");
  const req={hotelId:"catalogue-fixture",action:"CUSTOM_HISTORY",targetId:"custom_group",limit:1,afterRevision:0};
  const first=await call(req) as {rows:{changedAtMillis:number}[]};
  expect(Number.isSafeInteger(first.rows[0].changedAtMillis)).toBe(true);
  expect(first).toMatchObject({rows:[{record:{revision:1,value:groupValue}}],nextAfterRevision:1});
  expect(await call({...req,afterRevision:1})).toMatchObject({rows:[{record:{revision:2,value:{active:false}}}],nextAfterRevision:null});
  await db.doc(customPath+"custom_group/revisions/1").delete();
  await expect(call(req)).rejects.toMatchObject({code:"functions/failed-precondition"});
});
