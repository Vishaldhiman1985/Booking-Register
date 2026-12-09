import { getApp } from "firebase-admin/app";
import { HttpsError } from "firebase-functions/v2/https";

const STAGING="booking-register-staging";
/** Explicit fail-closed boundary. Configuration is server-side, never a request field. */
export function stagingMasterEnvironmentAllowed(env:NodeJS.ProcessEnv,adminProject:unknown):boolean {
  if(env.PMS_MASTER_API_ENABLED!=="true"||env.GCLOUD_PROJECT!==STAGING||adminProject!==STAGING||
     env.FUNCTIONS_EMULATOR||env.FIRESTORE_EMULATOR_HOST||env.FIREBASE_AUTH_EMULATOR_HOST||
     (env.GOOGLE_CLOUD_PROJECT!==undefined&&env.GOOGLE_CLOUD_PROJECT!==STAGING))return false;
  try {
    const config=JSON.parse(env.FIREBASE_CONFIG??"");
    return config!==null&&typeof config==="object"&&config.projectId===STAGING;
  }catch{return false;}
}
export function stagingMasterOnly():void {
  if(!stagingMasterEnvironmentAllowed(process.env,getApp().options.projectId))
    throw new HttpsError("failed-precondition","Staging master service is not enabled.");
}
