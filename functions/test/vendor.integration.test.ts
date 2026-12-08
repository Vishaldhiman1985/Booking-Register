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
  return {uid,app,call:async(extra:object={})=>(await httpsCallable(f,"demoVendorRead")({...scope,...extra})).data};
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
