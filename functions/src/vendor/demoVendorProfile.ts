import { readCatalogueAsset } from "../catalogue/packagedCatalogue";
import { HttpsError } from "firebase-functions/v2/https";
import { DocumentSnapshot } from "firebase-admin/firestore";
import { object, exactKeys, check } from "../finance/financeContract";
import { VendorScope, vendorId } from "./demoVendorAccess";

export const VENDOR_VERSION = "vendor-v1";
const fields = ["name","contactPerson","mobile","alternateMobile","email","address","state","gstStatus",
  "gstin","pan","creditDays","notes","typeCodes"];
export type VendorProfile = {
  name:string; contactPerson:string; mobile:string; alternateMobile:string; email:string; address:string;
  state:string; gstStatus:"UNKNOWN"|"UNREGISTERED"|"REGISTERED"; gstin:string; pan:string;
  creditDays:number|null; notes:string; typeCodes:string[];
};
let codes: Map<string,string> | undefined;
function typeCategories() {
  if (!codes) {
    const seed = JSON.parse(readCatalogueAsset("expense-master.json"));
    const map = new Map<string,string>();
    for (const c of seed.categories) for (const t of c.types) {
      check(typeof c.code==="string" && /^HC[0-9]{2}$/.test(c.code) &&
        typeof t.code==="string" && /^HE[0-9]{4}$/.test(t.code) && !map.has(t.code),"INVALID_SEED");
      map.set(t.code,c.code);
    }
    check(map.size===175 && seed.categories.length===18,"INVALID_SEED");
    codes=map;
  }
  return codes;
}
export function validVendorType(v:unknown):v is string {
  return typeof v==="string" && typeCategories().has(v) && typeCategories().get(v)!=="HC01";
}
function text(v:unknown,max:number,required=false):string {
  check(typeof v==="string" && v===v.trim() && v.length<=max &&
    !/[\u0000-\u001f\u007f-\u009f]/.test(v) && (!required || v.length>0),"INVALID_TEXT");
  return v;
}
export function normalizedVendorName(v:string) {
  return v.normalize("NFKC").toLowerCase().replace(/[\s\p{Z}]+/gu," ").trim();
}
export function phoneKey(v:string) {
  if (!v) return "";
  check(/^\+?[0-9() -]+$/.test(v),"INVALID_PHONE");
  const result=v.replace(/[^0-9]/g,"");
  check(result.length>=7 && result.length<=15,"INVALID_PHONE");
  return result;
}
export function vendorProfile(raw:unknown):VendorProfile {
  const v=object(raw);exactKeys(v,fields);
  const name=text(v.name,100,true),contactPerson=text(v.contactPerson,100),
    mobile=text(v.mobile,32),alternateMobile=text(v.alternateMobile,32),email=text(v.email,254),
    address=text(v.address,500),state=text(v.state,100),notes=text(v.notes,500);
  check(normalizedVendorName(name).length>0,"INVALID_NAME");
  phoneKey(mobile);phoneKey(alternateMobile);
  check(!email || /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email),"INVALID_EMAIL");
  const gstin=text(v.gstin,15),pan=text(v.pan,10);
  check(!pan || /^[A-Z]{5}[0-9]{4}[A-Z]$/.test(pan),"INVALID_PAN");
  const gstStatus=v.gstStatus;
  check(gstStatus==="UNKNOWN" || gstStatus==="UNREGISTERED" || gstStatus==="REGISTERED","INVALID_GST_STATUS");
  check(gstStatus==="REGISTERED" ? /^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][0-9A-Z]Z[0-9A-Z]$/.test(gstin) : !gstin,"INVALID_GSTIN");
  check(!pan || !gstin || gstin.slice(2,12)===pan,"GST_PAN_MISMATCH");
  const creditDays=v.creditDays;
  check(creditDays===null || (typeof creditDays==="number" && Number.isInteger(creditDays) &&
    !Object.is(creditDays,-0) && creditDays>=0 && creditDays<=3650),"INVALID_CREDIT");
  check(Array.isArray(v.typeCodes) && v.typeCodes.length<=175 &&
    v.typeCodes.every(validVendorType) &&
    new Set(v.typeCodes).size===v.typeCodes.length,"INVALID_TYPES");
  return {name,contactPerson,mobile,alternateMobile,email,address,state,gstStatus,gstin,pan,creditDays,
    notes,typeCodes:[...v.typeCodes].sort()};
}
export type VendorRecord = VendorScope & {vendorId:string; revision:number; archived:boolean; profile:VendorProfile};
export function storedVendor(doc:DocumentSnapshot,s:VendorScope,expectedId=doc.id):VendorRecord {
  try {
    const v=object(doc.data());
    check(v.version===VENDOR_VERSION && v.hotelId===s.hotelId && v.propertyId===s.propertyId &&
      v.vendorId===expectedId && typeof v.revision==="number" && Number.isSafeInteger(v.revision) &&
      v.revision>=1 && typeof v.archived==="boolean","INVALID_RECORD");
    return {...s,vendorId:vendorId(v.vendorId),revision:v.revision,archived:v.archived,profile:vendorProfile(v.profile)};
  } catch {
    throw new HttpsError("failed-precondition","Vendor record requires review.");
  }
}
export function vendorView(record:VendorRecord,tax:boolean) {
  const {gstin,pan,notes,...basic}=record.profile;
  // Notes are restricted too: free text could contain a tax identifier.
  return {...record,profile:tax?{...basic,gstin,pan,notes}:basic,taxRestricted:!tax};
}

/** Operational creation/editing requires explicit registration and a real classification.
 * Historical records and lifecycle restoration retain their original metadata. */
export function requireOperationalVendorProfile(profile:VendorProfile):void {
  if(profile.gstStatus==="UNKNOWN"||profile.typeCodes.length===0)
    throw new HttpsError("invalid-argument","Select GST registration and at least one expense type.");
}
