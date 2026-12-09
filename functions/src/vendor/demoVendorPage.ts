/** Step 4C: bounded concrete-property reads; no financial effects. */
import { FieldPath,getFirestore,Timestamp } from "firebase-admin/firestore";
import { HttpsError,onCall } from "firebase-functions/v2/https";
import { demoOnly } from "../catalogue/demoCatalogueBoundary";
import { stagingMasterOnly } from "../masters/stagingMasterBoundary";
import { id,object,exactKeys,check } from "../finance/financeContract";
import { authorizeVendor,denyVendor,vendorCollection,vendorId,VendorScope } from "./demoVendorAccess";
import { storedVendor,vendorView } from "./demoVendorProfile";

type List = VendorScope & { action:"LIST"; limit:number; after:string|null; archived:boolean|null };
type History = VendorScope & { action:"HISTORY"; limit:number; before:number|null; vendorId:string };
function positive(v:unknown,max:number):number {
  check(typeof v==="number" && Number.isSafeInteger(v) && v>=1 && v<=max,"INVALID_PAGE");
  return v;
}
function parse(raw:unknown):List|History {
  try {
    const v=object(raw),scope={hotelId:id(v.hotelId),propertyId:id(v.propertyId)};
    const limit=positive(v.limit,100),keys=["hotelId","propertyId","action","limit"];
    if(v.action==="LIST"){
      exactKeys(v,[...keys,"after","archived"]);
      check(v.archived===null || typeof v.archived==="boolean","INVALID_FILTER");
      return {...scope,action:"LIST",limit,after:v.after===null?null:vendorId(v.after),archived:v.archived};
    }
    exactKeys(v,[...keys,"vendorId","before"]);
    check(v.action==="HISTORY","INVALID_ACTION");
    return {...scope,action:"HISTORY",limit,vendorId:vendorId(v.vendorId),
      before:v.before===null?null:positive(v.before,Number.MAX_SAFE_INTEGER)};
  }catch{throw new HttpsError("invalid-argument","Invalid vendor page request.");}
}
function corrupt():never {throw new HttpsError("failed-precondition","Vendor record requires review.");}

const vendorPageCallable=(boundary:()=>void)=>onCall(async request=>{
  boundary();
  if(!request.auth)throw new HttpsError("unauthenticated","Sign in required.");
  let uid:string;try{uid=id(request.auth.uid);}catch{denyVendor();}
  const c=parse(request.data),s={hotelId:c.hotelId,propertyId:c.propertyId};
  return getFirestore().runTransaction(async tx=>{
    const access=await authorizeVendor(tx,s,uid,["READ"]);
    const vendors=vendorCollection(s);
    if(c.action==="LIST"){
      let q=vendors.orderBy(FieldPath.documentId());
      if(c.archived!==null)q=q.where("archived","==",c.archived);
      if(c.after!==null)q=q.startAfter(c.after);
      const page=await tx.get(q.limit(c.limit+1));
      const records=page.docs.slice(0,c.limit).map(d=>vendorView(storedVendor(d,s),access.tax));
      return {records,next:page.size>c.limit?records[records.length-1].vendorId:null};
    }
    const target=vendors.doc(c.vendorId),current=await tx.get(target);
    if(!current.exists)return {records:[],next:null};
    const record=storedVendor(current,s);
    if(c.before!==null && c.before>record.revision)throw new HttpsError("invalid-argument","Invalid history cursor.");
    const highest=c.before===null?record.revision:c.before-1;
    if(highest===0)return {records:[],next:null};
    const count=Math.min(c.limit,highest);
    // Exact descending revision IDs ensure missing history cannot silently be skipped.
    const refs=Array.from({length:count},(_,i)=>target.collection("revisions").doc(String(highest-i)));
    const docs=await tx.getAll(...refs);
    const records=docs.map((d,i)=>{
      const r=storedVendor(d,s,c.vendorId),changedAt=d.get("changedAt");
      if(r.revision!==highest-i || !(changedAt instanceof Timestamp))corrupt();
      const actorId=d.get("actorId"),reason=d.get("reason");
      if(typeof actorId!=="string" || typeof reason!=="string" || reason.length>300)corrupt();
      try{id(actorId);}catch{corrupt();}
      // Audit free text and duplicate review can carry restricted identifiers.
      return {record:vendorView(r,access.tax),changedAtMillis:changedAt.toMillis(),actorId,
        ...(access.tax?{reason}:{})};
    });
    return {records,next:highest>count?highest-count+1:null};
  });
});

export const demoVendorPage=vendorPageCallable(demoOnly);
export const stagingVendorPage=vendorPageCallable(stagingMasterOnly);
