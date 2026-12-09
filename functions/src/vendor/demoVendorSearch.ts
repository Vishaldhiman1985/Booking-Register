/** Step 4C: bounded demo search over explicitly authorized property scopes. */
import { FieldPath,getFirestore } from "firebase-admin/firestore";
import { HttpsError,onCall } from "firebase-functions/v2/https";
import { demoOnly } from "../catalogue/demoCatalogueBoundary";
import { stagingMasterOnly } from "../masters/stagingMasterBoundary";
import { id,object,exactKeys,check } from "../finance/financeContract";
import { authorizeVendor,denyVendor,vendorCollection,vendorId,VendorPermission } from "./demoVendorAccess";
import { storedVendor,vendorView,normalizedVendorName,phoneKey,validVendorType } from "./demoVendorProfile";

type Cursor={propertyId:string;after:string|null};
type Search={hotelId:string;propertyIds:string[];limit:number;cursor:Cursor|null;
  mode:"NONE"|"NAME"|"MOBILE"|"GSTIN";query:string;archived:boolean|null;typeCode:string|null};
function parse(raw:unknown):Search {
  try {
    const v=object(raw);
    exactKeys(v,["hotelId","propertyIds","limit","cursor","mode","query","archived","typeCode"]);
    check(Array.isArray(v.propertyIds) && v.propertyIds.length>=1 && v.propertyIds.length<=10,"INVALID_SCOPES");
    const propertyIds=v.propertyIds.map(id).sort();
    check(new Set(propertyIds).size===propertyIds.length,"INVALID_SCOPES");
    const limit=v.limit;
    check(typeof limit==="number" && Number.isSafeInteger(limit) && limit>=1 && limit<=100,"INVALID_PAGE");
    const mode=v.mode;
    check(mode==="NONE" || mode==="NAME" || mode==="MOBILE" || mode==="GSTIN","INVALID_MODE");
    check(typeof v.query==="string" && v.query.length<=100 && v.query===v.query.trim() &&
      !/[\u0000-\u001f\u007f-\u009f]/.test(v.query),"INVALID_QUERY");
    let query=v.query;
    if(mode==="NONE")check(query==="","INVALID_QUERY");
    if(mode==="NAME"){
      query=normalizedVendorName(query);
      check(query.length>=1 && query.length<=100,"INVALID_QUERY");
    }
    if(mode==="MOBILE"){
      check(/^\+?[0-9() -]+$/.test(query),"INVALID_QUERY");
      query=query.replace(/[^0-9]/g,"");
      check(query.length>=3 && query.length<=15,"INVALID_QUERY");
    }
    if(mode==="GSTIN"){
      query=query.toUpperCase();
      check(/^[0-9A-Z]{3,15}$/.test(query),"INVALID_QUERY");
    }
    check(v.archived===null || typeof v.archived==="boolean","INVALID_FILTER");
    check(v.typeCode===null || validVendorType(v.typeCode),"INVALID_TYPE");
    let cursor:Cursor|null=null;
    if(v.cursor!==null){
      const x=object(v.cursor);exactKeys(x,["propertyId","after"]);
      const propertyId=id(x.propertyId);
      check(propertyIds.includes(propertyId),"INVALID_CURSOR");
      cursor={propertyId,after:x.after===null?null:vendorId(x.after)};
    }
    return {hotelId:id(v.hotelId),propertyIds,limit,cursor,mode,query,
      archived:v.archived,typeCode:v.typeCode};
  }catch{throw new HttpsError("invalid-argument","Invalid vendor search request.");}
}

const vendorSearchCallable=(boundary:()=>void)=>onCall(async request=>{
  boundary();
  if(!request.auth)throw new HttpsError("unauthenticated","Sign in required.");
  let uid:string;try{uid=id(request.auth.uid);}catch{denyVendor();}
  const c=parse(request.data);
  return getFirestore().runTransaction(async tx=>{
    // Deny the entire requested union if any grant is missing or has expired.
    // Recheck even previously visited properties on every continuation.
    const required:VendorPermission[]=c.mode==="GSTIN"?["READ","TAX"]:["READ"];
    const accesses=await Promise.all(c.propertyIds.map(propertyId=>
      authorizeVendor(tx,{hotelId:c.hotelId,propertyId},uid,required)));
    const i=c.cursor===null?0:c.propertyIds.indexOf(c.cursor.propertyId);
    const propertyId=c.propertyIds[i],scope={hotelId:c.hotelId,propertyId};
    let q=vendorCollection(scope).orderBy(FieldPath.documentId());
    if(c.cursor?.after)q=q.startAfter(c.cursor.after);
    // At most limit+1 indexed document reads in one property, independent of match count.
    // A filtered empty page can have a continuation. Never scan all properties to fill a page.
    const page=await tx.get(q.limit(c.limit+1));
    const scanned=page.docs.slice(0,c.limit).map(d=>storedVendor(d,scope));
    const records=scanned.filter(r=>{
      if(c.archived!==null && r.archived!==c.archived)return false;
      if(c.typeCode!==null && !r.profile.typeCodes.includes(c.typeCode))return false;
      if(c.mode==="NAME")return normalizedVendorName(r.profile.name).includes(c.query);
      if(c.mode==="MOBILE")return [r.profile.mobile,r.profile.alternateMobile].some(p=>phoneKey(p).includes(c.query));
      if(c.mode==="GSTIN")return r.profile.gstin.includes(c.query);
      return true;
    }).map(r=>vendorView(r,accesses[i].tax));
    let next:Cursor|null=null;
    if(page.size>c.limit)next={propertyId,after:scanned[scanned.length-1].vendorId};
    else if(i+1<c.propertyIds.length)next={propertyId:c.propertyIds[i+1],after:null};
    return {records,next,scanned:scanned.length};
  });
});

export const demoVendorSearch=vendorSearchCallable(demoOnly);
export const stagingVendorSearch=vendorSearchCallable(stagingMasterOnly);
