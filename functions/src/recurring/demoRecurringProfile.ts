import { DocumentSnapshot,Timestamp } from "firebase-admin/firestore";
import { HttpsError } from "firebase-functions/v2/https";
import { check,exactKeys,object,paise,id } from "../finance/financeContract";
import { vendorId,VendorScope } from "../vendor/demoVendorAccess";
import { normalizedVendorName,validVendorType } from "../vendor/demoVendorProfile";
import { departments } from "../catalogue/demoCatalogueTypePolicy";
import { recurringKey,RecurringKey,schedule,Schedule } from "./recurringSchedule";
import { recurringTerms,recurringText,Terms } from "./recurringTerms";

export const RECURRING_VERSION="recurring-v1";
export const RECURRING_CAP=100; // bounded demo property registry, not operational capacity
export type AgreementProfile={name:string;vendorId:string;typeCode:string;department:string;schedule:Schedule;
  initial:Terms;variableReason:string;notes:string};
export type Candidate={agreementId:string;revision:number};
export type Review={candidates:Candidate[];reason:string};
export type DraftRecord=RecurringKey & {revision:number;status:"DRAFT";profile:AgreementProfile};
export function corruptRecurring():never {throw new HttpsError("failed-precondition","Recurring record requires review.");}
export function recurringRevision(v:unknown,min=0):number {
  const n=paise(v);check(n>=min&&n<Number.MAX_SAFE_INTEGER,"INVALID_REVISION");return n;
}
export function agreementProfile(raw:unknown):AgreementProfile{
  const v=object(raw);exactKeys(v,["name","vendorId","typeCode","department","schedule","initial","variableReason","notes"]);
  const name=recurringText(v.name,100,1),typeCode=v.typeCode,department=v.department;
  check(normalizedVendorName(name).length>0&&validVendorType(typeCode)&&typeof department==="string"&&departments.includes(department),"INVALID_PROFILE");
  const timing=schedule(v.schedule),initial=recurringTerms(v.initial);
  check(initial.effectiveDate===timing.firstDueDate,"INVALID_INITIAL_TERM");
  return {name,vendorId:vendorId(v.vendorId),typeCode,department,schedule:timing,initial,
    variableReason:recurringText(v.variableReason,300),notes:recurringText(v.notes,500)};
}
export function agreementReview(raw:unknown,s:VendorScope):Review|null{
  if(raw===null)return null;
  const v=object(raw);exactKeys(v,["candidates","reason"]);
  check(Array.isArray(v.candidates)&&v.candidates.length>0&&v.candidates.length<=RECURRING_CAP,"INVALID_CANDIDATES");
  const candidates=v.candidates.map(x=>{
    const c=object(x);exactKeys(c,["agreementId","revision"]);
    return {agreementId:recurringKey({...s,agreementId:c.agreementId}).agreementId,revision:recurringRevision(c.revision,1)};
  }).sort((a,b)=>a.agreementId<b.agreementId?-1:a.agreementId>b.agreementId?1:0);
  check(new Set(candidates.map(c=>c.agreementId)).size===candidates.length,"INVALID_CANDIDATES");
  return {candidates,reason:recurringText(v.reason,300,5)};
}
export function storedDraft(doc:DocumentSnapshot,s:VendorScope,expectedId=doc.id):DraftRecord{
  try{
    const v=object(doc.data());exactKeys(v,["hotelId","propertyId","agreementId","revision","status","profile",
      "version","operationId","actorId","reason","review","fingerprint","changedAt"]);
    check(v.version===RECURRING_VERSION&&v.hotelId===s.hotelId&&v.propertyId===s.propertyId&&
      v.agreementId===expectedId&&v.status==="DRAFT"&&v.changedAt instanceof Timestamp&&
      typeof v.fingerprint==="string"&&/^[0-9a-f]{64}$/.test(v.fingerprint),"INVALID_RECORD");
    id(v.operationId);id(v.actorId);recurringText(v.reason,300,5);agreementReview(v.review,s);
    return {...recurringKey({...s,agreementId:v.agreementId}),revision:recurringRevision(v.revision,1),
      status:"DRAFT",profile:agreementProfile(v.profile)};
  }catch{corruptRecurring();}
}
export function recurringView(record:DraftRecord,tax:boolean){
  const {initial,notes,variableReason,...basic}=record.profile;
  const {tax:declaration,...term}=initial;
  return {...record,profile:tax?record.profile:{...basic,initial:term},taxRestricted:!tax,state:"PREPARATION_ONLY"};
}
export function overlappingDraft(a:AgreementProfile,b:AgreementProfile):boolean{
  const endA=a.schedule.endDate??"9998-12-31",endB=b.schedule.endDate??"9998-12-31";
  return a.schedule.firstDueDate<=endB&&b.schedule.firstDueDate<=endA&&
    (a.vendorId===b.vendorId&&a.typeCode===b.typeCode||
      normalizedVendorName(a.name)===normalizedVendorName(b.name)||
      a.vendorId===b.vendorId&&a.initial.reference!==""&&normalizedVendorName(a.initial.reference)===normalizedVendorName(b.initial.reference));
}
