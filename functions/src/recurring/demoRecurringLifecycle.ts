/** Demo recurring lifecycle only; no financial posting or automated state changes. */
import { getFirestore,FieldValue } from "firebase-admin/firestore";
import { HttpsError,onCall } from "firebase-functions/v2/https";
import { demoOnly } from "../catalogue/demoCatalogueBoundary";
import { validateRecurringClassification } from "../catalogue/demoCataloguePreference";
import { businessDate,check,date,exactKeys,hash,id,object } from "../finance/financeContract";
import { authorizeVendor,vendorCollection } from "../vendor/demoVendorAccess";
import { storedVendor } from "../vendor/demoVendorProfile";
import { authorizeRecurring,denyRecurring,recurringRegistry } from "./demoRecurringAccess";
import { AgreementRecord,Review,agreementReview,recurringRevision,storedAgreement,recurringView,
  overlappingDraft,corruptRecurring,RECURRING_VERSION } from "./demoRecurringProfile";
import { loadRecurringRegistry,readDependency,writeDependency,membersFor } from "./demoRecurringGuard";
import { boundary,recurringKey,RecurringKey } from "./recurringSchedule";
import { recurringText } from "./recurringTerms";

type Action="ACTIVATE"|"SCHEDULE_STOP"|"FINALIZE_CLOSE"|"CANCEL";
type Command=RecurringKey & {action:Action;expectedRevision:number;operationId:string;reason:string;review:Review|null;cutoff:string|null};
function parse(raw:unknown):Command{
  try{
    const v=object(raw);exactKeys(v,["hotelId","propertyId","agreementId","action","expectedRevision","operationId","reason","review","cutoff"]);
    const key=recurringKey({hotelId:v.hotelId,propertyId:v.propertyId,agreementId:v.agreementId});
    check(v.action==="ACTIVATE"||v.action==="SCHEDULE_STOP"||v.action==="FINALIZE_CLOSE"||v.action==="CANCEL","INVALID_ACTION");
    const review=agreementReview(v.review,key),cutoff=v.cutoff===null?null:date(v.cutoff);
    check((v.action==="ACTIVATE"||review===null)&&(v.action==="SCHEDULE_STOP"?cutoff!==null:cutoff===null),"INVALID_ACTION_FIELDS");
    return {...key,action:v.action,expectedRevision:recurringRevision(v.expectedRevision,1),operationId:id(v.operationId),
      reason:recurringText(v.reason,300,5),review,cutoff};
  }catch{throw new HttpsError("invalid-argument","Invalid recurring lifecycle request.");}
}
function blocked():never{throw new HttpsError("failed-precondition","Recurring lifecycle change unavailable.");}
/** Trusted caller supplies current business date. No client clock or issued-bill assumption. */
export function lifecycleTransition(old:AgreementRecord,action:Action,today:string,cutoff:string|null):AgreementRecord{
  date(today);
  const s=old.profile.schedule,next={...old,revision:old.revision+1};
  if(next.revision>=Number.MAX_SAFE_INTEGER)corruptRecurring();
  switch(action){
    case "ACTIVATE":
      if(old.status!=="DRAFT"||s.endDate!==null&&s.endDate<today)blocked();
      return {...next,status:"ACTIVE"};
    case "SCHEDULE_STOP":
      if(old.status!=="ACTIVE"||old.stopFrom!==null||cutoff===null||cutoff<=today||!boundary(s,cutoff))blocked();
      return {...next,stopFrom:cutoff};
    case "FINALIZE_CLOSE":
      if(old.status!=="ACTIVE"||!(old.stopFrom!==null&&today>=old.stopFrom||s.endDate!==null&&today>s.endDate))blocked();
      return {...next,status:"CLOSED"};
    case "CANCEL":
      if(old.status!=="DRAFT"&&!(old.status==="ACTIVE"&&today<s.firstDueDate))blocked();
      return {...next,status:"CANCELLED"};
  }
}
export const demoRecurringLifecycle=onCall(async request=>{
  demoOnly();if(!request.auth)throw new HttpsError("unauthenticated","Sign in required.");
  let uid:string;try{uid=id(request.auth.uid);}catch{denyRecurring();}
  const c=parse(request.data),s={hotelId:c.hotelId,propertyId:c.propertyId},db=getFirestore(),root=recurringRegistry(s);
  const target=root.collection("agreements").doc(c.agreementId),next=c.expectedRevision+1;
  if(next>=Number.MAX_SAFE_INTEGER)corruptRecurring();
  const history=target.collection("revisions").doc(String(next)),op=db.doc("hotels/"+s.hotelId+"/vendorOperations/"+c.operationId);
  const fingerprint=hash([RECURRING_VERSION,c,uid]);
  return db.runTransaction(async tx=>{
    await authorizeRecurring(tx,s,uid,["READ","MANAGE","TAX"]);
    await authorizeVendor(tx,s,uid,["READ"]);
    const [current,operation,priorHistory]=await tx.getAll(target,op,history);
    if(!current.exists)throw new HttpsError("not-found","Agreement not found.");
    const old=storedAgreement(current,s);
    if(operation.exists){
      if(operation.get("kind")!==RECURRING_VERSION||operation.get("fingerprint")!==fingerprint||
        operation.get("propertyId")!==s.propertyId||operation.get("agreementId")!==c.agreementId||
        operation.get("actorId")!==uid||operation.get("revision")!==next)
        throw new HttpsError("already-exists","Operation conflict.");
      const prior=storedAgreement(priorHistory,s,c.agreementId);
      const status=c.action==="CANCEL"?"CANCELLED":c.action==="FINALIZE_CLOSE"?"CLOSED":"ACTIVE";
      if(old.revision<next||prior.revision!==next||prior.status!==status||
        (c.action==="SCHEDULE_STOP"&&prior.stopFrom!==c.cutoff)||
        priorHistory.get("fingerprint")!==fingerprint||priorHistory.get("actorId")!==uid||
        priorHistory.get("operationId")!==c.operationId||priorHistory.get("reason")!==c.reason||
        hash(agreementReview(priorHistory.get("review"),s))!==hash(c.review))corruptRecurring();
      return {record:recurringView(prior,true),replay:true};
    }
    if(old.revision!==c.expectedRevision)throw new HttpsError("aborted","Agreement revision changed.");
    if(priorHistory.exists)corruptRecurring();
    const registry=await loadRecurringRegistry(tx,s);
    const record=lifecycleTransition(old,c.action,businessDate(Date.now()),c.cutoff);
    const vendor=await tx.get(vendorCollection(s).doc(old.profile.vendorId));
    if(!vendor.exists)blocked();
    const v=storedVendor(vendor,s);
    if(old.status==="ACTIVE"&&(v.archived||!v.profile.typeCodes.includes(old.profile.typeCode)))corruptRecurring();
    if(c.action==="ACTIVATE"){
      if(v.archived||!v.profile.typeCodes.includes(old.profile.typeCode))blocked();
      await validateRecurringClassification(tx,s,old.profile.typeCode,old.profile.department,old.profile.variableReason);
      const matches=registry.rows.filter(r=>r.agreementId!==c.agreementId&&(r.status==="DRAFT"||r.status==="ACTIVE")&&
        overlappingDraft(old.profile,r.profile,r.stopFrom)).map(r=>({agreementId:r.agreementId,revision:r.revision}))
        .sort((a,b)=>a.agreementId<b.agreementId?-1:a.agreementId>b.agreementId?1:0);
      if(matches.length?!c.review||hash(matches)!==hash(c.review.candidates):c.review!==null)
        throw new HttpsError("failed-precondition","Review current duplicate candidates.");
    }
    // Draft cancellation creates no dependency. All changes touching ACTIVE validate and update the guard.
    const changesDependency=old.status==="ACTIVE"||record.status==="ACTIVE";
    if(changesDependency)await readDependency(tx,s,old.profile.vendorId,registry.rows,old.status==="DRAFT");
    const members=changesDependency?membersFor(registry.rows.map(r=>r.agreementId===c.agreementId?record:r),old.profile.vendorId):null;
    const data={...record,version:RECURRING_VERSION,operationId:c.operationId,actorId:uid,
      reason:c.reason,review:c.review,fingerprint,changedAt:FieldValue.serverTimestamp()};
    tx.set(root,{...s,version:RECURRING_VERSION,generation:registry.generation+1,count:registry.count});
    tx.set(target,data);tx.create(history,data);
    tx.create(op,{kind:RECURRING_VERSION,fingerprint,propertyId:s.propertyId,agreementId:c.agreementId,
      actorId:uid,revision:next,changedAt:FieldValue.serverTimestamp()});
    if(members!==null)writeDependency(tx,s,old.profile.vendorId,members);
    return {record:recurringView(record,true),replay:false};
  });
});
