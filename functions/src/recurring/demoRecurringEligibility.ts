/** Current linked eligibility, never a financial or statutory readiness decision.
 * Only the derived boolean is returned to a recurring reader; no vendor or catalogue private data.
 */
import { Transaction } from "firebase-admin/firestore";
import { recurringClassificationEligible } from "../catalogue/demoCataloguePreference";
import { vendorCollection } from "../vendor/demoVendorAccess";
import { storedVendor } from "../vendor/demoVendorProfile";
import { AgreementRecord } from "./demoRecurringProfile";

export async function recurringReviewRequired(tx:Transaction,r:AgreementRecord):Promise<boolean|null>{
  if(r.status==="CLOSED"||r.status==="CANCELLED")return null;
  const s={hotelId:r.hotelId,propertyId:r.propertyId},p=r.profile;
  const doc=await tx.get(vendorCollection(s).doc(p.vendorId));
  if(!doc.exists)return true;
  const v=storedVendor(doc,s);
  if(v.archived||!v.profile.typeCodes.includes(p.typeCode))return true;
  return !await recurringClassificationEligible(tx,s,p.typeCode,p.department,p.variableReason);
}
