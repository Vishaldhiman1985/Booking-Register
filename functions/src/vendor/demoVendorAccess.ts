import { getFirestore, Timestamp, Transaction } from "firebase-admin/firestore";
import { HttpsError } from "firebase-functions/v2/https";
import { id } from "../finance/financeContract";

export type VendorScope = { hotelId: string; propertyId: string };
export type VendorPermission = "READ" | "MANAGE" | "TAX" | "OPENING_PREPARE";
export function denyVendor(): never {
  throw new HttpsError("permission-denied","Vendor access denied.");
}
export function vendorId(value: unknown): string {
  const v = id(value);
  if (!/^vendor_[a-z0-9][a-z0-9_-]{0,79}$/.test(v)) throw new Error("INVALID_VENDOR_ID");
  return v;
}
export function vendorCollection(s: VendorScope) {
  return getFirestore().doc("hotels/"+s.hotelId+"/vendorProperties/"+s.propertyId).collection("vendors");
}
export async function authorizeVendor(tx: Transaction,s: VendorScope,uid: string,required: VendorPermission[]) {
  const db = getFirestore(), account = db.doc("hotelAccounts/"+s.hotelId);
  const [a,m,p,g] = await tx.getAll(account,account.collection("members").doc(uid),
    db.doc("hotels/"+s.hotelId+"/managedProperties/"+s.propertyId),
    account.collection("vendorGrants").doc(uid).collection("properties").doc(s.propertyId));
  const now = Date.now();
  const valid = (v:unknown) => v instanceof Timestamp && v.toMillis()>now;
  const permissions: unknown = g.get("permissions");
  if (!a.exists || !["ACTIVE","TRIALING"].includes(a.get("status")) || !valid(a.get("accessUntil")) ||
      !m.exists || m.get("uid")!==uid || m.get("active")!==true || !["OWNER","MANAGER"].includes(m.get("role")) ||
      !p.exists || p.get("hotelRemoteId")!==s.hotelId || p.get("isDeleted")!==false ||
      !g.exists || g.get("uid")!==uid || g.get("hotelId")!==s.hotelId || g.get("propertyId")!==s.propertyId ||
      g.get("active")!==true || !valid(g.get("expiresAt")) || !Array.isArray(permissions) ||
      !permissions.every(v=>["READ","MANAGE","TAX","OPENING_PREPARE"].includes(v)) ||
      !required.every(v=>permissions.includes(v))) denyVendor();
  return { tax: permissions.includes("TAX") };
}
