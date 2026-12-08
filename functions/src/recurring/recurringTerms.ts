/** Pure contract terms and declaration validation. No tax or ledger operations. */
import { check,date,exactKeys,object,paise,positive } from "../finance/financeContract";
import { boundary,Schedule,schedule } from "./recurringSchedule";
export type TaxTreatment="UNKNOWN"|"REVIEW_REQUIRED"|"NON_GST"|"FORWARD_CHARGE"|"REVERSE_CHARGE";
export type AmountBasis="UNKNOWN"|"NOT_APPLICABLE"|"EXCLUSIVE"|"INCLUSIVE";
export type TaxDeclaration={treatment:TaxTreatment;amountBasis:AmountBasis;declaredRateBps:number|null;sacHsn:string;reviewNote:string};
export type Terms={effectiveDate:string;amountPaise:number;tax:TaxDeclaration;reference:string};
export function recurringText(raw:unknown,max:number,min=0):string{
  check(typeof raw==="string"&&raw===raw.trim()&&raw.length>=min&&raw.length<=max&&!/[\u0000-\u001f\u007f-\u009f]/.test(raw),"INVALID_TEXT");
  return raw;
}
export function taxDeclaration(raw:unknown):TaxDeclaration{
  const v=object(raw);exactKeys(v,["treatment","amountBasis","declaredRateBps","sacHsn","reviewNote"]);
  const treatment=v.treatment,amountBasis=v.amountBasis;
  check(treatment==="UNKNOWN"||treatment==="REVIEW_REQUIRED"||treatment==="NON_GST"||treatment==="FORWARD_CHARGE"||treatment==="REVERSE_CHARGE","INVALID_TREATMENT");
  check(amountBasis==="UNKNOWN"||amountBasis==="NOT_APPLICABLE"||amountBasis==="EXCLUSIVE"||amountBasis==="INCLUSIVE","INVALID_BASIS");
  const declaredRateBps=v.declaredRateBps===null?null:paise(v.declaredRateBps);
  check(declaredRateBps===null||declaredRateBps>=0&&declaredRateBps<=10000,"INVALID_RATE");
  const sacHsn=recurringText(v.sacHsn,8);
  check(sacHsn===""||/^[0-9]{4,8}$/.test(sacHsn),"INVALID_CODE");
  if(treatment==="UNKNOWN"||treatment==="REVIEW_REQUIRED")check(amountBasis==="UNKNOWN"&&declaredRateBps===null,"INVALID_BASIS");
  else if(treatment==="NON_GST")check(amountBasis==="NOT_APPLICABLE"&&declaredRateBps===null,"INVALID_BASIS");
  else check(amountBasis!=="NOT_APPLICABLE","INVALID_BASIS");
  return {treatment,amountBasis,declaredRateBps,sacHsn,reviewNote:recurringText(v.reviewNote,500)};
}
export function recurringTerms(raw:unknown):Terms{
  const v=object(raw);exactKeys(v,["effectiveDate","amountPaise","tax","reference"]);
  return {effectiveDate:date(v.effectiveDate),amountPaise:positive(v.amountPaise),tax:taxDeclaration(v.tax),reference:recurringText(v.reference,200)};
}
export function validateTerms(s:Schedule,raw:unknown):Terms[]{
  check(Array.isArray(raw)&&raw.length>=1&&raw.length<=1000,"INVALID_TERMS");
  const terms=raw.map(recurringTerms);
  check(terms[0].effectiveDate===s.firstDueDate&&terms.every((t,i)=>boundary(s,t.effectiveDate)&&(i===0||terms[i-1].effectiveDate<t.effectiveDate)),"INVALID_TERMS");
  return terms;
}
export function reviseTerms(rawSchedule:unknown,rawTerms:unknown,rawReplacement:unknown,rawToday:unknown,reason:unknown,rawStop:unknown=null):Terms[]{
  const s=schedule(rawSchedule),terms=validateTerms(s,rawTerms),replacement=recurringTerms(rawReplacement),today=date(rawToday);
  recurringText(reason,300,5);
  const stop=rawStop===null?null:date(rawStop);
  check(stop===null||boundary(s,stop),"INVALID_CUTOFF");
  const last=terms[terms.length-1];
  check(terms.length<1000&&(terms.length===1||last.effectiveDate<=today),"PENDING_REVISION");
  check(replacement.effectiveDate>today&&replacement.effectiveDate>last.effectiveDate&&(stop===null||replacement.effectiveDate<stop),"INVALID_EFFECTIVE_DATE");
  return validateTerms(s,[...terms,replacement]);
}
export function cancelPendingTerms(rawSchedule:unknown,rawTerms:unknown,rawToday:unknown,reason:unknown):Terms[]{
  const terms=validateTerms(schedule(rawSchedule),rawTerms),today=date(rawToday);recurringText(reason,300,5);
  check(terms.length>1&&terms[terms.length-1].effectiveDate>today,"NO_PENDING_REVISION");
  return terms.slice(0,-1);
}
