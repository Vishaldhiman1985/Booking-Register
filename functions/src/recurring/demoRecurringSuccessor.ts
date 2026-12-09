/** Atomic demo successor/renewal. Configuration only, never postings. */
import { getFirestore,FieldValue } from "firebase-admin/firestore";
import { HttpsError,onCall } from "firebase-functions/v2/https";
import { demoOnly } from "../catalogue/demoCatalogueBoundary";
import { stagingMasterOnly } from "../masters/stagingMasterBoundary";
import { validateRecurringClassification } from "../catalogue/demoCataloguePreference";
import { businessDate,check,date,exactKeys,hash,id,object } from "../finance/financeContract";
import { authorizeVendor,vendorCollection } from "../vendor/demoVendorAccess";
import { storedVendor } from "../vendor/demoVendorProfile";
import { authorizeRecurring,denyRecurring,recurringRegistry } from "./demoRecurringAccess";
import { AgreementRecord,AgreementProfile,Review,agreementProfile,agreementReview,recurringRevision,storedAgreement,
  recurringView,overlappingDraft,corruptRecurring,RECURRING_CAP,RECURRING_VERSION,agreementSnapshotHash } from "./demoRecurringProfile";
import { loadRecurringRegistry,readDependency,writeDependency,membersFor } from "./demoRecurringGuard";
import { boundary,recurringKey,RecurringKey } from "./recurringSchedule";
import { recurringText } from "./recurringTerms";

type Command=RecurringKey & {action:"CHECK"|"LINK";expectedRevision:number;successorId:string;
  profile:AgreementProfile;cutoff:string|null;operationId?:string;reason?:string;review?:Review|null};
function parse(raw:unknown):Command{
  try{
    const v=object(raw),keys=["hotelId","propertyId","agreementId","action","expectedRevision","successorId","profile","cutoff"];
    check(v.action==="CHECK"||v.action==="LINK","INVALID_ACTION");
    exactKeys(v,v.action==="CHECK"?keys:[...keys,"operationId","reason","review"]);
    const key=recurringKey({hotelId:v.hotelId,propertyId:v.propertyId,agreementId:v.agreementId});
    const successorId=recurringKey({hotelId:key.hotelId,propertyId:key.propertyId,agreementId:v.successorId}).agreementId;
    check(successorId!==key.agreementId,"INVALID_LINK");
    const base={...key,action:v.action,successorId,expectedRevision:recurringRevision(v.expectedRevision,1),
      profile:agreementProfile(v.profile),cutoff:v.cutoff===null?null:date(v.cutoff)};
    return v.action==="CHECK"?{...base,action:"CHECK"}:{...base,action:"LINK",operationId:id(v.operationId),
      reason:recurringText(v.reason,300,5),review:agreementReview(v.review,key)};
  }catch{throw new HttpsError("invalid-argument","Invalid recurring successor request.");}
}
function blocked():never{throw new HttpsError("failed-precondition","Recurring successor unavailable.");}
export function successorTransition(old:AgreementRecord,successorId:string,p:AgreementProfile,cutoff:string|null,today:string){
  date(today);
  if(old.successorId!==null||successorId===old.agreementId||p.schedule.startDate<today||
    old.revision+1>=Number.MAX_SAFE_INTEGER)blocked();
  let stop=old.stopFrom;
  if(old.status==="ACTIVE"){
    if(stop!==null||cutoff===null||cutoff<=today||!boundary(old.profile.schedule,cutoff)||
      p.schedule.startDate<cutoff||old.terms.length>1&&old.terms[old.terms.length-1].effectiveDate>=cutoff)blocked();
    stop=cutoff;
  }else{
    if((old.status!=="CLOSED"&&old.status!=="CANCELLED")||cutoff!==null)blocked();
    if(old.status==="CLOSED"&&(stop!==null?p.schedule.startDate<stop:
      old.profile.schedule.endDate===null||p.schedule.startDate<=old.profile.schedule.endDate))blocked();
  }
  const predecessor:AgreementRecord={...old,revision:old.revision+1,stopFrom:stop,successorId};
  const successor:AgreementRecord={hotelId:old.hotelId,propertyId:old.propertyId,agreementId:successorId,
    revision:1,status:"ACTIVE",profile:p,terms:[p.initial],stopFrom:null,predecessorId:old.agreementId,successorId:null};
  return {predecessor,successor};
}
const recurringSuccessorCallable=(boundary:()=>void)=>onCall(async request=>{
  boundary();if(!request.auth)throw new HttpsError("unauthenticated","Sign in required.");
  let uid:string;try{uid=id(request.auth.uid);}catch{denyRecurring();}
  const c=parse(request.data),s={hotelId:c.hotelId,propertyId:c.propertyId},db=getFirestore(),root=recurringRegistry(s);
  const collection=root.collection("agreements"),target=collection.doc(c.agreementId),nextRef=collection.doc(c.successorId);
  const revision=c.expectedRevision+1;
  if(revision>=Number.MAX_SAFE_INTEGER)corruptRecurring();
  const history=target.collection("revisions").doc(String(revision)),newHistory=nextRef.collection("revisions").doc("1");
  const op=c.action==="LINK"?db.doc("hotels/"+s.hotelId+"/vendorOperations/"+c.operationId):null;
  const fingerprint=hash([RECURRING_VERSION,c,uid]);
  return db.runTransaction(async tx=>{
    await authorizeRecurring(tx,s,uid,["READ","MANAGE","TAX"]);
    await authorizeVendor(tx,s,uid,["READ"]);
    const [current,existing,prior,newPrior]=await tx.getAll(target,nextRef,history,newHistory);
    if(!current.exists)throw new HttpsError("not-found","Agreement not found.");
    const old=storedAgreement(current,s);
    if(op){
      const operation=await tx.get(op);
      if(operation.exists){
        if(operation.get("kind")!==RECURRING_VERSION||operation.get("fingerprint")!==fingerprint||
          operation.get("propertyId")!==s.propertyId||operation.get("agreementId")!==c.agreementId||
          operation.get("successorId")!==c.successorId||operation.get("actorId")!==uid||operation.get("revision")!==revision)
          throw new HttpsError("already-exists","Operation conflict.");
        const a=storedAgreement(prior,s,c.agreementId),b=storedAgreement(newPrior,s,c.successorId);
        const previous=storedAgreement(await tx.get(target.collection("revisions").doc(String(c.expectedRevision))),s,c.agreementId);
        const expected=successorTransition(previous,c.successorId,c.profile,c.cutoff,date(operation.get("businessDate")));
        if(!existing.exists||previous.revision!==c.expectedRevision||old.revision<revision||old.successorId!==c.successorId||
          storedAgreement(existing,s).predecessorId!==c.agreementId||
          agreementSnapshotHash(a)!==agreementSnapshotHash(expected.predecessor)||
          agreementSnapshotHash(b)!==agreementSnapshotHash(expected.successor))corruptRecurring();
        for(const h of [prior,newPrior])if(h.get("fingerprint")!==fingerprint||h.get("operationId")!==c.operationId||
          h.get("actorId")!==uid||h.get("reason")!==c.reason||hash(agreementReview(h.get("review"),s))!==hash(c.review))corruptRecurring();
        return {predecessor:recurringView(a,true),successor:recurringView(b,true),replay:true};
      }
    }
    if(old.revision!==c.expectedRevision)throw new HttpsError("aborted","Agreement revision changed.");
    if(existing.exists)throw new HttpsError("already-exists","Successor already exists.");
    if(prior.exists||newPrior.exists)corruptRecurring();
    const registry=await loadRecurringRegistry(tx,s);
    if(registry.count>=RECURRING_CAP)blocked();
    const today=businessDate(Date.now()),{predecessor,successor}=successorTransition(old,c.successorId,c.profile,c.cutoff,today);
    const ids=[...new Set([old.profile.vendorId,c.profile.vendorId])];
    const vendors=await tx.getAll(...ids.map(v=>vendorCollection(s).doc(v)));
    for(const doc of vendors){
      if(!doc.exists)blocked();
      const v=storedVendor(doc,s);
      if(doc.id===old.profile.vendorId&&old.status==="ACTIVE"&&(v.archived||!v.profile.typeCodes.includes(old.profile.typeCode)))corruptRecurring();
      if(doc.id===c.profile.vendorId&&(v.archived||!v.profile.typeCodes.includes(c.profile.typeCode)))blocked();
      await readDependency(tx,s,doc.id,registry.rows,doc.id===c.profile.vendorId&&!(doc.id===old.profile.vendorId&&old.status==="ACTIVE"));
    }
    await validateRecurringClassification(tx,s,c.profile.typeCode,c.profile.department,c.profile.variableReason);
    // Conservative review includes the still-open predecessor until the scheduled stop commits.
    const matches=registry.rows.filter(r=>(r.status==="DRAFT"||r.status==="ACTIVE")&&
      overlappingDraft(c.profile,r.profile,r.stopFrom)).map(r=>({agreementId:r.agreementId,revision:r.revision}))
      .sort((a,b)=>a.agreementId<b.agreementId?-1:a.agreementId>b.agreementId?1:0);
    if(c.action==="CHECK")return {candidates:matches};
    if(matches.length?!c.review||hash(matches)!==hash(c.review.candidates):c.review!==null)
      throw new HttpsError("failed-precondition","Review current duplicate candidates.");
    const rows=[...registry.rows.map(r=>r.agreementId===c.agreementId?predecessor:r),successor];
    const audit={version:RECURRING_VERSION,operationId:c.operationId,actorId:uid,reason:c.reason,review:c.review,
      fingerprint,changedAt:FieldValue.serverTimestamp()};
    const a={...predecessor,...audit},b={...successor,...audit};
    tx.set(root,{...s,version:RECURRING_VERSION,generation:registry.generation+1,count:registry.count+1});
    tx.set(target,a);tx.create(history,a);tx.create(nextRef,b);tx.create(newHistory,b);
    tx.create(op!,{kind:RECURRING_VERSION,fingerprint,propertyId:s.propertyId,agreementId:c.agreementId,
      successorId:c.successorId,actorId:uid,revision,businessDate:today,changedAt:FieldValue.serverTimestamp()});
    for(const v of ids)writeDependency(tx,s,v,membersFor(rows,v));
    return {predecessor:recurringView(predecessor,true),successor:recurringView(successor,true),replay:false};
  });
});

export const demoRecurringSuccessor=recurringSuccessorCallable(demoOnly);
export const stagingRecurringSuccessor=recurringSuccessorCallable(stagingMasterOnly);
