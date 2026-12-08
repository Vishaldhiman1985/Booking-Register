/** Demo-only property group/item preferences; immutable seed and custom identity are not edited. */
import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { createHash } from "node:crypto";
import { getFirestore, FieldValue, DocumentSnapshot, Transaction } from "firebase-admin/firestore";
import { HttpsError, onCall } from "firebase-functions/v2/https";
import { id, object, exactKeys } from "../finance/financeContract";
import { demoOnly } from "./demoCatalogueBoundary";
import { authorizeProperty } from "./demoCatalogueCategory";
import { storedCustom } from "./demoCatalogueCustom";

const VERSION="finance-reference-v1";
const activations=["DEFAULT","ON","OFF"] as const;
type Activation=typeof activations[number];
type Kind="GROUP"|"ITEM";
type Scope={hotelId:string;propertyId:string;kind:Kind;targetId:string};
type GroupPreference={activation:Activation};
type ItemPreference=GroupPreference & {purchaseUnit:string;stockOwner:string};
type Preference=GroupPreference|ItemPreference;
type Save=Scope & {action:"SAVE";operationId:string;expectedRevision:number;reason:string;preference:Preference};
type Command=(Scope & {action:"READ"})|Save;
type Row=Scope & {revision:number;operationId:string;actorId:string;reason:string;preference:Preference};
type Item={id:string;categoryId:string;name:string;unit:string;active:boolean};
type Group={id:string;name:string;active:boolean};
const units=new Set(["kg","gram","litre","ml","piece","packet","box","bottle","dozen","bag","roll","set","pair","carton","ream","service"]);
const owners=new Set(["Kitchen","Housekeeping","Maintenance","Bar","Administration","Services","Department not set"]);
const reviewIds=new Set(["master_0942","master_1233","master_1234","master_1235","master_1236","master_1237","master_1238"]);
type Seed={groups:Group[];items:Item[];defaults:Record<string,{stock:string;purchase:string}>};
let seed:Seed|undefined;
function invalid():never {throw new HttpsError("invalid-argument","Invalid catalogue preference.");}
function corrupt():never {throw new HttpsError("failed-precondition","Catalogue record requires review.");}
function missing():never {throw new HttpsError("not-found","Catalogue identity not found.");}
function master():Seed {
  if(!seed) {
    const dir=resolve(__dirname,"../../../app/src/main/assets/catalogue");
    const data=JSON.parse(readFileSync(resolve(dir,"purchase-master.json"),"utf8"));
    const defaults=JSON.parse(readFileSync(resolve(dir,"purchase-unit-defaults.json"),"utf8"));
    if(data.version!==VERSION || data.groups.length!==28 || data.items.length!==1318 ||
      Object.keys(defaults).length!==1318) corrupt();
    seed={groups:data.groups.map((g:Group)=>({...g,active:true})),items:data.items,defaults};
  }
  return seed;
}
function preference(kind:Kind,raw:unknown):Preference {
  const v=object(raw);
  if(!activations.includes(v.activation as Activation))invalid();
  if(kind==="GROUP"){exactKeys(v,["activation"]);return {activation:v.activation as Activation};}
  exactKeys(v,["activation","purchaseUnit","stockOwner"]);
  if(typeof v.purchaseUnit!=="string"||!units.has(v.purchaseUnit)||typeof v.stockOwner!=="string"||!owners.has(v.stockOwner))invalid();
  return {activation:v.activation as Activation,purchaseUnit:v.purchaseUnit,stockOwner:v.stockOwner};
}
function reason(v:unknown):string{
  if(typeof v!=="string"||!v.length||v.length>300||v.trim()!==v||/[\u0000-\u001f\u007f-\u009f]/u.test(v))invalid();
  return v;
}
function parse(raw:unknown):Command {
  try{
    const v=object(raw);
    if(v.kind!=="GROUP"&&v.kind!=="ITEM")invalid();
    const scope:Scope={hotelId:id(v.hotelId),propertyId:id(v.propertyId),kind:v.kind,targetId:id(v.targetId)};
    const keys=["hotelId","propertyId","kind","targetId","action"];
    if(v.action==="READ"){exactKeys(v,keys);return {...scope,action:"READ"};}
    exactKeys(v,[...keys,"operationId","expectedRevision","reason","preference"]);
    if(v.action!=="SAVE"||typeof v.expectedRevision!=="number"||!Number.isSafeInteger(v.expectedRevision)||
      Object.is(v.expectedRevision,-0)||v.expectedRevision<0||v.expectedRevision>=Number.MAX_SAFE_INTEGER)invalid();
    return {...scope,action:"SAVE",operationId:id(v.operationId),expectedRevision:v.expectedRevision,
      reason:reason(v.reason),preference:preference(scope.kind,v.preference)};
  }catch(e){if(e instanceof HttpsError)throw e;invalid();}
}
function row(doc:DocumentSnapshot,s:Scope):Row {
  const v=doc.data();
  if(!v||v.seedVersion!==VERSION||v.hotelId!==s.hotelId||v.propertyId!==s.propertyId||
    v.kind!==s.kind||v.targetId!==s.targetId||!Number.isSafeInteger(v.revision)||v.revision<1)corrupt();
  try{return {...s,revision:v.revision,operationId:id(v.operationId),actorId:id(v.actorId),
    reason:reason(v.reason),preference:preference(s.kind,v.preference)};}catch{corrupt();}
}
function groupScope(s:Scope,targetId:string):Scope{return {hotelId:s.hotelId,propertyId:s.propertyId,kind:"GROUP",targetId};}
function recordRef(s:Scope){return getFirestore().doc("hotels/"+s.hotelId+"/catalogueProperties/"+s.propertyId+"/records/"+s.kind+"_"+s.targetId);}
function customRef(s:Scope,targetId:string){return getFirestore().doc("hotels/"+s.hotelId+"/catalogueCustomRecords/"+targetId);}
async function group(tx:Transaction,s:Scope,targetId:string):Promise<Group>{
  const g=master().groups.find(x=>x.id===targetId);
  if(g)return g;
  const doc=await tx.get(customRef(s,targetId));if(!doc.exists)missing();
  const r=storedCustom(doc,{hotelId:s.hotelId,customId:targetId});
  if(r.value.kind!=="CUSTOM_GROUP")missing();
  return {id:targetId,name:r.value.name,active:r.value.active};
}
async function item(tx:Transaction,s:Scope):Promise<{item:Item;purchase:string}>{
  const i=master().items.find(x=>x.id===s.targetId);
  if(i){const d=master().defaults[i.id];if(!d||d.stock!==i.unit||!units.has(d.purchase))corrupt();return {item:i,purchase:d.purchase};}
  const doc=await tx.get(customRef(s,s.targetId));if(!doc.exists)missing();
  const r=storedCustom(doc,{hotelId:s.hotelId,customId:s.targetId});
  if(r.value.kind!=="CUSTOM_ITEM")missing();
  return {item:{id:s.targetId,categoryId:r.value.groupId,name:r.value.name,unit:r.value.stockUnit,active:r.value.active},
    purchase:r.value.purchaseUnit};
}
function stockOwner(i:Item):string{
  if(["master_0545","master_0546","master_0547","master_0548","master_0549","master_0550","master_0576","master_0577","fuel_lpg_refill","fuel_coal"].includes(i.id))return "Kitchen";
  if(["master_0290","master_0291","master_0292","master_0293","master_0317"].includes(i.id))return "Housekeeping";
  if(["master_0572","master_0573","master_0574","master_0575","pool_chlorine","fuel_diesel"].includes(i.id))return "Maintenance";
  if(["master_1126","master_1127"].includes(i.id))return "Services";
  if(["grocery","vegetables","dairy","meat","bakery","spices","frozen","kitchen","beverages","disposables"].includes(i.categoryId))return "Kitchen";
  if(["housekeeping","guest","linen","laundry","cleaning","furniture","decor"].includes(i.categoryId))return "Housekeeping";
  if(["electrical","plumbing","hardware","pool","garden"].includes(i.categoryId))return "Maintenance";
  if(i.categoryId==="alcoholic")return "Bar";
  if(["office","it","uniforms"].includes(i.categoryId))return "Administration";
  if(i.categoryId==="services")return "Services";
  return "Department not set";
}
function sha(v:unknown):string{return createHash("sha256").update(JSON.stringify(v)).digest("hex");}
export const demoCataloguePreference=onCall(async request=>{
  demoOnly();
  if(!request.auth)throw new HttpsError("unauthenticated","Sign in required.");
  let uid:string;try{uid=id(request.auth.uid);}catch{throw new HttpsError("permission-denied","Catalogue access denied.");}
  const c=parse(request.data),db=getFirestore(),hotel=db.doc("hotels/"+c.hotelId);
  const scope:Scope={hotelId:c.hotelId,propertyId:c.propertyId,kind:c.kind,targetId:c.targetId};
  const target=recordRef(scope);
  return db.runTransaction(async tx=>{
    await authorizeProperty(tx,c,uid,c.action==="READ"?"READ":"CONFIGURE");
    const snap=await tx.get(target),old=snap.exists?row(snap,scope):null;
    // Exact replay is checked before mutable parent/item validation: archival must not rewrite history.
    if(c.action==="SAVE"){
      const op=hotel.collection("catalogueOperations").doc(c.operationId);
      const next=c.expectedRevision+1,rev=target.collection("revisions").doc(String(next));
      const [operation,history]=await tx.getAll(op,rev);
      const fingerprint=sha([VERSION,c,uid]);
      if(operation.exists){
        if(operation.get("fingerprint")!==fingerprint||operation.get("propertyId")!==c.propertyId||
          operation.get("targetId")!==target.id||operation.get("revision")!==next)
          throw new HttpsError("already-exists","Operation conflict.");
        const previous=row(history,scope);
        if(!old||old.revision<next||previous.revision!==next||previous.operationId!==c.operationId||
          previous.actorId!==uid||previous.reason!==c.reason||sha(previous.preference)!==sha(c.preference))corrupt();
        return {record:previous,replay:true};
      }
      if((old?.revision??0)!==c.expectedRevision)throw new HttpsError("aborted","Catalogue revision conflict.");
      if(history.exists)corrupt();
      if(c.kind==="GROUP")await group(tx,c,c.targetId);
      else {
        const {item:i}=await item(tx,c);
        if(reviewIds.has(i.id))throw new HttpsError("failed-precondition","Legacy unit conflict requires review.");
        const p=c.preference as ItemPreference;
        if((i.unit==="service")!==(p.purchaseUnit==="service"))invalid();
      }
      const record:Row={...scope,revision:next,operationId:c.operationId,actorId:uid,reason:c.reason,preference:c.preference};
      const data={...record,seedVersion:VERSION,changedAt:FieldValue.serverTimestamp()};
      tx.set(target,data);tx.create(rev,data);
      tx.create(op,{fingerprint,revision:next,propertyId:c.propertyId,targetId:target.id,actorId:uid,changedAt:FieldValue.serverTimestamp()});
      return {record,replay:false};
    }
    if(c.kind==="GROUP"){
      const g=await group(tx,c,c.targetId);
      const p=old?.preference??{activation:"DEFAULT"};
      return {record:old??{...scope,revision:0,preference:p},effectiveActive:g.active&&p.activation!=="OFF"};
    }
    const {item:i,purchase}=await item(tx,c),g=await group(tx,c,i.categoryId);
    const parentScope=groupScope(c,i.categoryId),parent=await tx.get(recordRef(parentScope));
    const groupPref=parent.exists?row(parent,parentScope).preference:{activation:"DEFAULT"};
    const p=old?.preference??{activation:"DEFAULT",purchaseUnit:purchase,stockOwner:stockOwner(i)};
    const unitReview=reviewIds.has(i.id);
    const effectiveActive=i.active&&g.active&&p.activation!=="OFF"&&groupPref.activation!=="OFF"&&!unitReview;
    return {record:old??{...scope,revision:0,preference:p},effectiveActive,physicalSelectable:effectiveActive&&i.unit!=="service",unitReview};
  });
});
