import { getFirestore,Timestamp,Transaction } from "firebase-admin/firestore";
import { HttpsError } from "firebase-functions/v2/https";
import { VendorScope } from "../vendor/demoVendorAccess";

export type RecurringPermission="READ"|"MANAGE"|"TAX";
export function denyRecurring():never {throw new HttpsError("permission-denied","Recurring access denied.");}
export async function authorizeRecurring(tx:Transaction,s:VendorScope,uid:string,required:RecurringPermission[]){
  const db=getFirestore(),a=db.doc("hotelAccounts/"+s.hotelId);
  const [account,member,property,grant]=await tx.getAll(a,a.collection("members").doc(uid),
    db.doc("hotels/"+s.hotelId+"/managedProperties/"+s.propertyId),
    a.collection("recurringGrants").doc(uid).collection("properties").doc(s.propertyId));
  const now=Date.now(),valid=(v:unknown)=>v instanceof Timestamp&&v.toMillis()>now;
  const permissions:unknown=grant.get("permissions");
  if(!account.exists||!["ACTIVE","TRIALING"].includes(account.get("status"))||!valid(account.get("accessUntil"))||
    !member.exists||member.get("uid")!==uid||member.get("active")!==true||!["OWNER","MANAGER"].includes(member.get("role"))||
    !property.exists||property.get("hotelRemoteId")!==s.hotelId||property.get("isDeleted")!==false||
    !grant.exists||grant.get("uid")!==uid||grant.get("hotelId")!==s.hotelId||grant.get("propertyId")!==s.propertyId||
    grant.get("active")!==true||!valid(grant.get("expiresAt"))||!Array.isArray(permissions)||
    !permissions.every(p=>["READ","MANAGE","TAX"].includes(p))||new Set(permissions).size!==permissions.length||
    !required.every(p=>permissions.includes(p)))denyRecurring();
  return {tax:permissions.includes("TAX")};
}
export function recurringRegistry(s:VendorScope){
  return getFirestore().doc("hotels/"+s.hotelId+"/recurringProperties/"+s.propertyId);
}
