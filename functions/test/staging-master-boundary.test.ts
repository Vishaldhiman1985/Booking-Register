import {test,expect} from "vitest";
import {stagingMasterEnvironmentAllowed} from "../src/masters/stagingMasterBoundary";
import {readCatalogueAsset} from "../src/catalogue/packagedCatalogue";
import {vendorProfile,requireOperationalVendorProfile} from "../src/vendor/demoVendorProfile";
import {readFileSync} from "node:fs";
import {resolve} from "node:path";

const staging="booking-register-staging";
const env={GCLOUD_PROJECT:staging,GOOGLE_CLOUD_PROJECT:staging,
  FIREBASE_CONFIG:JSON.stringify({projectId:staging}),PMS_MASTER_API_ENABLED:"true"};
test("staging master API requires affirmative server flag and consistent project identity",()=>{
  expect(stagingMasterEnvironmentAllowed(env,staging)).toBe(true);
  for(const bad of [
    {...env,PMS_MASTER_API_ENABLED:"false"}, {...env,GCLOUD_PROJECT:"other-project"},
    {...env,GOOGLE_CLOUD_PROJECT:"other-project"}, {...env,FIREBASE_CONFIG:"{}"},
    {...env,FIREBASE_CONFIG:"malformed"}, {...env,FUNCTIONS_EMULATOR:"true"},
    {...env,FIRESTORE_EMULATOR_HOST:"localhost:8080"}, {...env,FIREBASE_AUTH_EMULATOR_HOST:"localhost:9099"}
  ])expect(stagingMasterEnvironmentAllowed(bad,staging)).toBe(false);
  expect(stagingMasterEnvironmentAllowed(env,"other-project")).toBe(false);
  expect(stagingMasterEnvironmentAllowed(env,undefined)).toBe(false);
});
test("deployment catalogue files are byte-identical to Android canonical assets",()=>{
  for(const name of ["expense-master.json","purchase-master.json","purchase-unit-defaults.json"] as const)
    expect(readCatalogueAsset(name)).toBe(readFileSync(resolve(__dirname,"../../app/src/main/assets/catalogue",name),"utf8"));
});
test("operational vendor validation requires classification and explicit GST registration without invalidating history",()=>{
  const historical=vendorProfile({name:"Supplier",contactPerson:"",mobile:"",alternateMobile:"",email:"",
    address:"",state:"",gstStatus:"UNKNOWN",gstin:"",pan:"",creditDays:null,notes:"",typeCodes:[]});
  expect(()=>requireOperationalVendorProfile(historical)).toThrow();
  expect(()=>requireOperationalVendorProfile({...historical,gstStatus:"UNREGISTERED"})).toThrow();
  expect(()=>requireOperationalVendorProfile({...historical,typeCodes:["HE0201"]})).toThrow();
  expect(()=>requireOperationalVendorProfile({...historical,gstStatus:"UNREGISTERED",typeCodes:["HE0201"]})).not.toThrow();
});
