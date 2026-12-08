/** Demo-only property group/item preferences; immutable seed and custom identity are not edited. */
import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { createHash } from "node:crypto";
import { getFirestore, FieldValue, DocumentSnapshot, Transaction } from "firebase-admin/firestore";
import { HttpsError, onCall } from "firebase-functions/v2/https";
import { id, object, exactKeys } from "../finance/financeContract";
import { demoOnly } from "./demoCatalogueBoundary";
import { authorizeProperty, storedCategory } from "./demoCatalogueCategory";
import { storedCustom } from "./demoCatalogueCustom";
import { departments, defaultType, fuelAllows } from "./demoCatalogueTypePolicy";

const VERSION="finance-reference-v1";
const activations=["DEFAULT","ON","OFF"] as const;
type Activation=typeof activations[number];
type Kind="GROUP"|"ITEM"|"TYPE";
type Scope={hotelId:string;propertyId:string;kind:Kind;targetId:string};
type GroupPreference={activation:Activation};
type ItemPreference=GroupPreference & {purchaseUnit:string;stockOwner:string};
type CostClass="FIXED"|"VARIABLE"|"REVIEW_REQUIRED";
type TypePreference=GroupPreference & {classification:CostClass;department:string;stockable:boolean;groupIds:string[]};
type Preference=GroupPreference|ItemPreference|TypePreference;
type Save=Scope & {action:"SAVE";operationId:string;expectedRevision:number;reason:string;preference:Preference};
type Command=(Scope & {action:"READ"})|Save;
type Row=Scope & {revision:number;operationId:string;actorId:string;reason:string;preference:Preference};
type Item={id:string;categoryId:string;name:string;unit:string;active:boolean};
type Group={id:string;name:string;active:boolean};
const units=new Set(["kg","gram","litre","ml","piece","packet","box","bottle","dozen","bag","roll","set","pair","carton","ream","service"]);
const owners=new Set(["Kitchen","Housekeeping","Maintenance","Bar","Administration","Services","Department not set"]);
export const reviewIds=new Set(["master_0942","master_1233","master_1234","master_1235","master_1236","master_1237","master_1238"]);
type ExpenseType={code:string;enabled_by_default:boolean};
type ExpenseCategory={code:string;visible_in_small_hotel_preset:boolean;types:ExpenseType[]};
type Seed={groups:Group[];items:Item[];defaults:Record<string,{stock:string;purchase:string}>;categories:ExpenseCategory[]};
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
    const expense=JSON.parse(readFileSync(resolve(dir,"expense-master.json"),"utf8"));
    if(expense.categories.length!==18||expense.categories.flatMap((c:ExpenseCategory)=>c.types).length!==175)corrupt();
    seed={groups:data.groups.map((g:Group)=>({...g,active:true})),items:data.items,defaults,categories:expense.categories};
  }
  return seed;
}
function preference(kind:Kind,raw:unknown):Preference {
  const v=object(raw);
  if(!activations.includes(v.activation as Activation))invalid();
  if(kind==="GROUP"){exactKeys(v,["activation"]);return {activation:v.activation as Activation};}
  if(kind==="TYPE"){
    exactKeys(v,["activation","classification","department","stockable","groupIds"]);
    if(!["FIXED","VARIABLE","REVIEW_REQUIRED"].includes(v.classification as string)||
      typeof v.department!=="string"||!departments.includes(v.department)||typeof v.stockable!=="boolean"||
      !Array.isArray(v.groupIds)||v.groupIds.length>64)invalid();
    const groupIds=v.groupIds.map(id).sort();
    if(new Set(groupIds).size!==groupIds.length)invalid();
    return {activation:v.activation as Activation,classification:v.classification as CostClass,
      department:v.department,stockable:v.stockable,groupIds};
  }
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
    if(v.kind!=="GROUP"&&v.kind!=="ITEM"&&v.kind!=="TYPE")invalid();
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
export function storedPreference(doc:DocumentSnapshot,s:Scope):Row {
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
export function stockOwner(i:{id:string;categoryId:string}):string{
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
function expenseType(code:string):{category:ExpenseCategory;type:ExpenseType}{
  for(const category of master().categories){const type=category.types.find(t=>t.code===code);if(type)return {category,type};}
  missing();
}
export function active(activation:Activation,defaultValue:boolean):boolean{
  return activation==="DEFAULT"?defaultValue:activation==="ON";
}
async function categoryActive(tx:Transaction,s:Scope,c:ExpenseCategory):Promise<boolean>{
  const doc=await tx.get(getFirestore().doc("hotels/"+s.hotelId+"/catalogueProperties/"+s.propertyId+"/records/CATEGORY_"+c.code));
  if(!doc.exists)return c.visible_in_small_hotel_preset;
  const v=doc.data();
  if(!v||v.seedVersion!==VERSION||v.kind!=="CATEGORY"||v.hotelId!==s.hotelId||
     v.propertyId!==s.propertyId||v.categoryId!==c.code||!activations.includes(v.activation))corrupt();
  return active(v.activation,c.visible_in_small_hotel_preset);
}
export function eligible(code:string,i:Item):boolean{
  return i.active&&i.unit!=="service"&&!reviewIds.has(i.id)&&fuelAllows(code,i);
}
// A positive witness is enough; never infer absence from an incomplete custom-item scan.
// Bounded by the immutable 1,318-row seed, 64 group links and 100 custom candidates per group.
async function physical(tx:Transaction,s:Scope,p:TypePreference):Promise<{available:boolean;complete:boolean}>{
  let incomplete=false;
  const linked:Group[]=[];
  // Validate every group even if an earlier group already supplies a physical item.
  for(const gid of p.groupIds)linked.push(await group(tx,s,gid));
  if(!p.stockable)return {available:false,complete:true};
  const hasWitness=async (items:Item[]):Promise<boolean>=>{
    for(let offset=0;offset<items.length;offset+=32){
      const batch=items.slice(offset,offset+32);
      const scopes=batch.map(i=>({...s,kind:"ITEM" as const,targetId:i.id}));
      const docs=await tx.getAll(...scopes.map(recordRef));
      let found=false;
      for(let j=0;j<docs.length;j++){
        const doc=docs[j];
        if(!doc.exists||storedPreference(doc,scopes[j]).preference.activation!=="OFF")found=true;
      }
      if(found)return true;
    }
    return false;
  };
  for(const g of linked){
    const gs=groupScope(s,g.id),gd=await tx.get(recordRef(gs));
    if(!g.active||(gd.exists&&storedPreference(gd,gs).preference.activation==="OFF"))continue;
    if(await hasWitness(master().items.filter(i=>i.categoryId===g.id&&eligible(s.targetId,i))))
      return {available:true,complete:true};
    const q=await tx.get(getFirestore().collection("hotels/"+s.hotelId+"/catalogueCustomRecords")
      .where("value.groupId","==",g.id).limit(101));
    if(q.size>100)incomplete=true;
    const items:Item[]=[];
    for(const doc of q.docs.slice(0,100)){
      const r=storedCustom(doc,{hotelId:s.hotelId,customId:doc.id});
      if(r.value.kind!=="CUSTOM_ITEM"||r.value.groupId!==g.id)corrupt();
      const i:Item={id:doc.id,categoryId:g.id,name:r.value.name,unit:r.value.stockUnit,active:r.value.active};
      if(eligible(s.targetId,i))items.push(i);
    }
    if(await hasWitness(items))return {available:true,complete:true};
  }
  return {available:false,complete:!incomplete};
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
    const snap=await tx.get(target),old=snap.exists?storedPreference(snap,scope):null;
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
        const previous=storedPreference(history,scope);
        if(!old||old.revision<next||previous.revision!==next||previous.operationId!==c.operationId||
          previous.actorId!==uid||previous.reason!==c.reason||sha(previous.preference)!==sha(c.preference))corrupt();
        return {record:previous,replay:true};
      }
      if((old?.revision??0)!==c.expectedRevision)throw new HttpsError("aborted","Catalogue revision conflict.");
      if(history.exists)corrupt();
      if(c.kind==="GROUP")await group(tx,c,c.targetId);
      else if(c.kind==="TYPE"){
        expenseType(c.targetId);
        const p=c.preference as TypePreference,result=await physical(tx,c,p);
        if(p.stockable&&!result.available)
          throw new HttpsError("failed-precondition",result.complete?"No active physical stock item linked.":"Stock eligibility review incomplete.");
      }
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
    if(c.kind==="TYPE"){
      const {category,type}=expenseType(c.targetId);
      const p:TypePreference=old?old.preference as TypePreference:
        {activation:"DEFAULT",classification:"REVIEW_REQUIRED",...defaultType(c.targetId)};
      const enabled=await categoryActive(tx,c,category)&&active(p.activation,type.enabled_by_default);
      const result=await physical(tx,c,p);
      return {record:old??{...scope,revision:0,preference:p},effectiveActive:enabled,
        vendorExpenseSelectable:enabled&&category.code!=="HC01",
        physicalSelectable:enabled&&result.available,eligibilityComplete:result.complete,
        stockReview:p.stockable&&!result.available};
    }
    if(c.kind==="GROUP"){
      const g=await group(tx,c,c.targetId);
      const p=old?.preference??{activation:"DEFAULT"};
      return {record:old??{...scope,revision:0,preference:p},effectiveActive:g.active&&p.activation!=="OFF"};
    }
    const {item:i,purchase}=await item(tx,c),g=await group(tx,c,i.categoryId);
    const parentScope=groupScope(c,i.categoryId),parent=await tx.get(recordRef(parentScope));
    const groupPref=parent.exists?storedPreference(parent,parentScope).preference:{activation:"DEFAULT"};
    const p=old?.preference??{activation:"DEFAULT",purchaseUnit:purchase,stockOwner:stockOwner(i)};
    const unitReview=reviewIds.has(i.id);
    const effectiveActive=i.active&&g.active&&p.activation!=="OFF"&&groupPref.activation!=="OFF"&&!unitReview;
    return {record:old??{...scope,revision:0,preference:p},effectiveActive,physicalSelectable:effectiveActive&&i.unit!=="service",unitReview};
  });
});

/** Vendor assignment permits a default-hidden type, not explicit OFF or disabled parents.
 * Internal transactional policy: caller must already enforce its own vendor authorization.
 */
export async function validateVendorAssignment(tx:Transaction,s:{hotelId:string;propertyId:string},codes:string[]) {
  const types=codes.map(code=>({code,...expenseType(code)}));
  const categories=[...new Map(types.map(t=>[t.category.code,t.category])).values()];
  if(!types.length)return;
  if(categories.some(c=>c.code==="HC01"))invalid();
  const db=getFirestore(),root=db.doc("hotels/"+s.hotelId+"/catalogueProperties/"+s.propertyId).collection("records");
  const docs=await tx.getAll(...categories.map(c=>root.doc("CATEGORY_"+c.code)),
    ...types.map(t=>root.doc("TYPE_"+t.code)));
  for(let i=0;i<categories.length;i++){
    const c=categories[i],doc=docs[i];
    const activation=doc.exists?storedCategory(doc,{...s,categoryId:c.code}).activation:"DEFAULT";
    if(!active(activation,c.visible_in_small_hotel_preset))
      throw new HttpsError("failed-precondition","Expense category unavailable.");
  }
  for(let i=0;i<types.length;i++){
    const t=types[i],doc=docs[categories.length+i];
    if(doc.exists && storedPreference(doc,{...s,kind:"TYPE",targetId:t.code}).preference.activation==="OFF")
      throw new HttpsError("failed-precondition","Expense type unavailable.");
  }
}


/** Recurring configuration requires actual transaction visibility, not merely vendor assignment.
 * Caller authorizes the recurring and vendor scopes before invoking this policy.
 */
export async function recurringClassificationEligible(tx:Transaction,s:{hotelId:string;propertyId:string},
  code:string,department:string,variableReason:string){
  const {category,type}=expenseType(code);
  const scope:Scope={...s,kind:"TYPE",targetId:code};
  const snap=await tx.get(recordRef(scope));
  const p:TypePreference=snap.exists?storedPreference(snap,scope).preference as TypePreference:
    {activation:"DEFAULT",classification:"REVIEW_REQUIRED",...defaultType(code)};
  return category.code!=="HC01"&&await categoryActive(tx,scope,category)&&active(p.activation,type.enabled_by_default)&&
    !p.stockable&&p.department===department&&(p.classification==="FIXED"||variableReason.length>=5);
}
export async function validateRecurringClassification(tx:Transaction,s:{hotelId:string;propertyId:string},
  code:string,department:string,variableReason:string){
  if(!await recurringClassificationEligible(tx,s,code,department,variableReason))
    throw new HttpsError("failed-precondition","Recurring classification unavailable.");
}
