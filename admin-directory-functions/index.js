"use strict";

const { initializeApp, getApps, getApp } = require("firebase-admin/app");
const { getAuth } = require("firebase-admin/auth");
const { getFirestore, FieldPath } = require("firebase-admin/firestore");
const { onCall, HttpsError } = require("firebase-functions/v2/https");
const policy = require("./directory");

function checkRuntime() {
  let configProject;
  try { configProject = JSON.parse(process.env.FIREBASE_CONFIG || "{}").projectId; } catch { /* fail closed below */ }
  const project = process.env.GCLOUD_PROJECT || process.env.GOOGLE_CLOUD_PROJECT || configProject;
  if ([process.env.GCLOUD_PROJECT, process.env.GOOGLE_CLOUD_PROJECT, configProject].some(value => value && value !== project)) {
    throw new Error("Conflicting project configuration");
  }
  policy.assertSafeRuntime(project, process.env.FUNCTIONS_EMULATOR === "true",
    process.env.FIRESTORE_EMULATOR_HOST, process.env.FIREBASE_AUTH_EMULATOR_HOST);
  return project;
}
function dataOf(snapshot) { return snapshot.exists ? snapshot.data() : null; }
function records(snapshot) { return snapshot.docs.map(doc => ({ ...doc.data(), id: doc.id })); }

async function loadCustomer(db, auth, doc) {
  const account = doc.data();
  const hotelRef = db.collection("hotels").doc(doc.id);
  const ownerUid = typeof account.ownerUid === "string" && account.ownerUid.length <= 128 &&
    account.ownerUid && !account.ownerUid.includes("/") ? account.ownerUid : null;
  const owner = ownerUid ? auth.getUser(ownerUid).catch(error => {
    if (error.code === "auth/user-not-found") return null;
    throw error;
  }) : Promise.resolve(null);
  const member = ownerUid ? db.getAll(doc.ref.collection("members").doc(ownerUid), { fieldMask: ["displayName"] }).then(snapshots => snapshots[0]) : Promise.resolve(null);
  const [hotelSnap, propertySnap, roomSnap, ownerRecord, memberSnap] = await Promise.all([
    db.getAll(hotelRef, { fieldMask: ["hotelName", "phone", "isDeleted"] }).then(snapshots => snapshots[0]),
    hotelRef.collection("managedProperties").select("hotelRemoteId", "propertyName", "isDeleted")
      .limit(policy.MAX_PROPERTIES + 1).get(),
    hotelRef.collection("rooms").select("hotelRemoteId", "propertyRemoteId", "roomName", "lifecycleStatus", "isDeleted")
      .limit(policy.MAX_ROOMS + 1).get(),
    owner, member,
  ]);
  return policy.customer({
    hotelId: doc.id, account, hotel: dataOf(hotelSnap),
    member: memberSnap ? dataOf(memberSnap) : null,
    owner: ownerRecord,
    properties: records(propertySnap), rooms: records(roomSnap),
    exceeded: propertySnap.size > policy.MAX_PROPERTIES || roomSnap.size > policy.MAX_ROOMS,
    inventoryAvailable: true,
  });
}

exports.listAdminCustomerDirectory = onCall({
  region: "asia-south1",
  // This dedicated service account must be provisioned and reviewed separately.
  // Do not use the existing functions' default, potentially write-capable identity.
  serviceAccount: "admin-customer-directory@booking-register-staging.iam.gserviceaccount.com",
  invoker: "public",
  maxInstances: 2,
  concurrency: 1,
  timeoutSeconds: 90,
  memory: "256MiB",
}, async request => {
  let project;
  try { project = checkRuntime(); }
  catch { throw new HttpsError("failed-precondition", "Customer directory is not enabled in this environment."); }

  if (!request.auth || request.auth.token.platformAdmin !== true) {
    throw new HttpsError("permission-denied", "Platform administrator access required.");
  }
  const appName = "customer-directory";
  const app = getApps().some(candidate => candidate.name === appName)
    ? getApp(appName) : initializeApp({ projectId: project }, appName);
  const auth = getAuth(app);
  let currentAdmin;
  try { currentAdmin = await auth.getUser(request.auth.uid); }
  catch { throw new HttpsError("permission-denied", "Administrator access could not be verified."); }
  const authTime = request.auth.token.auth_time;
  const validAfter = Date.parse(currentAdmin.tokensValidAfterTime || "");
  if (!policy.authorizedAdmin(currentAdmin) || !Number.isFinite(authTime) ||
      (Number.isFinite(validAfter) && authTime * 1000 < validAfter)) {
    throw new HttpsError("permission-denied", "Administrator access is no longer valid.");
  }

  const cursor = request.data?.cursor;
  if (!policy.validCursor(cursor)) throw new HttpsError("invalid-argument", "Invalid directory cursor.");
  const db = getFirestore(app);
  let accountsQuery = db.collection("hotelAccounts").select("hotelName", "ownerUid", "ownerEmail", "status")
    .orderBy(FieldPath.documentId()).limit(policy.PAGE_SIZE + 1);
  if (cursor) accountsQuery = accountsQuery.startAfter(cursor);

  try {
    const snapshot = await accountsQuery.get();
    const docs = snapshot.docs.slice(0, policy.PAGE_SIZE);
    const customers = [];
    // Bounded concurrency. No writes, imports, booking reads or collection group scans.
    for (let index = 0; index < docs.length; index += 4) {
      customers.push(...await Promise.all(docs.slice(index, index + 4).map(doc => loadCustomer(db, auth, doc))));
    }
    return { customers, nextCursor: snapshot.size > policy.PAGE_SIZE ? docs.at(-1).id : null };
  } catch {
    // Do not log phone numbers, identifiers, customer records, or raw Firebase errors.
    throw new HttpsError("unavailable", "Directory could not be loaded. No existing records were changed.");
  }
});
