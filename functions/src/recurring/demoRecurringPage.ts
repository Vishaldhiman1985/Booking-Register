/** Bounded demo-only recurring projections. No posting, calculation of tax or financial writes. */
import { getFirestore,Timestamp } from "firebase-admin/firestore";
import { HttpsError,onCall } from "firebase-functions/v2/https";
import { demoOnly } from "../catalogue/demoCatalogueBoundary";
import { stagingMasterOnly } from "../masters/stagingMasterBoundary";
import { id,object,exactKeys,check,date,paise } from "../finance/financeContract";
import { authorizeVendor,vendorCollection } from "../vendor/demoVendorAccess";
import { normalizedVendorName,storedVendor,validVendorType } from "../vendor/demoVendorProfile";
import { authorizeRecurring,denyRecurring,recurringRegistry } from "./demoRecurringAccess";
import { loadRecurringRegistry } from "./demoRecurringGuard";
import { AgreementStatus,storedAgreement,recurringView,corruptRecurring,recurringRevision,agreementSnapshotHash } from "./demoRecurringProfile";
import { recurringKey,RecurringKey,forecast } from "./recurringSchedule";
import { recurringText } from "./recurringTerms";
import { recurringReviewRequired } from "./demoRecurringEligibility";

type Cursor={propertyId:string;after:string|null};
type Search={action:"SEARCH";hotelId:string;propertyIds:string[];limit:number;cursor:Cursor|null;
  mode:"NONE"|"NAME"|"VENDOR"|"REFERENCE";query:string;status:AgreementStatus|null;typeCode:string|null};
type History=RecurringKey & {action:"HISTORY";limit:number;before:number|null};
type Forecast=RecurringKey & {action:"FORECAST";limit:number;from:string;through:string;afterSlot:number|null;expectedRevision:number};
type Command=Search|History|Forecast;
function parse(raw:unknown):Command{
  try{
    const v=object(raw),hotelId=id(v.hotelId),limit=paise(v.limit);
    check(limit>=1&&limit<=100,"INVALID_PAGE");
    if(v.action==="SEARCH"){
      exactKeys(v,["action","hotelId","propertyIds","limit","cursor","mode","query","status","typeCode"]);
      check(Array.isArray(v.propertyIds)&&v.propertyIds.length>=1&&v.propertyIds.length<=10,"INVALID_SCOPES");
      const propertyIds=v.propertyIds.map(id).sort();
      check(new Set(propertyIds).size===propertyIds.length,"INVALID_SCOPES");
      const mode=v.mode,status=v.status,typeCode=v.typeCode;
      check(mode==="NONE"||mode==="NAME"||mode==="VENDOR"||mode==="REFERENCE","INVALID_MODE");
      check(status===null||status==="DRAFT"||status==="ACTIVE"||status==="CLOSED"||status==="CANCELLED","INVALID_STATUS");
      check(typeCode===null||validVendorType(typeCode),"INVALID_TYPE");
      const query=normalizedVendorName(recurringText(v.query,100));
      check(mode==="NONE"?v.query==="":query.length>=1&&query.length<=100,"INVALID_QUERY");
      let cursor:Cursor|null=null;
      if(v.cursor!==null){
        const x=object(v.cursor);exactKeys(x,["propertyId","after"]);
        const propertyId=id(x.propertyId);check(propertyIds.includes(propertyId),"INVALID_CURSOR");
        cursor={propertyId,after:x.after===null?null:recurringKey({hotelId,propertyId,agreementId:x.after}).agreementId};
      }
      return {action:"SEARCH",hotelId,propertyIds,limit,cursor,mode,query,status,typeCode};
    }
    const key=recurringKey({hotelId,propertyId:v.propertyId,agreementId:v.agreementId});
    if(v.action==="HISTORY"){
      exactKeys(v,["action","hotelId","propertyId","agreementId","limit","before"]);
      return {...key,action:"HISTORY",limit,before:v.before===null?null:recurringRevision(v.before,1)};
    }
    exactKeys(v,["action","hotelId","propertyId","agreementId","limit","from","through","afterSlot","expectedRevision"]);
    check(v.action==="FORECAST","INVALID_ACTION");
    const from=date(v.from),through=date(v.through),span=(Date.parse(through)-Date.parse(from))/86400000;
    check(span>=0&&span<=365,"INVALID_WINDOW");
    const afterSlot=v.afterSlot===null?null:paise(v.afterSlot);
    check(afterSlot===null||afterSlot>=0&&afterSlot<=500000,"INVALID_CURSOR");
    return {...key,action:"FORECAST",limit,from,through,afterSlot,expectedRevision:recurringRevision(v.expectedRevision,1)};
  }catch{throw new HttpsError("invalid-argument","Invalid recurring projection request.");}
}
const recurringPageCallable=(boundary:()=>void)=>onCall(async request=>{
  boundary();if(!request.auth)throw new HttpsError("unauthenticated","Sign in required.");
  let uid:string;try{uid=id(request.auth.uid);}catch{denyRecurring();}
  const c=parse(request.data);
  return getFirestore().runTransaction(async tx=>{
    if(c.action==="SEARCH"){
      const scopes=c.propertyIds.map(propertyId=>({hotelId:c.hotelId,propertyId}));
      // Reauthorize the entire requested union, even previous pages.
      const accesses=await Promise.all(scopes.map(s=>authorizeRecurring(tx,s,uid,["READ"])));
      // Searching by vendor name is an independent vendor read; no implicit vendor grant.
      if(c.mode==="VENDOR")await Promise.all(scopes.map(s=>authorizeVendor(tx,s,uid,["READ"])));
      const n=c.cursor===null?0:c.propertyIds.indexOf(c.cursor.propertyId),s=scopes[n];
      const registry=await loadRecurringRegistry(tx,s);
      const after=c.cursor?.after??null;
      const scanned=registry.rows.filter(r=>after===null||r.agreementId>after)
        .sort((a,b)=>a.agreementId<b.agreementId?-1:a.agreementId>b.agreementId?1:0).slice(0,c.limit+1);
      const page=scanned.slice(0,c.limit);
      const names=new Map<string,string>();
      if(c.mode==="VENDOR"&&page.length){
        const ids=[...new Set(page.map(r=>r.profile.vendorId))];
        const docs=await tx.getAll(...ids.map(v=>vendorCollection(s).doc(v)));
        for(const doc of docs){if(!doc.exists)corruptRecurring();names.set(doc.id,storedVendor(doc,s).profile.name);}
      }
      const matches=page.filter(r=>{
        if(c.status!==null&&r.status!==c.status||c.typeCode!==null&&r.profile.typeCode!==c.typeCode)return false;
        if(c.mode==="NONE")return true;
        const value=c.mode==="NAME"?r.profile.name:c.mode==="REFERENCE"?r.terms[r.terms.length-1].reference:names.get(r.profile.vendorId)??"";
        return normalizedVendorName(value).includes(c.query);
      });
      const records=await Promise.all(matches.map(async r=>({...recurringView(r,accesses[n].tax),
        classificationReviewRequired:await recurringReviewRequired(tx,r)})));
      let next:Cursor|null=null;
      if(scanned.length>c.limit)next={propertyId:s.propertyId,after:page[page.length-1].agreementId};
      else if(n+1<scopes.length)next={propertyId:scopes[n+1].propertyId,after:null};
      return {records,next,scanned:page.length,state:"PREPARATION_ONLY"};
    }
    const s={hotelId:c.hotelId,propertyId:c.propertyId},access=await authorizeRecurring(tx,s,uid,["READ"]);
    const target=recurringRegistry(s).collection("agreements").doc(c.agreementId),current=await tx.get(target);
    if(!current.exists){
      if(c.action==="HISTORY")return {records:[],next:null};
      throw new HttpsError("not-found","Agreement not found.");
    }
    const r=storedAgreement(current,s);
    if(c.action==="HISTORY"){
      if(c.before!==null&&c.before>r.revision)throw new HttpsError("invalid-argument","Invalid history cursor.");
      const highest=c.before===null?r.revision:c.before-1,count=Math.min(c.limit,highest);
      if(count===0)return {records:[],next:null};
      const docs=await tx.getAll(...Array.from({length:count},(_,n)=>target.collection("revisions").doc(String(highest-n))));
      const records=docs.map((d,n)=>{
        const record=storedAgreement(d,s,c.agreementId),changedAt=d.get("changedAt");
        if(record.revision!==highest-n||!(changedAt instanceof Timestamp))corruptRecurring();
        if(record.revision===r.revision&&agreementSnapshotHash(record)!==agreementSnapshotHash(r))corruptRecurring();
        return {record:recurringView(record,access.tax),actorId:d.get("actorId"),changedAtMillis:changedAt.toMillis(),
          ...(access.tax?{reason:d.get("reason")}:{})};
      });
      return {records,next:highest>count?highest-count+1:null};
    }
    if(r.revision!==c.expectedRevision)throw new HttpsError("aborted","Agreement revision changed; restart forecast.");
    const key={...s,agreementId:r.agreementId};
    const result=forecast(key,r.profile.schedule,r.terms.map(t=>({effectiveDate:t.effectiveDate,amountPaise:t.amountPaise})),
      c.from,c.through,c.limit,c.afterSlot,r.stopFrom);
    const rows=r.status==="CANCELLED"?[]:result.rows.map(row=>{
      const term=r.terms.slice().reverse().find(t=>t.effectiveDate<=row.dueDate)!;
      return {...row,...(access.tax?{amountBasis:term.tax.amountBasis}:{})};
    });
    return {rows,nextAfterSlot:r.status==="CANCELLED"?null:result.nextAfterSlot,revision:r.revision,
      status:r.status,taxRestricted:!access.tax,state:"PREPARATION_ONLY",
      classificationReviewRequired:await recurringReviewRequired(tx,r)};
  });
});

export const demoRecurringPage=recurringPageCallable(demoOnly);
export const stagingRecurringPage=recurringPageCallable(stagingMasterOnly);
