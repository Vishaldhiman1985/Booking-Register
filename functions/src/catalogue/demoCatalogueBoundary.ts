import { HttpsError } from "firebase-functions/v2/https";
const PROJECT = "demo-booking-register";
export function demoOnly(): void {
  if (process.env.FUNCTIONS_EMULATOR !== "true" || process.env.GCLOUD_PROJECT !== PROJECT ||
      !/^(127\.0\.0\.1|localhost):8080$/.test(process.env.FIRESTORE_EMULATOR_HOST ?? "") ||
      !/^(127\.0\.0\.1|localhost):9099$/.test(process.env.FIREBASE_AUTH_EMULATOR_HOST ?? "") ||
      process.env.GOOGLE_APPLICATION_CREDENTIALS || process.env.FIREBASE_TOKEN) {
    throw new HttpsError("failed-precondition", "Demo emulator only.");
  }
}
