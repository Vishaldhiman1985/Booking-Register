/** First Step 5D slice: authenticated draft preparation only. No activation or financial write. */
import { getFirestore,FieldValue } from "firebase-admin/firestore";
import { HttpsError,onCall } from "firebase-functions/v2/https";
import { demoOnly } from "../catalogue/demoCatalogueBoundary";
import { stagingMasterOnly } from "../masters/stagingMasterBoundary";
import { validateRecurringClassification } from "../catalogue/demoCataloguePreference";
import { check,exactKeys,hash,id,object } from "../finance/financeContract";
import { authorizeVendor,vendorCollection } from "../vendor/demoVendorAccess";
import { storedVendor } from "../vendor/demoVendorProfile";
import { authorizeRecurring,denyRecurring,recurringRegistry } from "./demoRecurringAccess";
import { agreementProfile,agreementReview,AgreementProfile,Review,AgreementRecord,storedAgreement,recurringRevision,
  recurringView,overlappingDraft,corruptRecurring,RECURRING_VERSION,RECURRING_CAP } from "./demoRecurringProfile";
import { recurringKey,RecurringKey } from "./recurringSchedule";
import { recurringText } from "./recurringTerms";
import { recurringReviewRequired } from "./demoRecurringEligibility";
type Base=RecurringKey & {expectedRevision:number;profile:AgreementProfile};
type Save=Base & {action:"SAVE";operationId:string;reason:string;review:Review|null};
type Command=(RecurringKey & {action:"READ"})|(Base & {action:"CHECK"})|Save;
function parse(raw:unknown):Command{
  try{
    const v=object(raw),keys=["hotelId","propertyId","agreementId","action"];
    const key=recurringKey({hotelId:v.hotelId,propertyId:v.propertyId,agreementId:v.agreementId});
    if(v.action==="READ"){exactKeys(v,keys);return {...key,action:"READ"};}
    const base:Base={...key,expectedRevision:recurringRevision(v.expectedRevision),profile:agreementProfile(v.profile)};
    if(v.action==="CHECK"){exactKeys(v,[...keys,"expectedRevision","profile"]);return {...base,action:"CHECK"};}
    exactKeys(v,[...keys,"expectedRevision","profile","operationId","reason","review"]);check(v.action==="SAVE","INVALID_ACTION");
    return {...base,action:"SAVE",operationId:id(v.operationId),reason:recurringText(v.reason,300,5),
      review:agreementReview(v.review,{hotelId:key.hotelId,propertyId:key.propertyId})};
  }catch{throw new HttpsError("invalid-argument","Invalid recurring draft request.");}
}
const recurringDraftCallable=(boundary:()=>void)=>onCall(async request=>{
  boundary();if(!request.auth)throw new HttpsError("unauthenticated","Sign in required.");
  let uid:string;try{uid=id(request.auth.uid);}catch{denyRecurring();}
  const c=parse(request.data),s={hotelId:c.hotelId,propertyId:c.propertyId},db=getFirestore(),registry=recurringRegistry(s);
  const collection=registry.collection("agreements"),target=collection.doc(c.agreementId);
  return db.runTransaction(async tx=>{
    const access=await authorizeRecurring(tx,s,uid,c.action==="READ"?["READ"]:["READ","MANAGE","TAX"]);
    if(c.action==="READ"){
      const doc=await tx.get(target);
      if(!doc.exists)return {record:null};
      const record=storedAgreement(doc,s);
      return {record:{...recurringView(record,access.tax),classificationReviewRequired:await recurringReviewRequired(tx,record)}};
    }
    await authorizeVendor(tx,s,uid,["READ"]);
    const [guard,current]=await tx.getAll(registry,target);
    const old=current.exists?storedAgreement(current,s):null;
    let generation=0,count=0;
    if(guard.exists){
      const g=guard.data();
      if(!g||g.version!==RECURRING_VERSION||g.hotelId!==s.hotelId||g.propertyId!==s.propertyId||
        !Number.isSafeInteger(g.generation)||g.generation<1||g.generation>=Number.MAX_SAFE_INTEGER||
        !Number.isSafeInteger(g.count)||g.count<1||g.count>RECURRING_CAP)corruptRecurring();
      generation=g.generation;count=g.count;
    }else if(!(await tx.get(collection.limit(1))).empty)corruptRecurring();
    const next=c.expectedRevision+1;
    if(next>=Number.MAX_SAFE_INTEGER)corruptRecurring();
    const op=c.action==="SAVE"?db.doc("hotels/"+s.hotelId+"/vendorOperations/"+c.operationId):null;
    const historyRef=target.collection("revisions").doc(String(next));
    const fingerprint=c.action==="SAVE"?hash([RECURRING_VERSION,c,uid]):null;
    if(c.action==="SAVE"&&op){
      const [operation,history]=await tx.getAll(op,historyRef);
      if(operation.exists){
        if(operation.get("kind")!==RECURRING_VERSION||operation.get("fingerprint")!==fingerprint||
          operation.get("propertyId")!==s.propertyId||operation.get("agreementId")!==c.agreementId||
          operation.get("actorId")!==uid||operation.get("revision")!==next)
          throw new HttpsError("already-exists","Operation conflict.");
        const prior=storedAgreement(history,s,c.agreementId);
        if(!old||old.revision<next||prior.revision!==next||hash(prior.profile)!==hash(c.profile)||
          history.get("fingerprint")!==fingerprint||history.get("actorId")!==uid||
          history.get("operationId")!==c.operationId||history.get("reason")!==c.reason||
          prior.status!=="DRAFT"||hash(history.get("review"))!==hash(c.review))corruptRecurring();
        return {record:recurringView(prior,true),replay:true};
      }
      // A stale new command can legitimately point to an existing historical revision.
      // Exact retries were resolved above. Check optimistic concurrency before
      // treating an occupied next revision as an inconsistent history.
      if((old?.revision??0)!==c.expectedRevision)
        throw new HttpsError("aborted","Agreement revision changed.");
      if(history.exists)corruptRecurring();
    }
    if((old?.revision??0)!==c.expectedRevision)throw new HttpsError("aborted","Agreement revision changed.");
    if(old&&old.status!=="DRAFT")throw new HttpsError("failed-precondition","Only drafts can be edited.");
    const vendor=await tx.get(vendorCollection(s).doc(c.profile.vendorId));
    if(!vendor.exists)throw new HttpsError("failed-precondition","Vendor unavailable.");
    const v=storedVendor(vendor,s);
    if(v.archived||!v.profile.typeCodes.includes(c.profile.typeCode))
      throw new HttpsError("failed-precondition","Vendor classification unavailable.");
    await validateRecurringClassification(tx,s,c.profile.typeCode,c.profile.department,c.profile.variableReason);
    // Demo registry is deliberately bounded; fail closed on missing or extra rows.
    const rows=await tx.get(collection.limit(RECURRING_CAP+1));
    if(rows.size!==count||rows.size>RECURRING_CAP)corruptRecurring();
    const matches=rows.docs.map(d=>storedAgreement(d,s)).filter(r=>r.agreementId!==c.agreementId&&(r.status==="DRAFT"||r.status==="ACTIVE")&&overlappingDraft(c.profile,r.profile,r.stopFrom))
      .map(r=>({agreementId:r.agreementId,revision:r.revision})).sort((a,b)=>a.agreementId<b.agreementId?-1:a.agreementId>b.agreementId?1:0);
    if(c.action==="CHECK")return {candidates:matches};
    if(matches.length? !c.review||hash(matches)!==hash(c.review.candidates):c.review!==null)
      throw new HttpsError("failed-precondition","Review current duplicate candidates.");
    if(!old&&count>=RECURRING_CAP)throw new HttpsError("failed-precondition","Demo agreement limit reached.");
    const record:AgreementRecord={...s,agreementId:c.agreementId,revision:next,status:"DRAFT",profile:c.profile,stopFrom:null,terms:[c.profile.initial],predecessorId:null,successorId:null};
    const persisted={...record,version:RECURRING_VERSION,operationId:c.operationId,actorId:uid,
      reason:c.reason,review:c.review,fingerprint,changedAt:FieldValue.serverTimestamp()};
    tx.set(registry,{...s,version:RECURRING_VERSION,generation:generation+1,count:count+(old?0:1)});
    tx.set(target,persisted);tx.create(historyRef,persisted);
    tx.create(op!,{kind:RECURRING_VERSION,fingerprint,propertyId:s.propertyId,agreementId:c.agreementId,
      actorId:uid,revision:next,changedAt:FieldValue.serverTimestamp()});
    return {record:recurringView(record,true),replay:false};
  });
});

export const demoRecurringDraft=recurringDraftCallable(demoOnly);
export const stagingRecurringDraft=recurringDraftCallable(stagingMasterOnly);
