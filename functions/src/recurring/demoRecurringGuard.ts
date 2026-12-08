/** Trusted bounded demo dependency guard. Every mutation reads the same registry and vendor guard. */
import { Transaction } from "firebase-admin/firestore";
import { HttpsError } from "firebase-functions/v2/https";
import { check,exactKeys,hash,object } from "../finance/financeContract";
import { vendorCollection,VendorScope } from "../vendor/demoVendorAccess";
import { recurringRegistry } from "./demoRecurringAccess";
import { AgreementRecord,storedAgreement,RECURRING_CAP,RECURRING_VERSION,corruptRecurring } from "./demoRecurringProfile";
export const GUARD_VERSION="demo-recurring-guard-v2";
export type Member={agreementId:string;typeCode:string;revision:number};
export type Registry={generation:number;count:number;rows:AgreementRecord[]};
export async function loadRecurringRegistry(tx:Transaction,s:VendorScope):Promise<Registry>{
  const root=recurringRegistry(s),snap=await tx.get(root);
  const rows=await tx.get(root.collection("agreements").limit(RECURRING_CAP+1));
  let generation=0,count=0;
  if(snap.exists){
    try{
      const g=object(snap.data());exactKeys(g,["version","hotelId","propertyId","generation","count"]);
      check(g.version===RECURRING_VERSION&&g.hotelId===s.hotelId&&g.propertyId===s.propertyId&&
        typeof g.generation==="number"&&Number.isSafeInteger(g.generation)&&g.generation>=1&&g.generation<Number.MAX_SAFE_INTEGER&&
        typeof g.count==="number"&&Number.isSafeInteger(g.count)&&g.count>=1&&g.count<=RECURRING_CAP,"INVALID_REGISTRY");
      generation=g.generation;count=g.count;
    }catch{corruptRecurring();}
  }
  if(rows.size!==count||rows.size>RECURRING_CAP)corruptRecurring();
  const records=rows.docs.map(d=>storedAgreement(d,s)),byId=new Map(records.map(r=>[r.agreementId,r]));
  for(const r of records){
    if(r.predecessorId!==null&&byId.get(r.predecessorId)?.successorId!==r.agreementId)corruptRecurring();
    if(r.successorId!==null){
      const successor=byId.get(r.successorId);
      if(!successor||successor.predecessorId!==r.agreementId||
        (r.stopFrom!==null&&successor.profile.schedule.startDate<r.stopFrom)||
        (r.status==="CLOSED"&&r.stopFrom===null&&
          (r.profile.schedule.endDate===null||successor.profile.schedule.startDate<=r.profile.schedule.endDate)))corruptRecurring();
    }
    // Reject cycles, with traversal bounded by registry capacity.
    const seen=new Set<string>();let next:AgreementRecord|undefined=r;
    while(next){if(seen.has(next.agreementId))corruptRecurring();seen.add(next.agreementId);
      next=next.successorId===null?undefined:byId.get(next.successorId);}
  }
  return {generation,count,rows:records};
}
export function membersFor(rows:AgreementRecord[],vendorId:string):Member[]{
  return rows.filter(r=>r.status==="ACTIVE"&&r.profile.vendorId===vendorId)
    .map(r=>({agreementId:r.agreementId,typeCode:r.profile.typeCode,revision:r.revision}))
    .sort((a,b)=>a.agreementId<b.agreementId?-1:a.agreementId>b.agreementId?1:0);
}
export function guardRef(s:VendorScope,vendorId:string){
  return vendorCollection(s).doc(vendorId).collection("dependencyGuards").doc("recurring");
}
function denied():never{throw new HttpsError("failed-precondition","Recurring dependency clearance required.");}
export async function readDependency(tx:Transaction,s:VendorScope,vendorId:string,rows:AgreementRecord[],
  allowProvenEmpty=false):Promise<Member[]>{
  const expected=membersFor(rows,vendorId),snap=await tx.get(guardRef(s,vendorId));
  if(!snap.exists){if(allowProvenEmpty&&expected.length===0)return expected;denied();}
  try{
    const g=object(snap.data());exactKeys(g,["version","hotelId","propertyId","vendorId","activeCount","members"]);
    check(g.version===GUARD_VERSION&&g.hotelId===s.hotelId&&g.propertyId===s.propertyId&&g.vendorId===vendorId&&
      g.activeCount===expected.length&&Array.isArray(g.members)&&g.members.length===expected.length,"INVALID_GUARD");
    // Normalize each map's key order: Firestore map order is not an identity property.
    const actual=g.members.map(raw=>{const m=object(raw);exactKeys(m,["agreementId","typeCode","revision"]);
      return {agreementId:m.agreementId,typeCode:m.typeCode,revision:m.revision};});
    check(hash(actual)===hash(expected),"INVALID_MEMBERS");
    return expected;
  }catch{denied();}
}
export function writeDependency(tx:Transaction,s:VendorScope,vendorId:string,members:Member[]){
  tx.set(guardRef(s,vendorId),{...s,vendorId,version:GUARD_VERSION,activeCount:members.length,members});
}
export async function requireVendorDependencyClear(tx:Transaction,s:VendorScope,vendorId:string,removed?:string[]){
  const registry=await loadRecurringRegistry(tx,s);
  const members=await readDependency(tx,s,vendorId,registry.rows);
  if(members.some(m=>removed===undefined||removed.includes(m.typeCode)))denied();
}
/** Only a genuinely new vendor can get a new empty witness through vendor creation. */
export async function prepareNewVendorGuard(tx:Transaction,s:VendorScope,vendorId:string){
  const registry=await loadRecurringRegistry(tx,s);
  if(membersFor(registry.rows,vendorId).length||(await tx.get(guardRef(s,vendorId))).exists)denied();
}
