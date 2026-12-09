/** Step 4D: demo-only opening evidence preparation, never financial posting. */
import { getFirestore,FieldValue,Timestamp,DocumentSnapshot } from "firebase-admin/firestore";
import { HttpsError,onCall } from "firebase-functions/v2/https";
import { demoOnly } from "../catalogue/demoCatalogueBoundary";
import { stagingMasterOnly } from "../masters/stagingMasterBoundary";
import { id,object,exactKeys,check,paise,date,hash } from "../finance/financeContract";
import { authorizeVendor,denyVendor,vendorCollection,vendorId,VendorScope } from "./demoVendorAccess";
import { storedVendor } from "./demoVendorProfile";

const VERSION="vendor-opening-draft-v1";
const STATE="PREPARATION_ONLY";
type Key=VendorScope & {vendorId:string};
type Draft={payablePaise:number|null;advancePaise:number|null;effectiveDate:string;reference:string;reason:string};
type Read=Key & {action:"READ";revision:number|null};
type Save=Key & {action:"SAVE";expectedRevision:number;expectedVendorRevision:number;operationId:string;draft:Draft};
type Record=Key & {revision:number;vendorRevision:number;draft:Draft;actorId:string;operationId:string;fingerprint:string};
function rev(v:unknown,min:number):number {
  const n=paise(v);check(n>=min && n<Number.MAX_SAFE_INTEGER,"INVALID_REVISION");return n;
}
function amount(v:unknown):number|null {
  if(v===null)return null;
  const n=paise(v);check(n>=0,"INVALID_AMOUNT");return n;
}
function boundedText(v:unknown,min:number,max:number):string {
  check(typeof v==="string" && v===v.trim() && v.length>=min && v.length<=max &&
    !/[\u0000-\u001f\u007f-\u009f]/.test(v),"INVALID_TEXT");
  return v;
}
function draft(raw:unknown):Draft {
  const v=object(raw);exactKeys(v,["payablePaise","advancePaise","effectiveDate","reference","reason"]);
  return {payablePaise:amount(v.payablePaise),advancePaise:amount(v.advancePaise),effectiveDate:date(v.effectiveDate),
    reference:boundedText(v.reference,1,200),reason:boundedText(v.reason,5,300)};
}
function parse(raw:unknown):Read|Save {
  try {
    const v=object(raw),keys=["hotelId","propertyId","vendorId","action"];
    const key:Key={hotelId:id(v.hotelId),propertyId:id(v.propertyId),vendorId:vendorId(v.vendorId)};
    if(v.action==="READ"){
      exactKeys(v,[...keys,"revision"]);
      return {...key,action:"READ",revision:v.revision===null?null:rev(v.revision,1)};
    }
    exactKeys(v,[...keys,"expectedRevision","expectedVendorRevision","operationId","draft"]);
    check(v.action==="SAVE","INVALID_ACTION");
    return {...key,action:"SAVE",expectedRevision:rev(v.expectedRevision,0),
      expectedVendorRevision:rev(v.expectedVendorRevision,1),operationId:id(v.operationId),draft:draft(v.draft)};
  }catch{throw new HttpsError("invalid-argument","Invalid opening preparation request.");}
}
function corrupt():never {throw new HttpsError("failed-precondition","Opening draft requires review.");}
function stored(doc:DocumentSnapshot,key:Key):Record {
  try {
    const v=object(doc.data());exactKeys(v,["hotelId","propertyId","vendorId","version","state",
      "revision","vendorRevision","draft","actorId","operationId","fingerprint","changedAt"]);
    check(v.version===VERSION && v.state===STATE && v.hotelId===key.hotelId &&
      v.propertyId===key.propertyId && v.vendorId===key.vendorId && v.changedAt instanceof Timestamp &&
      typeof v.fingerprint==="string" && /^[0-9a-f]{64}$/.test(v.fingerprint),"INVALID_RECORD");
    const record:Record={...key,revision:rev(v.revision,1),vendorRevision:rev(v.vendorRevision,1),
      draft:draft(v.draft),actorId:id(v.actorId),operationId:id(v.operationId),fingerprint:v.fingerprint};
    const command:Save={...key,action:"SAVE",expectedRevision:record.revision-1,
      expectedVendorRevision:record.vendorRevision,operationId:record.operationId,draft:record.draft};
    check(hash([VERSION,command,record.actorId])===record.fingerprint,"INVALID_FINGERPRINT");
    return record;
  }catch{corrupt();}
}
function view(r:Record){
  const {fingerprint,...publicRecord}=r;
  return {...publicRecord,state:STATE};
}

const vendorOpeningCallable=(boundary:()=>void)=>onCall(async request=>{
  boundary();
  if(!request.auth)throw new HttpsError("unauthenticated","Sign in required.");
  let uid:string;try{uid=id(request.auth.uid);}catch{denyVendor();}
  const c=parse(request.data),key={hotelId:c.hotelId,propertyId:c.propertyId,vendorId:c.vendorId};
  const db=getFirestore(),vendor=vendorCollection(key).doc(key.vendorId);
  const currentRef=vendor.collection("openingDraft").doc("current");
  return db.runTransaction(async tx=>{
    // Finance preparation permission is independent of master editing and tax access.
    await authorizeVendor(tx,key,uid,["READ","OPENING_PREPARE"]);
    const [v,current]=await tx.getAll(vendor,currentRef);
    if(!v.exists)throw new HttpsError("not-found","Vendor not found.");
    const master=storedVendor(v,key);
    const old=current.exists?stored(current,key):null;
    if(old && old.vendorRevision>master.revision)corrupt();
    if(c.action==="READ"){
      if(c.revision===null)return {record:old?view(old):null,state:STATE};
      if(!old || c.revision>old.revision)throw new HttpsError("not-found","Opening revision not found.");
      const h=stored(await tx.get(currentRef.collection("revisions").doc(String(c.revision))),key);
      if(h.revision!==c.revision || h.vendorRevision>master.revision ||
        (h.revision===old.revision && h.fingerprint!==old.fingerprint))corrupt();
      return {record:view(h),state:STATE};
    }
    const next=c.expectedRevision+1;
    if(next>=Number.MAX_SAFE_INTEGER)throw new HttpsError("failed-precondition","Opening revision exhausted.");
    const opRef=db.doc("hotels/"+key.hotelId+"/vendorOperations/"+c.operationId);
    const historyRef=currentRef.collection("revisions").doc(String(next));
    const [op,history]=await tx.getAll(opRef,historyRef);
    const fingerprint=hash([VERSION,c,uid]);
    if(op.exists){
      if(op.get("kind")!==VERSION || op.get("fingerprint")!==fingerprint || op.get("propertyId")!==key.propertyId ||
        op.get("vendorId")!==key.vendorId || op.get("revision")!==next || op.get("actorId")!==uid)
        throw new HttpsError("already-exists","Operation conflict.");
      const prior=stored(history,key);
      if(!old || old.revision<next || prior.revision!==next || prior.fingerprint!==fingerprint ||
        (old.revision===next && old.fingerprint!==fingerprint))corrupt();
      return {record:view(prior),state:STATE,replay:true};
    }
    if(master.revision!==c.expectedVendorRevision || (old?.revision??0)!==c.expectedRevision)
      throw new HttpsError("aborted","Opening or vendor revision changed.");
    if(master.archived)throw new HttpsError("failed-precondition","Restore vendor before preparing opening draft.");
    if(history.exists)corrupt();
    const record:Record={...key,revision:next,vendorRevision:master.revision,draft:c.draft,
      actorId:uid,operationId:c.operationId,fingerprint};
    const persisted={...record,version:VERSION,state:STATE,changedAt:FieldValue.serverTimestamp()};
    // These three preparation records are the only writes. No financial source,
    // ledger, balance, payment, vendor master or tax record is updated.
    tx.set(currentRef,persisted);tx.create(historyRef,persisted);
    tx.create(opRef,{kind:VERSION,fingerprint,propertyId:key.propertyId,vendorId:key.vendorId,
      revision:next,actorId:uid,changedAt:FieldValue.serverTimestamp()});
    return {record:view(record),state:STATE,replay:false};
  });
});

export const demoVendorOpening=vendorOpeningCallable(demoOnly);
export const stagingVendorOpening=vendorOpeningCallable(stagingMasterOnly);
