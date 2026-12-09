/** Demo-only vendor create/edit and duplicate review. No financial effects. */
import { createHash } from "node:crypto";
import { getFirestore,FieldValue,Transaction,DocumentSnapshot } from "firebase-admin/firestore";
import { HttpsError,onCall } from "firebase-functions/v2/https";
import { demoOnly } from "../catalogue/demoCatalogueBoundary";
import { stagingMasterOnly } from "../masters/stagingMasterBoundary";
import { validateVendorAssignment } from "../catalogue/demoCataloguePreference";
import { prepareNewVendorGuard,requireVendorDependencyClear,writeDependency } from "../recurring/demoRecurringGuard";
import { id,object,exactKeys,check } from "../finance/financeContract";
import { authorizeVendor,denyVendor,vendorCollection,vendorId,VendorScope } from "./demoVendorAccess";
import { vendorProfile,VendorProfile,VendorRecord,storedVendor,vendorView,VENDOR_VERSION,
  normalizedVendorName,phoneKey,requireOperationalVendorProfile } from "./demoVendorProfile";

type Candidate={vendorId:string;revision:number;archived:boolean};
type Review={candidates:Candidate[];reason:string};
type Base=VendorScope & {vendorId:string;expectedRevision:number;profile:VendorProfile};
type Save=Base & {action:"SAVE";operationId:string;reason:string;review:Review|null};
type Command=(Base & {action:"CHECK"})|Save;
const sha=(v:unknown)=>createHash("sha256").update(JSON.stringify(v)).digest("hex");
const equal=(a:unknown,b:unknown)=>sha(a)===sha(b);
function corrupt():never {throw new HttpsError("failed-precondition","Vendor record requires review.");}
function conflict():never {throw new HttpsError("aborted","Vendor revision changed.");}
function rev(v:unknown,min=0):number {
  check(typeof v==="number" && Number.isSafeInteger(v) && !Object.is(v,-0) &&
    v>=min && v<Number.MAX_SAFE_INTEGER,"INVALID_REVISION");return v;
}
function reason(v:unknown,min:number):string {
  check(typeof v==="string" && v===v.trim() && v.length>=min && v.length<=300 &&
    !/[\u0000-\u001f\u007f-\u009f]/.test(v),"INVALID_REASON");return v;
}
function review(raw:unknown):Review|null {
  if(raw===null)return null;
  const v=object(raw);exactKeys(v,["candidates","reason"]);
  check(Array.isArray(v.candidates)&&v.candidates.length>0&&v.candidates.length<=100,"INVALID_REVIEW");
  const candidates=v.candidates.map(raw=>{
    const c=object(raw);exactKeys(c,["vendorId","revision","archived"]);
    check(typeof c.archived==="boolean","INVALID_CANDIDATE");
    return {vendorId:vendorId(c.vendorId),revision:rev(c.revision,1),archived:c.archived};
  }).sort((a,b)=>a.vendorId<b.vendorId?-1:a.vendorId>b.vendorId?1:0);
  check(new Set(candidates.map(c=>c.vendorId)).size===candidates.length,"INVALID_REVIEW");
  return {candidates,reason:reason(v.reason,5)};
}
function parse(raw:unknown):Command {
  try {
    const v=object(raw),keys=["hotelId","propertyId","vendorId","expectedRevision","profile","action"];
    const common:Base={hotelId:id(v.hotelId),propertyId:id(v.propertyId),vendorId:vendorId(v.vendorId),
      expectedRevision:rev(v.expectedRevision),profile:vendorProfile(v.profile)};
    if(v.action==="CHECK"){exactKeys(v,keys);return {...common,action:"CHECK"};}
    exactKeys(v,[...keys,"operationId","reason","review"]);
    check(v.action==="SAVE","INVALID_ACTION");
    return {...common,action:"SAVE",operationId:id(v.operationId),reason:reason(v.reason,common.expectedRevision===0?0:5),review:review(v.review)};
  }catch{throw new HttpsError("invalid-argument","Invalid vendor request.");}
}
// Single-field indexed, server-owned metadata. Hashes are restricted just like the identifiers.
function duplicateKeys(p:VendorProfile):string[]{
  const values=[["name",normalizedVendorName(p.name)]];
  for(const phone of [p.mobile,p.alternateMobile])if(phone)values.push(["phone",phoneKey(phone)]);
  if(p.gstin)values.push(["gstin",p.gstin]);
  return [...new Set(values.map(sha))].sort();
}
function indexed(doc:DocumentSnapshot,s:VendorScope,expectedId=doc.id):VendorRecord {
  const record=storedVendor(doc,s,expectedId);
  if(!equal(doc.get("duplicateKeys"),duplicateKeys(record.profile)))corrupt();
  return record;
}
async function candidates(tx:Transaction,c:Base):Promise<Candidate[]> {
  const keys=duplicateKeys(c.profile);
  const q=await tx.get(vendorCollection(c).where("duplicateKeys","array-contains-any",keys).limit(102));
  const others=q.docs.filter(d=>d.id!==c.vendorId);
  if(q.size===102 || others.length>100)
    throw new HttpsError("failed-precondition","Duplicate review incomplete.");
  return others.map(d=>{
    const r=indexed(d,c);
    if(!duplicateKeys(r.profile).some(k=>keys.includes(k)))corrupt();
    return {vendorId:r.vendorId,revision:r.revision,archived:r.archived};
  }).sort((a,b)=>a.vendorId<b.vendorId?-1:a.vendorId>b.vendorId?1:0);
}
const vendorSaveCallable=(boundary:()=>void, requireClassified=false)=>onCall(async request=>{
  boundary();
  if(!request.auth)throw new HttpsError("unauthenticated","Sign in required.");
  let uid:string;try{uid=id(request.auth.uid);}catch{denyVendor();}
  const c=parse(request.data),s={hotelId:c.hotelId,propertyId:c.propertyId},db=getFirestore();
  if(requireClassified) requireOperationalVendorProfile(c.profile);
  const vendors=vendorCollection(s),target=vendors.doc(c.vendorId);
  const registry=db.doc("hotels/"+s.hotelId+"/vendorProperties/"+s.propertyId);
  return db.runTransaction(async tx=>{
    // Full-profile writes and duplicate probes require TAX, not just MANAGE.
    await authorizeVendor(tx,s,uid,["READ","MANAGE","TAX"]);
    const [guard,current]=await tx.getAll(registry,target);
    let generation=0;
    if(guard.exists){
      const g=guard.data();
      if(!g || g.version!==VENDOR_VERSION || g.hotelId!==s.hotelId || g.propertyId!==s.propertyId ||
        !Number.isSafeInteger(g.generation) || g.generation<1 || g.generation>=Number.MAX_SAFE_INTEGER)corrupt();
      generation=g.generation;
    }else{
      // Refuse to create an index over previously unindexed records. No implicit migration.
      if(!(await tx.get(vendors.limit(1))).empty)corrupt();
    }
    const old=current.exists?indexed(current,s):null;
    const next=c.expectedRevision+1;
    if(c.action==="SAVE"){
      const op=db.doc("hotels/"+s.hotelId+"/vendorOperations/"+c.operationId);
      const historyRef=target.collection("revisions").doc(String(next));
      const [operation,history]=await tx.getAll(op,historyRef);
      const fingerprint=sha([VENDOR_VERSION,c,uid]);
      if(operation.exists){
        if(operation.get("fingerprint")!==fingerprint || operation.get("propertyId")!==s.propertyId ||
          operation.get("vendorId")!==c.vendorId || operation.get("revision")!==next ||
          operation.get("actorId")!==uid)
          throw new HttpsError("already-exists","Operation conflict.");
        const prior=indexed(history,s,c.vendorId);
        if(!old || old.revision<next || prior.revision!==next || prior.archived ||
          !equal(prior.profile,c.profile) || history.get("fingerprint")!==fingerprint ||
          history.get("operationId")!==c.operationId || history.get("actorId")!==uid ||
          history.get("reason")!==(c.reason||"Create vendor") || !equal(history.get("duplicateReview"),c.review))corrupt();
        return {record:vendorView(prior,true),replay:true};
      }
      if((old?.revision??0)!==c.expectedRevision)conflict();
      if(history.exists)corrupt();
      if(old?.archived)throw new HttpsError("failed-precondition","Restore archived vendor before editing.");
      await validateVendorAssignment(tx,s,c.profile.typeCodes.filter(code=>!old?.profile.typeCodes.includes(code)));
      const removed=old?.profile.typeCodes.filter(code=>!c.profile.typeCodes.includes(code))??[];
      if(removed.length)await requireVendorDependencyClear(tx,s,c.vendorId,removed);
      if(!old)await prepareNewVendorGuard(tx,s,c.vendorId);
      const matches=await candidates(tx,c);
      if(matches.length ? !c.review || !equal(matches,c.review.candidates) : c.review!==null)
        throw new HttpsError("failed-precondition","Review current duplicate candidates.");
      const record:VendorRecord={...s,vendorId:c.vendorId,revision:next,archived:false,profile:c.profile};
      const persisted={...record,version:VENDOR_VERSION,duplicateKeys:duplicateKeys(record.profile),
        operationId:c.operationId,actorId:uid,reason:c.reason||"Create vendor",
        duplicateReview:c.review,fingerprint,changedAt:FieldValue.serverTimestamp()};
      // Shared property write guard serializes different vendor IDs, including duplicate candidates.
      tx.set(registry,{...s,version:VENDOR_VERSION,generation:generation+1});
      tx.set(target,persisted);tx.create(historyRef,persisted);
      if(!old)writeDependency(tx,s,c.vendorId,[]);
      tx.create(op,{fingerprint,propertyId:s.propertyId,vendorId:c.vendorId,revision:next,actorId:uid,
        changedAt:FieldValue.serverTimestamp()});
      return {record:vendorView(record,true),replay:false};
    }
    if((old?.revision??0)!==c.expectedRevision)conflict();
    if(old?.archived)throw new HttpsError("failed-precondition","Restore archived vendor before editing.");
    await validateVendorAssignment(tx,s,c.profile.typeCodes.filter(code=>!old?.profile.typeCodes.includes(code)));
    const removed=old?.profile.typeCodes.filter(code=>!c.profile.typeCodes.includes(code))??[];
    if(removed.length)await requireVendorDependencyClear(tx,s,c.vendorId,removed);
    return {candidates:await candidates(tx,c)};
  });
});


// Separate lifecycle command, sharing the same revision/operation/index contract.
// Step 5 uses a trusted recurring membership guard; missing/corrupt/active dependencies deny archive.
type Lifecycle=VendorScope & {vendorId:string;action:"ARCHIVE"|"RESTORE";expectedRevision:number;operationId:string;reason:string};
function parseLifecycle(raw:unknown):Lifecycle {
  try {
    const v=object(raw);
    exactKeys(v,["hotelId","propertyId","vendorId","action","expectedRevision","operationId","reason"]);
    check(v.action==="ARCHIVE" || v.action==="RESTORE","INVALID_ACTION");
    return {hotelId:id(v.hotelId),propertyId:id(v.propertyId),vendorId:vendorId(v.vendorId),
      action:v.action,expectedRevision:rev(v.expectedRevision,1),operationId:id(v.operationId),reason:reason(v.reason,5)};
  }catch{throw new HttpsError("invalid-argument","Invalid vendor lifecycle request.");}
}
const vendorLifecycleCallable=(boundary:()=>void)=>onCall(async request=>{
  boundary();
  if(!request.auth)throw new HttpsError("unauthenticated","Sign in required.");
  let uid:string;try{uid=id(request.auth.uid);}catch{denyVendor();}
  const c=parseLifecycle(request.data),s={hotelId:c.hotelId,propertyId:c.propertyId},db=getFirestore();
  const registry=db.doc("hotels/"+s.hotelId+"/vendorProperties/"+s.propertyId);
  const target=vendorCollection(s).doc(c.vendorId),next=c.expectedRevision+1;
  const historyRef=target.collection("revisions").doc(String(next));
  const op=db.doc("hotels/"+s.hotelId+"/vendorOperations/"+c.operationId);
  const archived=c.action==="ARCHIVE",fingerprint=sha([VENDOR_VERSION,c,uid]);
  return db.runTransaction(async tx=>{
    // The lifecycle does not accept or expose unrestricted tax profile data.
    const access=await authorizeVendor(tx,s,uid,["READ","MANAGE"]);
    const [guard,current,operation,history]=await tx.getAll(registry,target,op,historyRef);
    if(!current.exists)throw new HttpsError("not-found","Vendor not found.");
    const g=guard.data();
    if(!g || g.version!==VENDOR_VERSION || g.hotelId!==s.hotelId || g.propertyId!==s.propertyId ||
      !Number.isSafeInteger(g.generation) || g.generation<1 || g.generation>=Number.MAX_SAFE_INTEGER)corrupt();
    const old=indexed(current,s);
    if(operation.exists){
      if(operation.get("fingerprint")!==fingerprint || operation.get("propertyId")!==s.propertyId ||
        operation.get("vendorId")!==c.vendorId || operation.get("revision")!==next ||
        operation.get("actorId")!==uid)
        throw new HttpsError("already-exists","Operation conflict.");
      const prior=indexed(history,s,c.vendorId);
      if(old.revision<next || prior.revision!==next || prior.archived!==archived ||
        history.get("fingerprint")!==fingerprint || history.get("operationId")!==c.operationId ||
        history.get("actorId")!==uid || history.get("reason")!==c.reason ||
        history.get("duplicateReview")!==null)corrupt();
      return {record:vendorView(prior,access.tax),replay:true};
    }
    if(old.revision!==c.expectedRevision)conflict();
    if(history.exists)corrupt();
    if(old.archived===archived)throw new HttpsError("failed-precondition","Vendor lifecycle unchanged.");
    if(archived)await requireVendorDependencyClear(tx,s,c.vendorId);
    // Restore keeps the existing identity, profile and historical assignments.
    // No new classification or duplicate identity is introduced.
    const record:VendorRecord={...old,revision:next,archived};
    const persisted={...record,version:VENDOR_VERSION,duplicateKeys:duplicateKeys(record.profile),
      operationId:c.operationId,actorId:uid,reason:c.reason,duplicateReview:null,fingerprint,
      changedAt:FieldValue.serverTimestamp()};
    tx.set(registry,{...s,version:VENDOR_VERSION,generation:g.generation+1});
    tx.set(target,persisted);tx.create(historyRef,persisted);
    tx.create(op,{fingerprint,propertyId:s.propertyId,vendorId:c.vendorId,revision:next,actorId:uid,
      changedAt:FieldValue.serverTimestamp()});
    return {record:vendorView(record,access.tax),replay:false};
  });
});

export const demoVendorSave=vendorSaveCallable(demoOnly);
export const stagingVendorSave=vendorSaveCallable(stagingMasterOnly,true);
export const demoVendorLifecycle=vendorLifecycleCallable(demoOnly);
export const stagingVendorLifecycle=vendorLifecycleCallable(stagingMasterOnly);
