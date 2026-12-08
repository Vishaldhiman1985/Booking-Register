/** Bounded demo-only sparse catalogue pages. No cross-property aggregation or cloud rollout. */
import { getFirestore, FieldPath, Timestamp, DocumentSnapshot, Transaction, CollectionReference } from "firebase-admin/firestore";
import { HttpsError, onCall } from "firebase-functions/v2/https";
import { id, object, exactKeys } from "../finance/financeContract";
import { demoOnly } from "./demoCatalogueBoundary";
import { authorizeProperty, storedCategory } from "./demoCatalogueCategory";
import { authorizeOrganization, storedCustom } from "./demoCatalogueCustom";
import { storedPreference } from "./demoCataloguePreference";

type Kind="CATEGORY"|"TYPE"|"GROUP"|"ITEM";
type PropertyScope={hotelId:string;propertyId:string};
type Page={limit:number;afterId:string|null};
type HistoryPage={limit:number;afterRevision:number};
type Command=
  ({action:"PROPERTY_OVERRIDES"}&PropertyScope&Page)|
  ({action:"PROPERTY_CUSTOM"}&PropertyScope&Page)|
  ({action:"ORGANIZATION_CUSTOM";hotelId:string}&Page)|
  ({action:"PROPERTY_HISTORY";kind:Kind;targetId:string}&PropertyScope&HistoryPage)|
  ({action:"CUSTOM_HISTORY";hotelId:string;targetId:string}&HistoryPage);
function invalid():never{throw new HttpsError("invalid-argument","Invalid catalogue page request.");}
function corrupt():never{throw new HttpsError("failed-precondition","Catalogue record requires review.");}
function customId(raw:unknown):string{
  const s=id(raw);if(!/^custom_[a-z0-9][a-z0-9_-]{0,79}$/.test(s))invalid();return s;
}
function kind(raw:unknown):Kind{
  if(raw!=="CATEGORY"&&raw!=="TYPE"&&raw!=="GROUP"&&raw!=="ITEM")invalid();return raw;
}
function splitTarget(raw:string):{kind:Kind;targetId:string}{
  const n=raw.indexOf("_");
  return {kind:kind(raw.slice(0,n)),targetId:id(raw.slice(n+1))};
}
function parse(raw:unknown):Command{
  try{
    const v=object(raw),hotelId=id(v.hotelId);
    if(typeof v.limit!=="number"||!Number.isInteger(v.limit)||v.limit<1||v.limit>100)invalid();
    const common=["action","hotelId","limit"];
    if(v.action==="CUSTOM_HISTORY"||v.action==="PROPERTY_HISTORY"){
      if(typeof v.afterRevision!=="number"||!Number.isSafeInteger(v.afterRevision)||
        v.afterRevision<0||Object.is(v.afterRevision,-0))invalid();
      const page={limit:v.limit,afterRevision:v.afterRevision};
      if(v.action==="CUSTOM_HISTORY"){
        exactKeys(v,[...common,"targetId","afterRevision"]);
        return {action:v.action,hotelId,targetId:customId(v.targetId),...page};
      }
      exactKeys(v,[...common,"propertyId","kind","targetId","afterRevision"]);
      return {action:v.action,hotelId,propertyId:id(v.propertyId),kind:kind(v.kind),targetId:id(v.targetId),...page};
    }
    const afterId=v.afterId===null?null:typeof v.afterId==="string"?v.afterId:invalid();
    const page={limit:v.limit,afterId};
    if(v.action==="ORGANIZATION_CUSTOM"){
      exactKeys(v,[...common,"afterId"]);if(afterId!==null)customId(afterId);
      return {action:v.action,hotelId,...page};
    }
    if(v.action!=="PROPERTY_OVERRIDES"&&v.action!=="PROPERTY_CUSTOM")invalid();
    exactKeys(v,[...common,"propertyId","afterId"]);
    if(afterId!==null){
      if(v.action==="PROPERTY_CUSTOM")customId(afterId);else splitTarget(afterId);
    }
    return {action:v.action,hotelId,propertyId:id(v.propertyId),...page};
  }catch(e){if(e instanceof HttpsError)throw e;invalid();}
}
function audit(doc:DocumentSnapshot):number{
  const t=doc.get("changedAt");if(!(t instanceof Timestamp))corrupt();return t.toMillis();
}
function propertyRow(doc:DocumentSnapshot,s:PropertyScope,k:Kind,targetId:string){
  const record=k==="CATEGORY"?storedCategory(doc,{...s,categoryId:targetId}):
    storedPreference(doc,{...s,kind:k,targetId});
  return {kind:k,targetId,record,changedAtMillis:audit(doc)};
}
function customRow(doc:DocumentSnapshot,hotelId:string,targetId:string){
  if(!/^custom_[a-z0-9][a-z0-9_-]{0,79}$/.test(targetId))corrupt();
  return {targetId,record:storedCustom(doc,{hotelId,customId:targetId}),changedAtMillis:audit(doc)};
}
async function page(tx:Transaction,collection:CollectionReference,p:Page){
  let q=collection.orderBy(FieldPath.documentId()).limit(p.limit+1);
  if(p.afterId!==null)q=q.startAfter(p.afterId);
  const result=await tx.get(q),docs=result.docs.slice(0,p.limit);
  return {docs,nextAfterId:result.size>p.limit?docs[docs.length-1].id:null};
}
async function history(tx:Transaction,collection:CollectionReference,p:HistoryPage){
  const result=await tx.get(collection.orderBy("revision").startAfter(p.afterRevision).limit(p.limit+1));
  const docs=result.docs.slice(0,p.limit);
  let expected=p.afterRevision+1;
  for(const d of docs){
    if(d.get("revision")!==expected||d.id!==String(expected))corrupt();expected++;
  }
  return {docs,nextAfterRevision:result.size>p.limit?expected-1:null};
}
export const demoCataloguePage=onCall(async request=>{
  demoOnly();
  if(!request.auth)throw new HttpsError("unauthenticated","Sign in required.");
  let uid:string;try{uid=id(request.auth.uid);}catch{throw new HttpsError("permission-denied","Catalogue access denied.");}
  const c=parse(request.data),hotel=getFirestore().doc("hotels/"+c.hotelId);
  const custom=hotel.collection("catalogueCustomRecords");
  return getFirestore().runTransaction(async tx=>{
    if("propertyId" in c)await authorizeProperty(tx,c,uid,"READ");
    else await authorizeOrganization(tx,c.hotelId,uid);
    const meta={hotelId:c.hotelId,propertyId:"propertyId" in c?c.propertyId:null,seedVersion:"finance-reference-v1",action:c.action,
      // Pages are independent authorized reads, not a common snapshot or operational selection authority.
      snapshotAcrossPages:false};
    if(c.action==="ORGANIZATION_CUSTOM"||c.action==="PROPERTY_CUSTOM"){
      const p=await page(tx,custom,c);
      return {...meta,rows:p.docs.map(d=>customRow(d,c.hotelId,d.id)),nextAfterId:p.nextAfterId};
    }
    if(c.action==="CUSTOM_HISTORY"){
      const target=custom.doc(c.targetId),current=await tx.get(target);
      const revision=current.exists?storedCustom(current,{hotelId:c.hotelId,customId:c.targetId}).revision:0;
      if(c.afterRevision>revision)invalid();
      const p=await history(tx,target.collection("revisions"),c);
      const rows=p.docs.map(d=>customRow(d,c.hotelId,c.targetId));
      const last=c.afterRevision+rows.length;
      if(last>revision||(p.nextAfterRevision===null&&last!==revision))corrupt();
      return {...meta,rows,currentRevision:revision,nextAfterRevision:p.nextAfterRevision};
    }
    const records=hotel.collection("catalogueProperties").doc(c.propertyId).collection("records");
    const scope={hotelId:c.hotelId,propertyId:c.propertyId};
    if(c.action==="PROPERTY_OVERRIDES"){
      const p=await page(tx,records,c);
      return {...meta,rows:p.docs.map(d=>{const k=splitTarget(d.id);return propertyRow(d,scope,k.kind,k.targetId);}),nextAfterId:p.nextAfterId};
    }
    if(c.action!=="PROPERTY_HISTORY")invalid();
    const target=records.doc(c.kind+"_"+c.targetId),current=await tx.get(target);
    const revision=current.exists?propertyRow(current,scope,c.kind,c.targetId).record.revision:0;
    if(c.afterRevision>revision)invalid();
    const p=await history(tx,target.collection("revisions"),c);
    const rows=p.docs.map(d=>propertyRow(d,scope,c.kind,c.targetId));
    const last=c.afterRevision+rows.length;
    if(last>revision||(p.nextAfterRevision===null&&last!==revision))corrupt();
    return {...meta,rows,currentRevision:revision,nextAfterRevision:p.nextAfterRevision};
  });
});
