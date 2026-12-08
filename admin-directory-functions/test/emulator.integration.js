// Synthetic demo project integration test. Never run against any cloud project.
"use strict";
const assert = require("node:assert/strict");
const { initializeApp } = require("firebase-admin/app");
const { getAuth } = require("firebase-admin/auth");
const { getFirestore } = require("firebase-admin/firestore");
const { DEMO, assertSafeRuntime } = require("../directory");
assertSafeRuntime(process.env.GCLOUD_PROJECT, true,
  process.env.FIRESTORE_EMULATOR_HOST, process.env.FIREBASE_AUTH_EMULATOR_HOST);
assert.equal(process.env.FIRESTORE_EMULATOR_HOST, "127.0.0.1:8180");
assert.equal(process.env.FIREBASE_AUTH_EMULATOR_HOST, "127.0.0.1:9199");

const app = initializeApp({ projectId: DEMO });
const auth = getAuth(app);
const db = getFirestore(app);
const authUrl = "http://127.0.0.1:9199/identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=demo-only";
const useDirectHandler = process.env.ADMIN_DIRECTORY_DIRECT_HANDLER === "1";
if (useDirectHandler) process.env.FUNCTIONS_EMULATOR = "true";
const functionUrl = "http://127.0.0.1:5101/" + DEMO + "/asia-south1/listAdminCustomerDirectory";
async function login(email) {
  const response = await fetch(authUrl, {
    method: "POST", headers: { "content-type": "application/json" },
    body: JSON.stringify({ email, password:"DemoOnly-Pass123!", returnSecureToken:true }),
  });
  const body = await response.json();
  assert.equal(response.ok, true, "Synthetic sign-in failed");
  return body.idToken;
}
async function call(token, data = {}) {
  if (useDirectHandler) {
    // Functions emulator needs Unix domain sockets, which some local sandboxes
    // disallow. Exercise the real exported callable handler with authenticated
    // Auth-emulator ID tokens and Firestore emulator, without claiming HTTP coverage.
    const { listAdminCustomerDirectory } = require("../index");
    const decoded = token ? await auth.verifyIdToken(token) : null;
    try {
      const result = await listAdminCustomerDirectory.run({
        auth: decoded ? { uid: decoded.uid, token: decoded } : undefined, data,
      });
      return { response:{ok:true}, body:{result} };
    } catch(error) {
      return { response:{ok:false}, body:{error:{status:String(error.code).toUpperCase().replace(/-/g,"_"),message:error.message}} };
    }
  }
  const headers = { "content-type": "application/json" };
  if (token) headers.authorization = "Bearer " + token;
  const response = await fetch(functionUrl, { method:"POST", headers, body:JSON.stringify({data}) });
  return { response, body:await response.json() };
}
(async () => {
  const admin = await auth.createUser({email:"admin@synthetic.invalid",password:"DemoOnly-Pass123!"});
  await auth.setCustomUserClaims(admin.uid, {platformAdmin:true});
  const normal = await auth.createUser({email:"owner@synthetic.invalid",password:"DemoOnly-Pass123!",displayName:"Synthetic Owner",phoneNumber:"+12025550123"});
  await auth.setCustomUserClaims(normal.uid,{hotelRole:"OWNER",hotelId:"account-00"});
  let batch = db.batch();
  for (let i=0;i<21;i++) {
    const id = "account-" + String(i).padStart(2,"0");
    const account = db.collection("hotelAccounts").doc(id);
    const hotel = db.collection("hotels").doc(id);
    batch.set(account,{ ownerEmail:"owner@synthetic.invalid", ...(i===0?{ownerUid:normal.uid}:{}), status:"ACTIVE" });
    batch.set(hotel,{hotelName:i===0?"Synthetic Group":"Synthetic "+i,phone:i===0?"+12025550124":null});
    if(i===0) {
      batch.set(hotel.collection("managedProperties").doc("p1"),{hotelRemoteId:id,propertyName:"Alpha",isDeleted:false});
      batch.set(hotel.collection("managedProperties").doc("p2"),{hotelRemoteId:id,propertyName:"Beta",isDeleted:false});
      [
        ["r1","p1","ACTIVE",false],["r2","p1","DISABLED",false],
        ["r3","p2","ACTIVE",false],["r4","p2","RETIRED",false],
        ["r5","p2","ACTIVE",true],["r6",null,"ACTIVE",false]
      ].forEach(([rid,propertyRemoteId,lifecycleStatus,isDeleted])=>{
        batch.set(hotel.collection("rooms").doc(rid),{hotelRemoteId:id,propertyRemoteId,lifecycleStatus,isDeleted,roomName:rid});
      });
    }
  }
  await batch.commit();
  const before = await db.collection("hotelAccounts").get();
  const beforeData = before.docs.map(doc=>[doc.id,doc.data()]);
  const hotel = db.collection("hotels").doc("account-00");
  const snapshotInventory = async () => [
    (await hotel.get()).data(),
    (await hotel.collection("managedProperties").get()).docs.map(doc=>[doc.id,doc.data()]),
    (await hotel.collection("rooms").get()).docs.map(doc=>[doc.id,doc.data()]),
  ];
  const beforeInventory = await snapshotInventory();
  const [noAuth, ownerToken, adminToken] = await Promise.all([call(null),login("owner@synthetic.invalid"),login("admin@synthetic.invalid")]);
  assert.equal(noAuth.body.error.status,"PERMISSION_DENIED");
  assert.equal((await call(ownerToken)).body.error.status,"PERMISSION_DENIED");
  const first = await call(adminToken);
  assert.equal(first.response.ok,true,JSON.stringify(first.body.error));
  assert.equal(first.body.result.customers.length,20);
  const firstCustomer = first.body.result.customers[0];
  assert.equal(firstCustomer.organisationName,"Synthetic Group");
  assert.equal(firstCustomer.ownerName,"Synthetic Owner");
  assert.equal(firstCustomer.ownerMobile,"+12025550123");
  assert.equal(firstCustomer.organisationPhone,"+12025550124");
  assert.equal(firstCustomer.whatsappDigits,"12025550123");
  assert.equal(firstCustomer.propertyCount,2);
  assert.equal(firstCustomer.listedRooms,4);
  assert.equal(firstCustomer.unassignedRooms,1);
  assert.equal(firstCustomer.disabledRooms,1);
  const second = await call(adminToken,{cursor:first.body.result.nextCursor});
  assert.equal(second.response.ok,true,JSON.stringify(second.body.error));
  assert.equal(second.body.result.customers.length,1);
  assert.equal(second.body.result.nextCursor,null);
  assert.notEqual(second.body.result.customers[0].accountId,firstCustomer.accountId);
  assert.equal((await call(adminToken,{cursor:"../wrong"})).body.error.status,"INVALID_ARGUMENT");
  await auth.setCustomUserClaims(admin.uid,{platformAdmin:false});
  assert.equal((await call(adminToken)).body.error.status,"PERMISSION_DENIED");
  const after = await db.collection("hotelAccounts").get();
  assert.deepEqual(after.docs.map(doc=>[doc.id,doc.data()]),beforeData);
  assert.deepEqual(await snapshotInventory(),beforeInventory);
  console.log("PASS: " + (useDirectHandler ? "direct callable handler" : "HTTP callable") + " with synthetic Auth/Firestore, revoked admin, 21-account pagination, unchanged account and inventory records, contact and room counts");
})().catch(error => { console.error(error); process.exitCode=1; });
