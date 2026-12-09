import { initializeApp,deleteApp,FirebaseApp } from "firebase/app";
import { getAuth,connectAuthEmulator,createUserWithEmailAndPassword } from "firebase/auth";
import { getFunctions,connectFunctionsEmulator,httpsCallable } from "firebase/functions";
import { getFirestore as clientFirestore,connectFirestoreEmulator,doc,getDoc,setDoc } from "firebase/firestore";
import { initializeApp as adminInit,deleteApp as adminDelete,App } from "firebase-admin/app";
import { getFirestore,Timestamp,Firestore } from "firebase-admin/firestore";
import { beforeAll,beforeEach,afterAll,test,expect } from "vitest";

const PROJECT="demo-booking-register", hotel="vendor-fixture", property="p";
const scope={hotelId:hotel,propertyId:property,vendorId:"vendor_one"};
const path="hotels/"+hotel+"/vendorProperties/p/vendors/vendor_one";
const apps:FirebaseApp[]=[];
let admin:App,db:Firestore,seq=0;
const until=()=>Timestamp.fromMillis(Date.now()+120_000);
const profile={name:"Synthetic supplier",contactPerson:"",mobile:"",alternateMobile:"",email:"",
  address:"",state:"",gstStatus:"REGISTERED",gstin:"02ABCDE1234F1Z5",pan:"ABCDE1234F",
  creditDays:null,notes:"Restricted sample",typeCodes:["HE0201"]};
function safety(){
  if(process.env.GCLOUD_PROJECT!==PROJECT ||
    !/^(127\.0\.0\.1|localhost):8080$/.test(process.env.FIRESTORE_EMULATOR_HOST??"") ||
    !/^(127\.0\.0\.1|localhost):9099$/.test(process.env.FIREBASE_AUTH_EMULATOR_HOST??"") ||
    process.env.GOOGLE_APPLICATION_CREDENTIALS || process.env.FIREBASE_TOKEN)throw new Error("Demo emulator required");
}
const grant=(uid:string)=>db.doc("hotelAccounts/"+hotel+"/vendorGrants/"+uid+"/properties/p");
async function client(role:string|null="OWNER",permissions=["READ","TAX"]){
  const app=initializeApp({projectId:PROJECT,apiKey:"demo-api-key",authDomain:"localhost"},"vendor-client-"+(++seq));
  apps.push(app);const auth=getAuth(app);
  connectAuthEmulator(auth,"http://127.0.0.1:9099",{disableWarnings:true});
  let uid="";
  if(role){
    uid=(await createUserWithEmailAndPassword(auth,"vendor-"+seq+"@example.test","password123")).user.uid;
    await db.doc("hotelAccounts/"+hotel+"/members/"+uid).set({uid,role,active:true});
    await grant(uid).set({uid,hotelId:hotel,propertyId:property,active:true,expiresAt:until(),permissions});
  }
  const f=getFunctions(app,"asia-south1");connectFunctionsEmulator(f,"127.0.0.1",5001);
  return {uid,app,call:async(extra:object={})=>(await httpsCallable(f,"demoVendorRead")({...scope,...extra})).data,
    save:async(data:object)=>(await httpsCallable(f,"demoVendorSave")(data)).data,
    page:async(data:object)=>(await httpsCallable(f,"demoVendorPage")(data)).data,
    lifecycle:async(data:object)=>(await httpsCallable(f,"demoVendorLifecycle")(data)).data,
    search:async(data:object)=>(await httpsCallable(f,"demoVendorSearch")(data)).data,
    opening:async(data:object)=>(await httpsCallable(f,"demoVendorOpening")(data)).data,
    recurring:async(data:object)=>(await httpsCallable(f,"demoRecurringDraft")(data)).data,
    recurringLifecycle:async(data:object)=>(await httpsCallable(f,"demoRecurringLifecycle")(data)).data,
    recurringSuccessor:async(data:object)=>(await httpsCallable(f,"demoRecurringSuccessor")(data)).data,
    recurringPage:async(data:object)=>(await httpsCallable(f,"demoRecurringPage")(data)).data};
}
beforeAll(()=>{safety();admin=adminInit({projectId:PROJECT},"vendor-step4c");db=getFirestore(admin);});
beforeEach(async()=>{
  safety();
  const r=await fetch("http://"+process.env.FIRESTORE_EMULATOR_HOST+"/emulator/v1/projects/"+PROJECT+"/databases/(default)/documents",{method:"DELETE"});
  if(!r.ok)throw new Error("Emulator reset failed");
  await db.doc("hotelAccounts/"+hotel).set({status:"ACTIVE",accessUntil:until()});
  for(const p of ["p","q"])await db.doc("hotels/"+hotel+"/managedProperties/"+p).set({hotelRemoteId:hotel,isDeleted:false});
  await db.doc(path).set({...scope,version:"vendor-v1",revision:1,archived:false,profile});
},30000);
afterAll(async()=>{await Promise.all(apps.map(deleteApp));if(admin)await adminDelete(admin);});
test("authorized point read returns scoped record and missing remains null",async()=>{
  const c=await client();
  expect(await c.call()).toMatchObject({record:{...scope,revision:1,profile,taxRestricted:false}});
  expect(await c.call({vendorId:"vendor_missing"})).toEqual({record:null});
  await expect(c.call({uid:"forged"})).rejects.toMatchObject({code:"functions/invalid-argument"});
  await expect(c.call({propertyId:"ALL"})).rejects.toMatchObject({code:"functions/invalid-argument"});
});
test("no tax grant redacts identifiers and notes without changing registration status",async()=>{
  const c=await client("MANAGER",["READ"]);
  const response=await c.call() as {record:{profile:Record<string,unknown>;taxRestricted:boolean}};
  expect(response.record.taxRestricted).toBe(true);
  expect(response.record.profile.gstStatus).toBe("REGISTERED");
  for(const k of ["gstin","pan","notes"])expect(response.record.profile).not.toHaveProperty(k);
  expect(JSON.stringify(response)).not.toContain(profile.gstin);
  expect(JSON.stringify(response)).not.toContain(profile.pan);
});
test("anonymous staff missing grant foreign property and non-read grant denied",async()=>{
  const anon=await client(null),staff=await client("STAFF"),owner=await client(),manager=await client("MANAGER",["MANAGE","TAX"]);
  await expect(anon.call()).rejects.toMatchObject({code:"functions/unauthenticated"});
  await expect(staff.call()).rejects.toMatchObject({code:"functions/permission-denied"});
  await expect(manager.call()).rejects.toMatchObject({code:"functions/permission-denied"});
  await expect(owner.call({propertyId:"q"})).rejects.toMatchObject({code:"functions/permission-denied"});
  await expect(owner.call({hotelId:"foreign"})).rejects.toMatchObject({code:"functions/permission-denied"});
  await grant(owner.uid).delete();
  await expect(owner.call()).rejects.toMatchObject({code:"functions/permission-denied"});
},30000);
test("fresh grants membership property and account are checked each read",async()=>{
  const c=await client();
  await c.call();
  await grant(c.uid).update({expiresAt:Timestamp.fromMillis(Date.now()-1)});
  await expect(c.call()).rejects.toMatchObject({code:"functions/permission-denied"});
  await grant(c.uid).update({expiresAt:until(),active:false});
  await expect(c.call()).rejects.toMatchObject({code:"functions/permission-denied"});
  await grant(c.uid).update({active:true});
  const p=db.doc("hotels/"+hotel+"/managedProperties/p");
  await p.update({isDeleted:true});
  await expect(c.call()).rejects.toMatchObject({code:"functions/permission-denied"});
  await p.update({isDeleted:false});
  const m=db.doc("hotelAccounts/"+hotel+"/members/"+c.uid);
  await m.update({active:false});
  await expect(c.call()).rejects.toMatchObject({code:"functions/permission-denied"});
  await m.update({active:true});
  await db.doc("hotelAccounts/"+hotel).update({accessUntil:Timestamp.fromMillis(Date.now()-1)});
  await expect(c.call()).rejects.toMatchObject({code:"functions/permission-denied"});
},30000);
test("malformed stored scope or profile fails closed",async()=>{
  const c=await client();
  await db.doc(path).update({propertyId:"q"});
  await expect(c.call()).rejects.toMatchObject({code:"functions/failed-precondition"});
  await db.doc(path).update({propertyId:"p","profile.typeCodes":["HE0101"]});
  await expect(c.call()).rejects.toMatchObject({code:"functions/failed-precondition"});
});
test("existing rules deny direct vendor record history and grant access",async()=>{
  const c=await client();
  const fs=clientFirestore(c.app);connectFirestoreEmulator(fs,"127.0.0.1",8080);
  for(const target of [path,path+"/revisions/1","hotels/"+hotel+"/vendorOperations/op",grant(c.uid).path]){
    await expect(getDoc(doc(fs,target))).rejects.toMatchObject({code:"permission-denied"});
    await expect(setDoc(doc(fs,target),{active:true})).rejects.toMatchObject({code:"permission-denied"});
  }
},30000);


// Mutation fixtures start empty; old point-read fixture is intentionally not a migrated registry.
const command=(extra:object={})=>({...scope,action:"SAVE",expectedRevision:0,operationId:"create",
  reason:"",review:null,profile,...extra});
const mutationClient=async()=>{
  await db.doc(path).delete();
  return client("OWNER",["READ","MANAGE","TAX"]);
};
const candidateCheck=(vendorId:string,value=profile)=>({...scope,vendorId,action:"CHECK",expectedRevision:0,profile:value});
test("vendor save persists identity and immutable revisions; exact replay and stale writes",async()=>{
  const c=await mutationClient();
  expect(await c.save(command())).toMatchObject({record:{revision:1,profile},replay:false});
  expect(await c.save(command())).toMatchObject({record:{revision:1},replay:true});
  await expect(c.save(command({profile:{...profile,name:"Changed"}}))).rejects.toMatchObject({code:"functions/already-exists"});
  await expect(c.save(command({operationId:"stale"}))).rejects.toMatchObject({code:"functions/aborted"});
  expect(await c.save(command({operationId:"edit",expectedRevision:1,reason:"Rename vendor",
    profile:{...profile,name:"Renamed"}}))).toMatchObject({record:{revision:2,profile:{name:"Renamed"}}});
  expect((await db.doc(path+"/revisions/1").get()).get("profile.name")).toBe(profile.name);
  expect(await c.save(command())).toMatchObject({record:{revision:1,profile},replay:true});
  expect((await db.collection(path+"/revisions").get()).size).toBe(2);
});
test("full-profile write and duplicate probes require all separate grants; revoked replay denied",async()=>{
  const c=await mutationClient(),reader=await client("MANAGER",["READ","MANAGE"]);
  await expect(reader.save(command())).rejects.toMatchObject({code:"functions/permission-denied"});
  await expect(reader.save(candidateCheck("vendor_two"))).rejects.toMatchObject({code:"functions/permission-denied"});
  await c.save(command());
  await grant(c.uid).update({active:false});
  await expect(c.save(command())).rejects.toMatchObject({code:"functions/permission-denied"});
});
test("duplicate review is exact and stale candidate revision is rejected",async()=>{
  const c=await mutationClient();
  await c.save(command());
  const second=command({vendorId:"vendor_two",operationId:"second"});
  await expect(c.save(second)).rejects.toMatchObject({code:"functions/failed-precondition"});
  const first=await c.save(candidateCheck("vendor_two")) as {candidates:unknown[]};
  expect(first.candidates).toEqual([{vendorId:"vendor_one",revision:1,archived:false}]);
  await c.save(command({expectedRevision:1,operationId:"rename",reason:"Update vendor",
    profile:{...profile,name:"Changed"}}));
  await expect(c.save({...second,review:{candidates:first.candidates,reason:"Reviewed vendor"}}))
    .rejects.toMatchObject({code:"functions/failed-precondition"});
  const fresh=await c.save(candidateCheck("vendor_two")) as {candidates:unknown[]};
  expect(await c.save({...second,review:{candidates:fresh.candidates,reason:"Distinct suppliers"}}))
    .toMatchObject({record:{vendorId:"vendor_two",revision:1},replay:false});
});
test("concurrent registrations with duplicate identity cannot both bypass review",async()=>{
  const c=await mutationClient();
  const r=await Promise.allSettled([c.save(command()),c.save(command({vendorId:"vendor_two",operationId:"second"}))]);
  expect(r.filter(x=>x.status==="fulfilled")).toHaveLength(1);
  expect(r.filter(x=>x.status==="rejected")).toHaveLength(1);
  expect((await db.collection("hotels/"+hotel+"/vendorProperties/p/vendors").get()).size).toBe(1);
},30000);
test("assignment rejects disabled parent and HC01, failed save leaves operation reusable",async()=>{
  const c=await mutationClient();
  const cat=db.doc("hotels/"+hotel+"/catalogueProperties/p/records/CATEGORY_HC02");
  await cat.set({hotelId:hotel,propertyId:"p",categoryId:"HC02",seedVersion:"finance-reference-v1",
    kind:"CATEGORY",revision:1,activation:"OFF",operationId:"cat-op",actorId:c.uid,reason:"Demo off"});
  await expect(c.save(command())).rejects.toMatchObject({code:"functions/failed-precondition"});
  await expect(c.save(command({profile:{...profile,typeCodes:["HE0101"]}}))).rejects.toMatchObject({code:"functions/invalid-argument"});
  expect((await db.doc(path).get()).exists).toBe(false);
  await cat.delete();
  expect(await c.save(command())).toMatchObject({record:{revision:1},replay:false});
});
test("unindexed preexisting records block implicit initialization; foreign writes denied",async()=>{
  const c=await client("OWNER",["READ","MANAGE","TAX"]);
  await expect(c.save(command({vendorId:"vendor_two"}))).rejects.toMatchObject({code:"functions/failed-precondition"});
  await expect(c.save(command({propertyId:"q"}))).rejects.toMatchObject({code:"functions/permission-denied"});
  await expect(c.save(command({actorId:"forged"}))).rejects.toMatchObject({code:"functions/invalid-argument"});
});

const listPage=(extra:object={})=>({hotelId:hotel,propertyId:property,action:"LIST",limit:1,after:null,archived:null,...extra});
const historyPage=(extra:object={})=>({...scope,action:"HISTORY",limit:1,before:null,...extra});
test("vendor list is bounded deterministic and redacts restricted fields",async()=>{
  const writer=await mutationClient();
  await writer.save(command());
  await writer.save(command({vendorId:"vendor_two",operationId:"second",
    profile:{...profile,name:"Another supplier",gstStatus:"UNKNOWN",gstin:"",pan:""}}));
  const reader=await client("MANAGER",["READ"]);
  const page=await reader.page(listPage()) as {records:{vendorId:string;profile:object}[];next:string};
  expect(page.records).toHaveLength(1);
  expect(page.records[0].vendorId).toBe("vendor_one");
  expect(page.records[0].profile).not.toHaveProperty("gstin");
  expect(page.next).toBe("vendor_one");
  expect(await reader.page(listPage({after:page.next}))).toMatchObject({records:[{vendorId:"vendor_two"}],next:null});
  expect(await reader.page(listPage({archived:true}))).toEqual({records:[],next:null});
  await expect(reader.page(listPage({limit:101}))).rejects.toMatchObject({code:"functions/invalid-argument"});
});
test("vendor history pages preserve descending immutable snapshots and redact audit text",async()=>{
  const writer=await mutationClient();
  await writer.save(command());
  await writer.save(command({expectedRevision:1,operationId:"edit",reason:"Synthetic audit reason",
    profile:{...profile,name:"Renamed supplier"}}));
  const latest=await writer.page(historyPage()) as {next:number};
  expect(latest).toMatchObject({records:[{record:{revision:2,profile:{name:"Renamed supplier"}},reason:"Synthetic audit reason"}],next:2});
  const reader=await client("MANAGER",["READ"]);
  const earlier=await reader.page(historyPage({before:latest.next})) as {records:object[];next:null};
  expect(earlier).toMatchObject({records:[{record:{revision:1,profile:{name:profile.name},taxRestricted:true}}],next:null});
  expect(earlier.records[0]).not.toHaveProperty("reason");
  expect(JSON.stringify(earlier)).not.toContain(profile.gstin);
  await db.doc(path+"/revisions/1").delete();
  await expect(reader.page(historyPage({before:2}))).rejects.toMatchObject({code:"functions/failed-precondition"});
});
test("vendor pages reauthorize on each request and reject foreign scope and invalid cursor",async()=>{
  const writer=await mutationClient();
  await writer.save(command());
  await expect(writer.page(historyPage({before:2}))).rejects.toMatchObject({code:"functions/invalid-argument"});
  await expect(writer.page(listPage({propertyId:"q"}))).rejects.toMatchObject({code:"functions/permission-denied"});
  await expect(writer.page(listPage({propertyId:"ALL"}))).rejects.toMatchObject({code:"functions/invalid-argument"});
  await grant(writer.uid).delete();
  await expect(writer.page(listPage())).rejects.toMatchObject({code:"functions/permission-denied"});
  await expect(writer.page(historyPage())).rejects.toMatchObject({code:"functions/permission-denied"});
});

const lifecycle=(extra:object={})=>({...scope,action:"ARCHIVE",expectedRevision:1,operationId:"archive",
  reason:"Synthetic archive reason",...extra});
const witnessPath=path+"/dependencyGuards/recurring";
const clearWitness=()=>db.doc(witnessPath).set({...scope,version:"demo-recurring-guard-v2",activeCount:0,members:[]});
test("vendor archive fails closed on unknown malformed or active recurring dependency",async()=>{
  const c=await mutationClient();
  await c.save(command());
  expect((await db.doc(witnessPath).get()).data()).toEqual({...scope,version:"demo-recurring-guard-v2",activeCount:0,members:[]});
  await db.doc(witnessPath).delete();
  await expect(c.lifecycle(lifecycle())).rejects.toMatchObject({code:"functions/failed-precondition"});
  await db.doc(witnessPath).set({...scope,version:"demo-recurring-guard-v1",activeCount:0});
  await expect(c.lifecycle(lifecycle())).rejects.toMatchObject({code:"functions/failed-precondition"});
  await clearWitness();
  await db.doc(witnessPath).update({propertyId:"q"});
  await expect(c.lifecycle(lifecycle())).rejects.toMatchObject({code:"functions/failed-precondition"});
  await db.doc(witnessPath).update({propertyId:"p",activeCount:1});
  await expect(c.lifecycle(lifecycle())).rejects.toMatchObject({code:"functions/failed-precondition"});
  expect((await db.doc(path).get()).get("revision")).toBe(1);
  await clearWitness();
  expect(await c.lifecycle(lifecycle())).toMatchObject({record:{revision:2,archived:true},replay:false});
});
test("archive and restore preserve profile and audit snapshots with exact replay",async()=>{
  const c=await mutationClient();
  await c.save(command());
  await clearWitness();
  expect(await c.lifecycle(lifecycle())).toMatchObject({record:{revision:2,archived:true,profile},replay:false});
  await expect(c.save(command({expectedRevision:2,operationId:"edit",reason:"Edit archived"})))
    .rejects.toMatchObject({code:"functions/failed-precondition"});
  expect(await c.page(listPage({archived:true}))).toMatchObject({records:[{archived:true}],next:null});
  const restore=lifecycle({action:"RESTORE",expectedRevision:2,operationId:"restore",reason:"Restore vendor"});
  expect(await c.lifecycle(restore)).toMatchObject({record:{revision:3,archived:false,profile},replay:false});
  expect(await c.lifecycle(lifecycle())).toMatchObject({record:{revision:2,archived:true},replay:true});
  await expect(c.lifecycle(lifecycle({reason:"Changed reason"}))).rejects.toMatchObject({code:"functions/already-exists"});
  await expect(c.lifecycle(lifecycle({operationId:"stale"}))).rejects.toMatchObject({code:"functions/aborted"});
  expect((await db.doc(path+"/revisions/1").get()).get("archived")).toBe(false);
  expect((await db.doc(path+"/revisions/2").get()).get("archived")).toBe(true);
  expect((await db.doc(path+"/revisions/3").get()).get("archived")).toBe(false);
});
test("vendor lifecycle is grant scoped redacted and denies revoked replay",async()=>{
  const c=await mutationClient();
  await c.save(command());
  await clearWitness();
  const reader=await client("MANAGER",["READ"]),manager=await client("MANAGER",["READ","MANAGE"]);
  await expect(reader.lifecycle(lifecycle())).rejects.toMatchObject({code:"functions/permission-denied"});
  await expect(manager.lifecycle(lifecycle({propertyId:"q"}))).rejects.toMatchObject({code:"functions/permission-denied"});
  const result=await manager.lifecycle(lifecycle()) as {record:{profile:object}};
  expect(result.record.profile).not.toHaveProperty("gstin");
  expect(result).toMatchObject({record:{archived:true,taxRestricted:true}});
  await grant(manager.uid).delete();
  await expect(manager.lifecycle(lifecycle())).rejects.toMatchObject({code:"functions/permission-denied"});
  const fs=clientFirestore(c.app);connectFirestoreEmulator(fs,"127.0.0.1",8080);
  await expect(setDoc(doc(fs,witnessPath),{activeCount:0})).rejects.toMatchObject({code:"permission-denied"});
});
test("archive revision changes invalidate stale duplicate review",async()=>{
  const c=await mutationClient();
  await c.save(command());
  const candidates=(await c.save(candidateCheck("vendor_two")) as {candidates:unknown[]}).candidates;
  await clearWitness();
  await c.lifecycle(lifecycle());
  const second=command({vendorId:"vendor_two",operationId:"second",review:{candidates,reason:"Reviewed vendor"}});
  await expect(c.save(second)).rejects.toMatchObject({code:"functions/failed-precondition"});
  expect(await c.save(candidateCheck("vendor_two"))).toEqual({candidates:[{vendorId:"vendor_one",revision:2,archived:true}]});
});

const searchPage=(extra:object={})=>({hotelId:hotel,propertyIds:["p"],limit:1,cursor:null,
  mode:"NONE",query:"",archived:null,typeCode:null,...extra});
const grantQ=(uid:string,permissions=["READ"])=>db.doc("hotelAccounts/"+hotel+"/vendorGrants/"+uid+"/properties/q")
  .set({uid,hotelId:hotel,propertyId:"q",active:true,expiresAt:until(),permissions});
test("vendor union preserves same local ID in different properties and reauthorizes every scope",async()=>{
  const c=await client();
  await grantQ(c.uid);
  await db.doc(path.replace("/vendorProperties/p/","/vendorProperties/q/")).set({
    ...scope,propertyId:"q",version:"vendor-v1",revision:1,archived:false,profile});
  const first=await c.search(searchPage({propertyIds:["q","p"]})) as {next:object};
  expect(first).toMatchObject({records:[{propertyId:"p",vendorId:"vendor_one",taxRestricted:false}],next:{propertyId:"q",after:null},scanned:1});
  const second=await c.search(searchPage({propertyIds:["p","q"],cursor:first.next}));
  expect(second).toMatchObject({records:[{propertyId:"q",vendorId:"vendor_one",taxRestricted:true}],next:null});
  await grant(c.uid).delete();
  await expect(c.search(searchPage({propertyIds:["p","q"],cursor:first.next}))).rejects.toMatchObject({code:"functions/permission-denied"});
});
test("vendor search returns bounded empty continuation then normalized name and phone matches",async()=>{
  const c=await client("MANAGER",["READ"]);
  await db.doc(path.replace("vendor_one","vendor_two")).set({...scope,vendorId:"vendor_two",version:"vendor-v1",
    revision:1,archived:false,profile:{...profile,name:"North   Supplies",mobile:"+91 98765 43210"}});
  const first=await c.search(searchPage({mode:"NAME",query:"NORTH supplies",typeCode:"HE0201"})) as {next:object};
  expect(first).toMatchObject({records:[],next:{propertyId:"p",after:"vendor_one"},scanned:1});
  expect(await c.search(searchPage({mode:"NAME",query:"NORTH supplies",typeCode:"HE0201",cursor:first.next})))
    .toMatchObject({records:[{vendorId:"vendor_two",taxRestricted:true}],next:null,scanned:1});
  expect(await c.search(searchPage({mode:"MOBILE",query:"765 43",cursor:first.next})))
    .toMatchObject({records:[{vendorId:"vendor_two"}],next:null});
  expect(await c.search(searchPage({mode:"NAME",query:"North",cursor:first.next,archived:true})))
    .toMatchObject({records:[],next:null});
});
test("GST search requires tax grant for every requested property and rejects malformed scope",async()=>{
  const c=await client();
  await grantQ(c.uid);
  await expect(c.search(searchPage({propertyIds:["p","q"],mode:"GSTIN",query:"ABCDE"})))
    .rejects.toMatchObject({code:"functions/permission-denied"});
  expect(await c.search(searchPage({mode:"GSTIN",query:"abcde"})))
    .toMatchObject({records:[{vendorId:"vendor_one",profile:{gstin:profile.gstin}}],next:null});
  const reader=await client("MANAGER",["READ"]);
  await expect(reader.search(searchPage({mode:"GSTIN",query:"ABCDE"}))).rejects.toMatchObject({code:"functions/permission-denied"});
  for(const input of [{propertyIds:["ALL"]},{propertyIds:["p","p"]},{limit:101},
    {cursor:{propertyId:"q",after:null}},{typeCode:"HE0101"},{mode:"MOBILE",query:"12"}])
    await expect(c.search(searchPage(input))).rejects.toMatchObject({code:"functions/invalid-argument"});
});

const openingPath=path+"/openingDraft/current";
const openingDraft={payablePaise:null,advancePaise:0,effectiveDate:"2026-12-01",
  reference:"Synthetic source reference",reason:"Prepare opening evidence"};
const openingSave=(extra:object={})=>({...scope,action:"SAVE",expectedRevision:0,expectedVendorRevision:1,
  operationId:"opening_one",draft:openingDraft,...extra});
const openingRead=(extra:object={})=>({...scope,action:"READ",revision:null,...extra});
test("opening preparation distinguishes missing unknown zero and separate exact amounts without posting",async()=>{
  const c=await client("MANAGER",["READ","OPENING_PREPARE"]);
  const before=(await db.doc(path).get()).data();
  expect(await c.opening(openingRead())).toEqual({record:null,state:"PREPARATION_ONLY"});
  expect(await c.opening(openingSave())).toMatchObject({record:{revision:1,draft:openingDraft},state:"PREPARATION_ONLY",replay:false});
  const next={...openingDraft,payablePaise:9007199254740991,advancePaise:12345};
  expect(await c.opening(openingSave({expectedRevision:1,operationId:"opening_two",draft:next})))
    .toMatchObject({record:{revision:2,draft:next},replay:false});
  expect(await c.opening(openingRead())).toMatchObject({record:{revision:2,draft:next}});
  expect(await c.opening(openingRead({revision:1}))).toMatchObject({record:{revision:1,draft:openingDraft}});
  expect((await db.doc(path).get()).data()).toEqual(before);
  expect((await db.doc(path).listCollections()).map(x=>x.id)).toEqual(["openingDraft"]);
  expect((await db.doc("hotels/"+hotel).listCollections()).map(x=>x.id).sort())
    .toEqual(["managedProperties","vendorOperations","vendorProperties"]);
});
test("opening preparation rejects malformed money date scope and posting fields",async()=>{
  const c=await client("OWNER",["READ","OPENING_PREPARE"]);
  for(const draft of [{...openingDraft,payablePaise:-1},{...openingDraft,advancePaise:1.5},
    {...openingDraft,payablePaise:9007199254740992},{...openingDraft,payablePaise:"0"},
    {...openingDraft,effectiveDate:"2026-02-30"},{...openingDraft,reference:""},
    {...openingDraft,reason:"no"},{...openingDraft,post:true}])
    await expect(c.opening(openingSave({draft}))).rejects.toMatchObject({code:"functions/invalid-argument"});
  await expect(c.opening(openingSave({propertyId:"ALL"}))).rejects.toMatchObject({code:"functions/invalid-argument"});
  await expect(c.opening(openingSave({vendorId:"vendor_missing"}))).rejects.toMatchObject({code:"functions/not-found"});
  expect((await db.doc(openingPath).get()).exists).toBe(false);
});
test("opening preparation is separate grant scoped and denied for direct clients and revoked replay",async()=>{
  const manager=await client("MANAGER",["READ","MANAGE","TAX"]),c=await client("OWNER",["READ","OPENING_PREPARE"]);
  await expect(manager.opening(openingRead())).rejects.toMatchObject({code:"functions/permission-denied"});
  await expect(manager.opening(openingSave())).rejects.toMatchObject({code:"functions/permission-denied"});
  await expect(c.opening(openingRead({propertyId:"q"}))).rejects.toMatchObject({code:"functions/permission-denied"});
  await c.opening(openingSave());
  const fs=clientFirestore(c.app);connectFirestoreEmulator(fs,"127.0.0.1",8080);
  await expect(getDoc(doc(fs,openingPath))).rejects.toMatchObject({code:"permission-denied"});
  await expect(setDoc(doc(fs,openingPath),{payablePaise:0})).rejects.toMatchObject({code:"permission-denied"});
  await grant(c.uid).delete();
  await expect(c.opening(openingSave())).rejects.toMatchObject({code:"functions/permission-denied"});
  await expect(c.opening(openingRead())).rejects.toMatchObject({code:"functions/permission-denied"});
});
test("opening preparation preserves history on replay conflicts and archive",async()=>{
  const c=await mutationClient();
  await grant(c.uid).update({permissions:["READ","MANAGE","TAX","OPENING_PREPARE"]});
  await c.save(command());
  await c.opening(openingSave());
  expect(await c.opening(openingSave())).toMatchObject({record:{revision:1},replay:true});
  await expect(c.opening(openingSave({draft:{...openingDraft,advancePaise:1}})))
    .rejects.toMatchObject({code:"functions/already-exists"});
  await expect(c.opening(openingSave({operationId:"stale_opening"}))).rejects.toMatchObject({code:"functions/aborted"});
  await clearWitness();
  await c.lifecycle(lifecycle());
  await expect(c.opening(openingSave({expectedRevision:1,expectedVendorRevision:2,operationId:"archived_opening"})))
    .rejects.toMatchObject({code:"functions/failed-precondition"});
  expect(await c.opening(openingRead())).toMatchObject({record:{revision:1}});
  expect(await c.opening(openingSave())).toMatchObject({record:{revision:1},replay:true});
  await db.doc(openingPath+"/revisions/1").delete();
  await expect(c.opening(openingRead({revision:1}))).rejects.toMatchObject({code:"functions/failed-precondition"});
});


const agreementScope={hotelId:hotel,propertyId:property,agreementId:"recurring_one"};
const recurringRoot="hotels/"+hotel+"/recurringProperties/p";
const agreementPath=recurringRoot+"/agreements/recurring_one";
const recurringGrant=(uid:string)=>db.doc("hotelAccounts/"+hotel+"/recurringGrants/"+uid+"/properties/p");
const agreementProfile={name:"Demo office lease",vendorId:"vendor_one",typeCode:"HE0503",department:"Rooms",
  schedule:{startDate:"2027-01-01",firstDueDate:"2027-01-31",endDate:null,frequency:"MONTHLY",anchorDay:31,endOfMonth:false},
  initial:{effectiveDate:"2027-01-31",amountPaise:150000,tax:{treatment:"FORWARD_CHARGE",amountBasis:"EXCLUSIVE",declaredRateBps:1800,sacHsn:"9972",reviewNote:"Restricted review"},reference:"Demo reference"},
  variableReason:"",notes:"Restricted recurring note"};
const draftCommand=(extra:object={})=>({...agreementScope,action:"SAVE",expectedRevision:0,
  operationId:"recurring-create",reason:"Create demo agreement",review:null,profile:agreementProfile,...extra});
const readAgreement=(extra:object={})=>({...agreementScope,action:"READ",...extra});
async function recurringClient(permissions=["READ","MANAGE","TAX"],vendorPermissions=["READ"],role="OWNER"){
  const c=await client(role,vendorPermissions);
  await recurringGrant(c.uid).set({uid:c.uid,hotelId:hotel,propertyId:property,active:true,expiresAt:until(),permissions});
  return c;
}
async function recurringFixture(){
  await db.doc(path).update({"profile.typeCodes":["HE0503"]});
  await db.doc("hotels/"+hotel+"/catalogueProperties/p/records/TYPE_HE0503").set({
    hotelId:hotel,propertyId:"p",kind:"TYPE",targetId:"HE0503",seedVersion:"finance-reference-v1",revision:1,
    actorId:"demo-actor",operationId:"demo-config",reason:"Enable lease",
    preference:{activation:"ON",classification:"FIXED",department:"Rooms",stockable:false,groupIds:[]}
  });
}
test("recurring draft saves exact profile immutable history and scoped idempotent replay without posting",async()=>{
  await recurringFixture();const c=await recurringClient();
  expect(await c.recurring(readAgreement())).toEqual({record:null});
  expect(await c.recurring(draftCommand())).toMatchObject({record:{revision:1,status:"DRAFT",profile:agreementProfile,state:"PREPARATION_ONLY"},replay:false});
  expect(await c.recurring(draftCommand())).toMatchObject({record:{revision:1},replay:true});
  await expect(c.recurring(draftCommand({profile:{...agreementProfile,name:"Changed"}}))).rejects.toMatchObject({code:"functions/already-exists"});
  await expect(c.recurring(draftCommand({operationId:"stale-draft"}))).rejects.toMatchObject({code:"functions/aborted"});
  expect((await db.doc(agreementPath).get()).get("revision")).toBe(1);
  expect((await db.doc(recurringRoot).get()).get("generation")).toBe(1);
  expect((await db.doc("hotels/"+hotel+"/vendorOperations/stale-draft").get()).exists).toBe(false);
  const changed={...agreementProfile,name:"Updated demo lease"};
  expect(await c.recurring(draftCommand({expectedRevision:1,operationId:"draft-edit",profile:changed}))).toMatchObject({record:{revision:2,profile:changed}});
  expect((await db.doc(agreementPath+"/revisions/1").get()).get("profile.name")).toBe(agreementProfile.name);
  expect(await c.recurring(draftCommand())).toMatchObject({record:{revision:1,profile:agreementProfile},replay:true});
  expect((await db.doc(recurringRoot).get()).get("count")).toBe(1);
  expect((await db.doc("hotels/"+hotel).listCollections()).map(x=>x.id).sort()).toEqual(
    ["catalogueProperties","managedProperties","recurringProperties","vendorOperations","vendorProperties"]);
});
test("recurring access is independent from vendor and tax permissions with revocation and direct deny",async()=>{
  await recurringFixture();const writer=await recurringClient(),reader=await recurringClient(["READ"],[]);
  await writer.recurring(draftCommand());
  const response=await reader.recurring(readAgreement()) as {record:{profile:Record<string,unknown>;taxRestricted:boolean}};
  expect(response.record.taxRestricted).toBe(true);
  expect(response.record.profile).not.toHaveProperty("notes");
  expect(response.record.profile).not.toHaveProperty("initial.tax");
  expect(JSON.stringify(response)).not.toContain("Restricted review");
  await expect(reader.recurring(draftCommand())).rejects.toMatchObject({code:"functions/permission-denied"});
  const noVendor=await recurringClient(["READ","MANAGE","TAX"],[]);
  await expect(noVendor.recurring(draftCommand())).rejects.toMatchObject({code:"functions/permission-denied"});
  const vendorOnly=await client("OWNER",["READ","MANAGE","TAX"]);
  await expect(vendorOnly.recurring(readAgreement())).rejects.toMatchObject({code:"functions/permission-denied"});
  await expect(writer.recurring(readAgreement({propertyId:"q"}))).rejects.toMatchObject({code:"functions/permission-denied"});
  const fs=clientFirestore(writer.app);connectFirestoreEmulator(fs,"127.0.0.1",8080);
  for(const target of [agreementPath,agreementPath+"/revisions/1",recurringGrant(writer.uid).path]){
    await expect(getDoc(doc(fs,target))).rejects.toMatchObject({code:"permission-denied"});
    await expect(setDoc(doc(fs,target),{active:true})).rejects.toMatchObject({code:"permission-denied"});
  }
  await recurringGrant(writer.uid).delete();
  await expect(writer.recurring(draftCommand())).rejects.toMatchObject({code:"functions/permission-denied"});
},30000);
test("recurring duplicate review uses current revisions and rejects stale catalogue or archive",async()=>{
  await recurringFixture();const c=await recurringClient();
  await c.recurring(draftCommand());
  const second={agreementId:"recurring_two",operationId:"second-draft"};
  await expect(c.recurring(draftCommand(second))).rejects.toMatchObject({code:"functions/failed-precondition"});
  const probe={...agreementScope,agreementId:second.agreementId,action:"CHECK",expectedRevision:0,profile:agreementProfile};
  const seen=await c.recurring(probe) as {candidates:{agreementId:string;revision:number}[]};
  expect(seen.candidates).toEqual([{agreementId:"recurring_one",revision:1}]);
  await c.recurring(draftCommand({expectedRevision:1,operationId:"edit-first"}));
  const review={candidates:seen.candidates,reason:"Separate lease"};
  await expect(c.recurring(draftCommand({...second,review}))).rejects.toMatchObject({code:"functions/failed-precondition"});
  const fresh=await c.recurring(probe) as typeof seen;
  await db.doc(path).update({archived:true});
  await expect(c.recurring(draftCommand({...second,review:{...review,candidates:fresh.candidates}}))).rejects.toMatchObject({code:"functions/failed-precondition"});
  await db.doc(path).update({archived:false});
  await db.doc("hotels/"+hotel+"/catalogueProperties/p/records/TYPE_HE0503").update({"preference.activation":"OFF"});
  await expect(c.recurring(draftCommand({...second,review:{...review,candidates:fresh.candidates}}))).rejects.toMatchObject({code:"functions/failed-precondition"});
  expect((await db.doc(recurringRoot).get()).get("count")).toBe(1);
});
test("recurring rejects malformed command activation and inconsistent registry",async()=>{
  await recurringFixture();const c=await recurringClient();
  for(const data of [draftCommand({action:"ACTIVATE"}),draftCommand({propertyId:"ALL"}),draftCommand({profile:{...agreementProfile,post:true}})])
    await expect(c.recurring(data)).rejects.toMatchObject({code:"functions/invalid-argument"});
  await c.recurring(draftCommand());
  await db.doc(recurringRoot).update({count:2});
  await expect(c.recurring(draftCommand({expectedRevision:1,operationId:"corrupt-edit"}))).rejects.toMatchObject({code:"functions/failed-precondition"});
  await db.doc(agreementPath).update({propertyId:"q"});
  await expect(c.recurring(readAgreement())).rejects.toMatchObject({code:"functions/failed-precondition"});
});


test("recurring correct revision with occupied next history fails closed and leaves all records unchanged",async()=>{
  await recurringFixture();const c=await recurringClient();
  await c.recurring(draftCommand());
  const currentRef=db.doc(agreementPath),registryRef=db.doc(recurringRoot);
  const before=(await currentRef.get()).data(),registryBefore=(await registryRef.get()).data();
  const occupied=currentRef.collection("revisions").doc("2");
  await occupied.set({sentinel:"Unexpected history"});
  await expect(c.recurring(draftCommand({expectedRevision:1,operationId:"blocked-history"})))
    .rejects.toMatchObject({code:"functions/failed-precondition"});
  expect((await currentRef.get()).data()).toEqual(before);
  expect((await registryRef.get()).data()).toEqual(registryBefore);
  expect((await occupied.get()).data()).toEqual({sentinel:"Unexpected history"});
  expect((await db.doc("hotels/"+hotel+"/vendorOperations/blocked-history").get()).exists).toBe(false);
  await occupied.delete();
  await expect(c.recurring(draftCommand({expectedRevision:1,operationId:"blocked-history"})))
    .resolves.toMatchObject({record:{revision:2},replay:false});
});


const lifecycleAgreement=(extra:object={})=>({...agreementScope,action:"ACTIVATE",expectedRevision:1,
  operationId:"activate-agreement",reason:"Activate demo agreement",review:null,cutoff:null,...extra});
async function linkedRecurringFixture(){
  await recurringFixture();
  await db.doc(path).delete();
  const c=await recurringClient(["READ","MANAGE","TAX"],["READ","MANAGE","TAX"]);
  await c.save(command({profile:{...profile,typeCodes:["HE0503"]}}));
  const year=Number(new Date().toISOString().slice(0,4))+1;
  const first=year+"-01-31";
  const p={...agreementProfile,schedule:{...agreementProfile.schedule,startDate:year+"-01-01",firstDueDate:first},
    initial:{...agreementProfile.initial,effectiveDate:first}};
  await c.recurring(draftCommand({profile:p}));
  return {c,p,year};
}
test("active recurring membership protects vendor and type removal, exact replay and explicit cancellation",async()=>{
  const {c,p,year}=await linkedRecurringFixture();
  await c.recurringLifecycle(lifecycleAgreement());
  const guard=(await db.doc(witnessPath).get()).data();
  expect(guard).toMatchObject({version:"demo-recurring-guard-v2",activeCount:1,
    members:[{agreementId:"recurring_one",typeCode:"HE0503",revision:2}]});
  expect(await c.recurringLifecycle(lifecycleAgreement())).toMatchObject({record:{revision:2,status:"ACTIVE"},replay:true});
  expect((await db.doc(witnessPath).get()).data()).toEqual(guard);
  await expect(c.lifecycle(lifecycle())).rejects.toMatchObject({code:"functions/failed-precondition"});
  await expect(c.save(command({profile:{...profile,typeCodes:[]},expectedRevision:1,operationId:"remove-type",reason:"Remove lease type"})))
    .rejects.toMatchObject({code:"functions/failed-precondition"});
  await expect(c.recurring(draftCommand({expectedRevision:2,operationId:"active-edit",profile:p})))
    .rejects.toMatchObject({code:"functions/failed-precondition"});
  const stop=lifecycleAgreement({action:"SCHEDULE_STOP",expectedRevision:2,operationId:"stop-agreement",cutoff:year+"-03-31"});
  await c.recurringLifecycle(stop);
  expect((await db.doc(witnessPath).get()).get("members")).toEqual([{agreementId:"recurring_one",typeCode:"HE0503",revision:3}]);
  await expect(c.recurringLifecycle(lifecycleAgreement({action:"FINALIZE_CLOSE",expectedRevision:3,operationId:"early-close"})))
    .rejects.toMatchObject({code:"functions/failed-precondition"});
  await expect(c.lifecycle(lifecycle())).rejects.toMatchObject({code:"functions/failed-precondition"});
  const cancel=lifecycleAgreement({action:"CANCEL",expectedRevision:3,operationId:"cancel-agreement"});
  await c.recurringLifecycle(cancel);
  expect(await c.recurringLifecycle(cancel)).toMatchObject({record:{revision:4,status:"CANCELLED"},replay:true});
  expect((await db.doc(witnessPath).get()).get("members")).toEqual([]);
  expect(await c.lifecycle(lifecycle())).toMatchObject({record:{archived:true}});
  expect((await db.doc(agreementPath+"/revisions/2").get()).get("status")).toBe("ACTIVE");
  expect((await db.doc(agreementPath+"/revisions/4").get()).get("status")).toBe("CANCELLED");
},30000);
test("recurring activation and vendor archive race cannot produce dangling active membership",async()=>{
  const {c}=await linkedRecurringFixture();
  const result=await Promise.allSettled([c.lifecycle(lifecycle()),c.recurringLifecycle(lifecycleAgreement())]);
  expect(result.filter(x=>x.status==="fulfilled")).toHaveLength(1);
  const vendor=(await db.doc(path).get()).data(),agreement=(await db.doc(agreementPath).get()).data();
  expect(vendor?.archived===true&&agreement?.status==="ACTIVE").toBe(false);
  expect((await db.doc(witnessPath).get()).get("activeCount")).toBe(agreement?.status==="ACTIVE"?1:0);
},30000);
test("recurring guard rejects v1 and forged membership; activation rechecks grants and eligibility",async()=>{
  const {c}=await linkedRecurringFixture();
  await db.doc(witnessPath).set({...scope,version:"demo-recurring-guard-v1",activeCount:0});
  await expect(c.recurringLifecycle(lifecycleAgreement())).rejects.toMatchObject({code:"functions/failed-precondition"});
  await clearWitness();
  await recurringGrant(c.uid).update({permissions:["READ","MANAGE"]});
  await expect(c.recurringLifecycle(lifecycleAgreement())).rejects.toMatchObject({code:"functions/permission-denied"});
  await recurringGrant(c.uid).update({permissions:["READ","MANAGE","TAX"]});
  await db.doc("hotels/"+hotel+"/catalogueProperties/p/records/TYPE_HE0503").update({"preference.activation":"OFF"});
  await expect(c.recurringLifecycle(lifecycleAgreement())).rejects.toMatchObject({code:"functions/failed-precondition"});
  await db.doc("hotels/"+hotel+"/catalogueProperties/p/records/TYPE_HE0503").update({"preference.activation":"ON"});
  await c.recurringLifecycle(lifecycleAgreement());
  await clearWitness(); // a forged zero count must not authorize archive or type removal
  await expect(c.lifecycle(lifecycle())).rejects.toMatchObject({code:"functions/failed-precondition"});
  await expect(c.recurringLifecycle(lifecycleAgreement({action:"CANCEL",expectedRevision:2,operationId:"bad-guard"})))
    .rejects.toMatchObject({code:"functions/failed-precondition"});
  expect((await db.doc(agreementPath).get()).get("revision")).toBe(2);
});


test("recurring terms revision updates guard atomically, redacts terms, retains audit and cancels pending revision",async()=>{
  const {c,p,year}=await linkedRecurringFixture();
  await c.recurringLifecycle(lifecycleAgreement());
  const revised={...p.initial,effectiveDate:year+"-03-31",amountPaise:250000,
    tax:{...p.initial.tax,reviewNote:"Sensitive amendment note"}};
  const revise=lifecycleAgreement({action:"REVISE_TERMS",expectedRevision:2,operationId:"revise-terms",
    reason:"Increase agreed rent",replacement:revised});
  expect(await c.recurringLifecycle(revise)).toMatchObject({record:{revision:3,terms:[p.initial,revised]},replay:false});
  expect((await db.doc(witnessPath).get()).get("members")).toEqual([{agreementId:"recurring_one",typeCode:"HE0503",revision:3}]);
  expect(await c.recurringLifecycle(revise)).toMatchObject({record:{revision:3},replay:true});
  await expect(c.recurringLifecycle({...revise,replacement:{...revised,amountPaise:260000}})).rejects.toMatchObject({code:"functions/already-exists"});
  await expect(c.recurringLifecycle({...revise,expectedRevision:3,operationId:"overlap-revision",
    replacement:{...revised,effectiveDate:year+"-04-30"}})).rejects.toMatchObject({code:"functions/failed-precondition"});
  await expect(c.recurringLifecycle(lifecycleAgreement({action:"SCHEDULE_STOP",expectedRevision:3,
    operationId:"conflicting-stop",cutoff:year+"-03-31"}))).rejects.toMatchObject({code:"functions/failed-precondition"});
  const reader=await recurringClient(["READ"],[]);
  const visible=await reader.recurring(readAgreement());
  expect(visible).toMatchObject({record:{terms:[{amountPaise:p.initial.amountPaise},{amountPaise:250000}],taxRestricted:true}});
  expect(JSON.stringify(visible)).not.toContain("Sensitive amendment note");
  expect(JSON.stringify(visible)).not.toContain("declaredRateBps");
  await expect(reader.recurringLifecycle(revise)).rejects.toMatchObject({code:"functions/permission-denied"});
  const cancel=lifecycleAgreement({action:"CANCEL_REVISION",expectedRevision:3,operationId:"cancel-revision",reason:"Cancel pending amendment"});
  expect(await c.recurringLifecycle(cancel)).toMatchObject({record:{revision:4,terms:[p.initial]},replay:false});
  expect(await c.recurringLifecycle(cancel)).toMatchObject({record:{revision:4},replay:true});
  expect(await c.recurringLifecycle(revise)).toMatchObject({record:{revision:3,terms:[p.initial,revised]},replay:true});
  expect((await db.doc(agreementPath+"/revisions/3").get()).get("terms")).toEqual([p.initial,revised]);
  expect((await db.doc(witnessPath).get()).get("members")).toEqual([{agreementId:"recurring_one",typeCode:"HE0503",revision:4}]);
  await expect(c.lifecycle(lifecycle())).rejects.toMatchObject({code:"functions/failed-precondition"});
},30000);
test("recurring revision fails closed on invalid timeline and stale classification without mutating guard",async()=>{
  const {c,p,year}=await linkedRecurringFixture();
  await c.recurringLifecycle(lifecycleAgreement());
  const revise=lifecycleAgreement({action:"REVISE_TERMS",expectedRevision:2,operationId:"revise-terms",
    replacement:{...p.initial,effectiveDate:year+"-03-31",amountPaise:250000}});
  const guard=(await db.doc(witnessPath).get()).data();
  await db.doc("hotels/"+hotel+"/catalogueProperties/p/records/TYPE_HE0503").update({"preference.activation":"OFF"});
  await expect(c.recurringLifecycle(revise)).rejects.toMatchObject({code:"functions/failed-precondition"});
  await db.doc("hotels/"+hotel+"/catalogueProperties/p/records/TYPE_HE0503").update({"preference.activation":"ON"});
  await db.doc(agreementPath).update({terms:[]});
  await expect(c.recurringLifecycle(revise)).rejects.toMatchObject({code:"functions/failed-precondition"});
  await expect(c.recurring(readAgreement())).rejects.toMatchObject({code:"functions/failed-precondition"});
  expect((await db.doc(witnessPath).get()).data()).toEqual(guard);
  expect((await db.doc(agreementPath+"/revisions/3").get()).exists).toBe(false);
  await db.doc(agreementPath).update({terms:[p.initial]});
  expect(await c.recurringLifecycle(revise)).toMatchObject({record:{revision:3},replay:false});
});


async function successorFixture(){
  const {c,p,year}=await linkedRecurringFixture();
  await c.recurringLifecycle(lifecycleAgreement());
  const secondVendor="vendor_two";
  await c.save(command({vendorId:secondVendor,operationId:"create-second-vendor",profile:{...profile,name:"Second synthetic supplier",
    gstStatus:"UNREGISTERED",gstin:"",pan:"",typeCodes:["HE0503"]}}));
  const cutoff=year+"-03-31",newProfile={...p,vendorId:secondVendor,name:"New demo lease",
    schedule:{...p.schedule,startDate:cutoff,firstDueDate:cutoff},initial:{...p.initial,effectiveDate:cutoff}};
  const base={...agreementScope,expectedRevision:2,successorId:"recurring_two",profile:newProfile,cutoff};
  const link={...base,action:"LINK",operationId:"link-successor",reason:"Replace supplier contract",review:null};
  const secondPath=path.replace(/vendor_one$/,"vendor_two"),secondGuard=secondPath+"/dependencyGuards/recurring";
  const successorPath=agreementPath.replace(/recurring_one$/,"recurring_two");
  return {c,p,year,base,link,secondPath,secondGuard,successorPath};
}
test("atomic recurring successor protects both vendors, preserves history and exact retry",async()=>{
  const {c,base,link,secondGuard,successorPath,year}=await successorFixture();
  expect(await c.recurringSuccessor({...base,action:"CHECK"})).toEqual({candidates:[]});
  const result=await c.recurringSuccessor(link);
  expect(result).toMatchObject({predecessor:{revision:3,status:"ACTIVE",successorId:"recurring_two",stopFrom:year+"-03-31"},
    successor:{revision:1,status:"ACTIVE",predecessorId:"recurring_one"},replay:false});
  expect((await db.doc(witnessPath).get()).get("members")).toEqual([{agreementId:"recurring_one",typeCode:"HE0503",revision:3}]);
  expect((await db.doc(secondGuard).get()).get("members")).toEqual([{agreementId:"recurring_two",typeCode:"HE0503",revision:1}]);
  await expect(c.lifecycle(lifecycle())).rejects.toMatchObject({code:"functions/failed-precondition"});
  await expect(c.lifecycle(lifecycle({vendorId:"vendor_two",operationId:"archive-second"}))).rejects.toMatchObject({code:"functions/failed-precondition"});
  await expect(c.recurringLifecycle(lifecycleAgreement({action:"CANCEL",expectedRevision:3,operationId:"cancel-linked-old"})))
    .rejects.toMatchObject({code:"functions/failed-precondition"});
  const beforeRetry=(await db.doc(recurringRoot).get()).data();
  const beforeOldGuard=(await db.doc(witnessPath).get()).data();
  const beforeNewGuard=(await db.doc(secondGuard).get()).data();
  expect(await c.recurringSuccessor(link)).toMatchObject({predecessor:{revision:3},successor:{revision:1},replay:true});
  expect((await db.doc(recurringRoot).get()).data()).toEqual(beforeRetry);
  expect((await db.doc(witnessPath).get()).data()).toEqual(beforeOldGuard);
  expect((await db.doc(secondGuard).get()).data()).toEqual(beforeNewGuard);
  await expect(c.recurringSuccessor({...link,reason:"Different operation"})).rejects.toMatchObject({code:"functions/already-exists"});
  expect((await db.doc(agreementPath+"/revisions/2").get()).get("successorId")).toBeNull();
  expect((await db.doc(successorPath+"/revisions/1").get()).get("predecessorId")).toBe("recurring_one");
  expect((await db.doc(recurringRoot).get()).get("count")).toBe(2);
},30000);
test("successor rejects overlap and forged dependency; no partial records on failure",async()=>{
  const {c,link,secondGuard,successorPath,year}=await successorFixture();
  const before=(await db.doc(agreementPath).get()).data(),oldGuard=(await db.doc(witnessPath).get()).data();
  await expect(c.recurringSuccessor({...link,profile:{...link.profile,schedule:{...link.profile.schedule,startDate:year+"-03-01"}}}))
    .rejects.toMatchObject({code:"functions/failed-precondition"});
  const original=(await db.doc(secondGuard).get()).data()!;
  await db.doc(secondGuard).update({activeCount:1});
  await expect(c.recurringSuccessor(link)).rejects.toMatchObject({code:"functions/failed-precondition"});
  expect((await db.doc(agreementPath).get()).data()).toEqual(before);
  expect((await db.doc(witnessPath).get()).data()).toEqual(oldGuard);
  expect((await db.doc(successorPath).get()).exists).toBe(false);
  expect((await db.doc(agreementPath+"/revisions/3").get()).exists).toBe(false);
  await db.doc(secondGuard).set(original);
  await c.recurringSuccessor(link);
  await recurringGrant(c.uid).delete();
  await expect(c.recurringSuccessor(link)).rejects.toMatchObject({code:"functions/permission-denied"});
});
test("successor and new vendor archive race cannot leave an active archived supplier",async()=>{
  const {c,link,secondPath,successorPath}=await successorFixture();
  const result=await Promise.allSettled([c.recurringSuccessor(link),
    c.lifecycle(lifecycle({vendorId:"vendor_two",operationId:"archive-second"}))]);
  expect(result.filter(r=>r.status==="fulfilled")).toHaveLength(1);
  const vendor=(await db.doc(secondPath).get()).data(),successor=(await db.doc(successorPath).get()).data();
  expect(vendor?.archived===true&&successor?.status==="ACTIVE").toBe(false);
},30000);

test("successor replay rejects valid-shaped but altered historical snapshot",async()=>{
  const {c,link,successorPath,secondGuard}=await successorFixture();
  await c.recurringSuccessor(link);
  const history=db.doc(successorPath+"/revisions/1");
  const original=(await history.get()).data()!;
  const before=(await db.doc(recurringRoot).get()).data();
  const guard=(await db.doc(secondGuard).get()).data();
  const altered={...link.profile.initial,amountPaise:link.profile.initial.amountPaise+1};
  await history.update({"profile.initial":altered,terms:[altered]});
  await expect(c.recurringSuccessor(link)).rejects.toMatchObject({code:"functions/failed-precondition"});
  expect((await db.doc(recurringRoot).get()).data()).toEqual(before);
  expect((await db.doc(secondGuard).get()).data()).toEqual(guard);
  await history.set(original);
  expect(await c.recurringSuccessor(link)).toMatchObject({predecessor:{revision:3},successor:{revision:1},replay:true});
},30000);


const recurringSearch=(extra:object={})=>({action:"SEARCH",hotelId:hotel,propertyIds:["p"],limit:1,cursor:null,
  mode:"NONE",query:"",status:null,typeCode:null,...extra});
const recurringHistory=(extra:object={})=>({...agreementScope,action:"HISTORY",limit:1,before:null,...extra});
const recurringForecast=(year:number,extra:object={})=>({...agreementScope,action:"FORECAST",limit:1,
  from:year+"-01-01",through:year+"-04-30",afterSlot:null,expectedRevision:2,...extra});
test("recurring search is bounded, scoped, permission-aware and reauthorizes union continuations",async()=>{
  const {c}=await linkedRecurringFixture();
  await c.recurringLifecycle(lifecycleAgreement());
  const reader=await recurringClient(["READ"],[]);
  const p=await reader.recurringPage(recurringSearch({mode:"NAME",query:"office",status:"ACTIVE"}));
  expect(p).toMatchObject({records:[{agreementId:"recurring_one",taxRestricted:true}],next:null,scanned:1});
  expect(JSON.stringify(p)).not.toContain("Restricted review");
  await expect(reader.recurringPage(recurringSearch({mode:"VENDOR",query:"synthetic"}))).rejects.toMatchObject({code:"functions/permission-denied"});
  expect(await c.recurringPage(recurringSearch({mode:"VENDOR",query:"synthetic"}))).toMatchObject({records:[{agreementId:"recurring_one"}]});
  expect(await reader.recurringPage(recurringSearch({mode:"REFERENCE",query:"reference"}))).toMatchObject({records:[{agreementId:"recurring_one"}]});
  await expect(reader.recurringPage(recurringSearch({propertyIds:["p","q"]}))).rejects.toMatchObject({code:"functions/permission-denied"});
  await db.doc(recurringGrant(reader.uid).path.replace(/\/p$/,"/q")).set({uid:reader.uid,hotelId:hotel,propertyId:"q",active:true,expiresAt:until(),permissions:["READ"]});
  const empty=await reader.recurringPage(recurringSearch({propertyIds:["q","p"],status:"DRAFT"}));
  expect(empty).toMatchObject({records:[],next:{propertyId:"q",after:null},scanned:1});
  await recurringGrant(reader.uid).delete();
  await expect(reader.recurringPage(recurringSearch({propertyIds:["p","q"],cursor:{propertyId:"q",after:null}}))).rejects.toMatchObject({code:"functions/permission-denied"});
  await expect(c.recurringPage(recurringSearch({propertyIds:["ALL"]}))).rejects.toMatchObject({code:"functions/invalid-argument"});
},30000);
test("recurring history is exact and redacted, and missing revisions fail closed",async()=>{
  const {c}=await linkedRecurringFixture();await c.recurringLifecycle(lifecycleAgreement());
  const reader=await recurringClient(["READ"],[]);
  const latest=await reader.recurringPage(recurringHistory());
  expect(latest).toMatchObject({records:[{record:{revision:2,status:"ACTIVE"}}],next:2});
  expect(JSON.stringify(latest)).not.toContain("Activate demo agreement");
  expect(await c.recurringPage(recurringHistory())).toMatchObject({records:[{reason:"Activate demo agreement"}]});
  expect(await reader.recurringPage(recurringHistory({before:2}))).toMatchObject({records:[{record:{revision:1,status:"DRAFT"}}],next:null});
  await db.doc(agreementPath+"/revisions/1").delete();
  await expect(reader.recurringPage(recurringHistory({before:2}))).rejects.toMatchObject({code:"functions/failed-precondition"});
  await recurringGrant(reader.uid).delete();
  await expect(reader.recurringPage(recurringHistory())).rejects.toMatchObject({code:"functions/permission-denied"});
});
test("recurring forecast uses exact revised amounts, cutoff and stable occurrence keys without tax disclosure",async()=>{
  const {c,p,year}=await linkedRecurringFixture();await c.recurringLifecycle(lifecycleAgreement());
  const first=await c.recurringPage(recurringForecast(year));
  expect(first).toMatchObject({rows:[{slot:0,dueDate:year+"-01-31",amountPaise:p.initial.amountPaise,amountBasis:"EXCLUSIVE"}],nextAfterSlot:0,state:"PREPARATION_ONLY"});
  await c.recurringLifecycle(lifecycleAgreement({action:"REVISE_TERMS",expectedRevision:2,operationId:"forecast-revise",
    replacement:{...p.initial,effectiveDate:year+"-03-31",amountPaise:250000,tax:{...p.initial.tax,amountBasis:"INCLUSIVE"}}}));
  await expect(c.recurringPage(recurringForecast(year,{afterSlot:0}))).rejects.toMatchObject({code:"functions/aborted"});
  const reader=await recurringClient(["READ"],[]);
  const revised=await c.recurringPage(recurringForecast(year,{expectedRevision:3,limit:100}));
  expect(revised).toMatchObject({rows:[{slot:0,key:hotel+":p:recurring_one:0",amountPaise:p.initial.amountPaise},
    {slot:1,amountPaise:p.initial.amountPaise},{slot:2,amountPaise:250000,amountBasis:"INCLUSIVE"},{slot:3,amountPaise:250000}]});
  const redacted=await reader.recurringPage(recurringForecast(year,{expectedRevision:3,limit:100}));
  expect(JSON.stringify(redacted)).not.toContain("amountBasis");
  expect(JSON.stringify(redacted)).not.toContain("declaredRateBps");
  await c.recurringLifecycle(lifecycleAgreement({action:"SCHEDULE_STOP",expectedRevision:3,operationId:"forecast-stop",cutoff:year+"-04-30"}));
  expect(await c.recurringPage(recurringForecast(year,{expectedRevision:4,limit:100}))).toMatchObject({rows:[{slot:0},{slot:1},{slot:2}],nextAfterSlot:null});
  await c.recurringLifecycle(lifecycleAgreement({action:"CANCEL",expectedRevision:4,operationId:"forecast-cancel"}));
  expect(await c.recurringPage(recurringForecast(year,{expectedRevision:5}))).toMatchObject({rows:[],nextAfterSlot:null,status:"CANCELLED"});
  await expect(c.recurringPage(recurringForecast(year,{expectedRevision:5,through:(year+1)+"-04-30"}))).rejects.toMatchObject({code:"functions/invalid-argument"});
},30000);


test("open recurring agreement exposes derived review flag without changing history or leaking vendor details",async()=>{
  const {c,p,year}=await linkedRecurringFixture();
  await c.recurringLifecycle(lifecycleAgreement());
  const reader=await recurringClient(["READ"],[]);
  const before=(await db.doc(agreementPath).get()).data();
  const guard=(await db.doc(witnessPath).get()).data();
  expect(await reader.recurring(readAgreement())).toMatchObject({record:{classificationReviewRequired:false}});
  const preference=db.doc("hotels/"+hotel+"/catalogueProperties/p/records/TYPE_HE0503");
  await preference.update({"preference.activation":"OFF"});
  const response=await reader.recurring(readAgreement());
  expect(response).toMatchObject({record:{revision:2,classificationReviewRequired:true,taxRestricted:true}});
  expect(JSON.stringify(response)).not.toContain(profile.gstin);
  expect(JSON.stringify(response)).not.toContain("Restricted review");
  expect(await reader.recurringPage(recurringSearch())).toMatchObject({records:[{classificationReviewRequired:true}]});
  expect(await reader.recurringPage(recurringForecast(year))).toMatchObject({classificationReviewRequired:true,rows:[{amountPaise:p.initial.amountPaise}]});
  expect((await db.doc(agreementPath).get()).data()).toEqual(before);
  expect((await db.doc(witnessPath).get()).data()).toEqual(guard);
  await preference.update({"preference.activation":"ON"});
  expect(await reader.recurring(readAgreement())).toMatchObject({record:{classificationReviewRequired:false}});
  expect((await db.doc(agreementPath+"/revisions/3").get()).exists).toBe(false);
},30000);

test("historically ended active agreement closes transactionally and renews with a separate identity",async()=>{
  // Explicit emulator-only historical fixture: no override of the server business clock.
  const {c,p,year}=await linkedRecurringFixture();
  const past=year-2,first=past+"-01-31",end=past+"-03-31";
  const historical={...p,schedule:{...p.schedule,startDate:past+"-01-01",firstDueDate:first,endDate:end},
    initial:{...p.initial,effectiveDate:first}};
  await c.recurring(draftCommand({expectedRevision:1,operationId:"historical-draft",profile:historical}));
  const draft=(await db.doc(agreementPath).get()).data()!;
  const active={...draft,status:"ACTIVE",revision:3,operationId:"fixture-historical-activation",reason:"Historical emulator fixture"};
  const batch=db.batch();
  batch.set(db.doc(agreementPath),active);
  batch.set(db.doc(agreementPath+"/revisions/3"),active);
  batch.update(db.doc(recurringRoot),{generation:3});
  batch.update(db.doc(witnessPath),{activeCount:1,members:[{agreementId:"recurring_one",typeCode:"HE0503",revision:3}]});
  await batch.commit();
  await expect(c.lifecycle(lifecycle())).rejects.toMatchObject({code:"functions/failed-precondition"});
  const close=lifecycleAgreement({action:"FINALIZE_CLOSE",expectedRevision:3,operationId:"close-historical",reason:"Finalize expired agreement"});
  expect(await c.recurringLifecycle(close)).toMatchObject({record:{revision:4,status:"CLOSED"},replay:false});
  expect(await c.recurringLifecycle(close)).toMatchObject({record:{revision:4,status:"CLOSED"},replay:true});
  expect((await db.doc(witnessPath).get()).get("members")).toEqual([]);
  expect(await c.recurringPage(recurringForecast(past,{expectedRevision:4,limit:100}))).toMatchObject({
    status:"CLOSED",classificationReviewRequired:null,rows:[{dueDate:first},{dueDate:past+"-02-"+(new Date(Date.UTC(past,2,0)).getUTCDate())},{dueDate:end}]});
  // Same vendor is eligible again; renewed agreement has a new ID and reserves the guard.
  const renewal={...agreementScope,action:"LINK",expectedRevision:4,successorId:"recurring_renewed",profile:p,cutoff:null,
    operationId:"renew-closed",reason:"Renew expired agreement",review:null};
  expect(await c.recurringSuccessor(renewal)).toMatchObject({predecessor:{status:"CLOSED",revision:5,successorId:"recurring_renewed"},
    successor:{status:"ACTIVE",revision:1,predecessorId:"recurring_one"},replay:false});
  expect(await c.recurringSuccessor(renewal)).toMatchObject({replay:true});
  expect((await db.doc(witnessPath).get()).get("members")).toEqual([{agreementId:"recurring_renewed",typeCode:"HE0503",revision:1}]);
  await expect(c.lifecycle(lifecycle())).rejects.toMatchObject({code:"functions/failed-precondition"});
  expect((await db.doc(agreementPath+"/revisions/3").get()).get("status")).toBe("ACTIVE");
  expect((await db.doc(agreementPath+"/revisions/4").get()).get("status")).toBe("CLOSED");
  expect((await db.doc(agreementPath+"/revisions/4").get()).get("successorId")).toBeNull();
},30000);

// The real staging API must never operate in the demo project, even for a fully granted owner.
test("staging vendor endpoints deny demo runtime before reading or writing",async()=>{
  const c=await client("OWNER",["READ","MANAGE","TAX","OPENING_PREPARE"]);
  const f=getFunctions(c.app,"asia-south1");
  for(const name of ["Read","Page","Search","Save","Lifecycle","Opening"]){
    await expect(httpsCallable(f,"stagingVendor"+name)(scope)).rejects.toMatchObject({code:"functions/failed-precondition"});
  }
  expect((await db.doc(path).get()).get("revision")).toBe(1);
},30000);

// A granted emulator user must still be denied at the operational environment boundary.
test("staging recurring endpoints deny demo runtime without changing vendor or agreement history",async()=>{
  const {c}=await linkedRecurringFixture();
  const before=(await db.doc(agreementPath).get()).data();
  const witness=(await db.doc(witnessPath).get()).data();
  const vendor=(await db.doc(path).get()).data();
  const f=getFunctions(c.app,"asia-south1");
  for(const name of ["Draft","Lifecycle","Successor","Page"]){
    await expect(httpsCallable(f,"stagingRecurring"+name)(agreementScope)).rejects.toMatchObject({code:"functions/failed-precondition"});
  }
  expect((await db.doc(agreementPath).get()).data()).toEqual(before);
  expect((await db.doc(witnessPath).get()).data()).toEqual(witness);
  expect((await db.doc(path).get()).data()).toEqual(vendor);
},30000);
