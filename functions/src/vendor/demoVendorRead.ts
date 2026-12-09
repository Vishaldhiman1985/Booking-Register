/** Step 4C first slice. Read-only, authenticated and emulator-only. */
import { getFirestore } from "firebase-admin/firestore";
import { HttpsError,onCall } from "firebase-functions/v2/https";
import { demoOnly } from "../catalogue/demoCatalogueBoundary";
import { stagingMasterOnly } from "../masters/stagingMasterBoundary";
import { id,object,exactKeys } from "../finance/financeContract";
import { authorizeVendor,denyVendor,vendorCollection,vendorId } from "./demoVendorAccess";
import { storedVendor,vendorView } from "./demoVendorProfile";

const vendorReadCallable=(boundary:()=>void)=>onCall(async request=>{
  boundary();
  if (!request.auth) throw new HttpsError("unauthenticated","Sign in required.");
  let uid:string;
  try { uid=id(request.auth.uid); } catch { denyVendor(); }
  let scope:{hotelId:string;propertyId:string},target:string;
  try {
    const v=object(request.data);exactKeys(v,["hotelId","propertyId","vendorId"]);
    scope={hotelId:id(v.hotelId),propertyId:id(v.propertyId)};target=vendorId(v.vendorId);
  } catch { throw new HttpsError("invalid-argument","Invalid vendor request."); }
  return getFirestore().runTransaction(async tx=>{
    const access=await authorizeVendor(tx,scope,uid,["READ"]);
    const doc=await tx.get(vendorCollection(scope).doc(target));
    return {record:doc.exists?vendorView(storedVendor(doc,scope),access.tax):null};
  });
});

export const demoVendorRead=vendorReadCallable(demoOnly);
export const stagingVendorRead=vendorReadCallable(stagingMasterOnly);
