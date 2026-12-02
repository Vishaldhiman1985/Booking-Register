import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import {
  RulesTestEnvironment,
  assertFails,
  assertSucceeds,
  initializeTestEnvironment,
} from "@firebase/rules-unit-testing";
import { Timestamp, collection, deleteDoc, doc, getDoc, getDocs, serverTimestamp, setDoc, updateDoc, writeBatch } from "firebase/firestore";
import { afterAll, beforeAll, beforeEach, describe, test } from "vitest";

const PROJECT_ID = "demo-booking-register";
let env: RulesTestEnvironment;

function assertEmulatorOnly(): void {
  if (process.env.GCLOUD_PROJECT !== PROJECT_ID || !process.env.FIRESTORE_EMULATOR_HOST) {
    throw new Error("Safety stop: Rules tests require the demo project and Firestore emulator.");
  }
}

async function seedHotel(
  hotelId: string,
  uid: string,
  options: { active?: boolean; role?: string; expired?: boolean } = {}
): Promise<void> {
  await env.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await setDoc(doc(db, "hotelAccounts", hotelId), {
      status: "ACTIVE",
      accessUntil: Timestamp.fromMillis(Date.now() + (options.expired ? -60_000 : 86_400_000)),
    });
    await setDoc(doc(db, "hotelAccounts", hotelId, "members", uid), {
      active: options.active ?? true,
      role: options.role ?? "STAFF",
    });
    await setDoc(doc(db, "hotels", hotelId), { hotelRemoteId: hotelId, hotelName: hotelId });
    await setDoc(doc(db, "hotels", hotelId, "rooms", "room-existing"), {
      hotelRemoteId: hotelId,
      roomName: "Existing",
    });
  });
}

describe("firestore.rules", () => {
  beforeAll(async () => {
    assertEmulatorOnly();
    env = await initializeTestEnvironment({
      projectId: PROJECT_ID,
      firestore: {
        host: "127.0.0.1",
        port: 8080,
        rules: readFileSync(resolve(__dirname, "../../firestore.rules"), "utf8"),
      },
    });
  });

  beforeEach(async () => env.clearFirestore());
  afterAll(async () => env.cleanup());

  test("payroll and recurring-cost documents can only be accessed through authenticated callable", async () => {
    await seedHotel("hotel-a","owner-a",{role:"OWNER"});
    await env.withSecurityRulesDisabled(async context=>{
      const db=context.firestore();
      await setDoc(doc(db,"hotels","hotel-a","managedProperties","p1"),{hotelRemoteId:"hotel-a",isDeleted:false});
      for(const name of ["peopleEmployees","peopleContracts","peopleCharges","peopleAdvances","peoplePayments","peopleOperations"])
        await setDoc(doc(db,"hotels","hotel-a","financeProperties","p1",name,"record"),{amount:100});
    });
    for(const user of [env.authenticatedContext("owner-a"),env.unauthenticatedContext()]){
      const db=user.firestore();
      for(const name of ["peopleEmployees","peopleContracts","peopleCharges","peopleAdvances","peoplePayments","peopleOperations"]){
        const path=["hotels","hotel-a","financeProperties","p1",name];
        await assertFails(getDocs(collection(db,path.join("/"))));
        const ref=doc(db,path.join("/")+"/record");
        await assertFails(getDoc(ref));
        await assertFails(updateDoc(ref,{amount:-1}));
        await assertFails(deleteDoc(ref));
        await assertFails(setDoc(doc(db,path.join("/")+"/new"),{amount:100,role:"OWNER"}));
      }
    }
  });

  test("native Finance vendors sync within a property and deny cross-account and staff access", async () => {
    await seedHotel("hotel-a", "owner-a", { role: "OWNER" });
    await seedHotel("hotel-a", "manager-a", { role: "MANAGER" });
    await seedHotel("hotel-a", "staff-a");
    await seedHotel("hotel-b", "owner-b", { role: "OWNER" });
    await env.withSecurityRulesDisabled(async (context) => {
      const db = context.firestore();
      for (const id of ["property-a", "property-b"]) {
        await setDoc(doc(db, "hotels", "hotel-a", "managedProperties", id), {
          hotelRemoteId: "hotel-a", propertyName: id, isDeleted: false,
        });
      }
    });
    const id = "01234567-89ab-4cde-8f01-23456789abcd";
    const owner = env.authenticatedContext("owner-a").firestore();
    const manager = env.authenticatedContext("manager-a").firestore();
    const vendor = (db: typeof owner, property: string) =>
      doc(db, "hotels", "hotel-a", "financeProperties", property, "vendors", id);
    const payload = {
      hotelRemoteId: "hotel-a", propertyKey: "property-a", name: "Metro",
      createdByUid: "owner-a", createdAt: serverTimestamp(), revision: 1,
      phone: "", typeCodes: ["HE0201"], archived: false, updatedByUid: "owner-a",
      updatedAt: serverTimestamp(), changeReason: "",
    };
    await assertSucceeds(setDoc(vendor(owner, "property-a"), payload));
    const sameProperty = await assertSucceeds(getDoc(vendor(manager, "property-a")));
    if (sameProperty.get("name") !== "Metro") throw new Error("Vendor did not sync");
    const other = await assertSucceeds(getDocs(collection(manager, "hotels", "hotel-a", "financeProperties", "property-b", "vendors")));
    if (!other.empty) throw new Error("Vendor leaked into another property");
    await assertFails(getDoc(vendor(env.authenticatedContext("staff-a").firestore(), "property-a")));
    await assertFails(getDoc(vendor(env.authenticatedContext("owner-b").firestore(), "property-a")));
    await assertFails(getDoc(vendor(env.unauthenticatedContext().firestore(), "property-a")));
    await assertFails(getDocs(collection(env.unauthenticatedContext().firestore(), "hotels", "hotel-a", "financeProperties", "property-a", "vendors")));
    await assertFails(setDoc(vendor(owner, "property-b"), payload));
    await assertFails(setDoc(vendor(owner, "missing"), { ...payload, propertyKey: "missing" }));
    const second = doc(owner, "hotels", "hotel-a", "financeProperties", "property-b", "vendors", id);
    const validSecond = { ...payload, propertyKey: "property-b" };
    await assertFails(setDoc(second, { ...validSecond, createdByUid: "manager-a" }));
    await assertFails(setDoc(second, { ...validSecond, name: "x".repeat(121) }));
    await assertFails(setDoc(second, { ...validSecond, name: 1 }));
    await assertFails(setDoc(second, { ...validSecond, revision: -1 }));
    await assertFails(setDoc(second, { ...validSecond, createdAt: Timestamp.fromMillis(1) }));
    await assertFails(setDoc(second, { ...validSecond, role: "OWNER" }));
    await assertFails(setDoc(second, { hotelRemoteId: "hotel-a" }));
    await assertSucceeds(setDoc(second, validSecond));
    await assertFails(updateDoc(vendor(owner, "property-a"), { propertyKey: "property-b" }));
    await assertFails(updateDoc(vendor(owner, "property-a"), { name: "Changed" }));
    await assertFails(deleteDoc(vendor(owner, "property-a")));
    await assertFails(setDoc(vendor(env.authenticatedContext("staff-a").firestore(), "property-b"), validSecond));
    await assertFails(setDoc(doc(owner, "hotels", "hotel-a", "financeProperties", "property-a", "expenses", id), { amount: 100 }));
  });

  test("Finance bill and payment transactions reconcile and reject orphan or excessive payments", async () => {
    await seedHotel("hotel-a", "owner-a", { role: "OWNER" });
    await seedHotel("hotel-a", "manager-a", { role: "MANAGER" });
    await seedHotel("hotel-a", "staff-a");
    await seedHotel("hotel-b", "owner-b", { role: "OWNER" });
    await env.withSecurityRulesDisabled(async context => {
      const db=context.firestore();
      for (const property of ["property-a","property-b"]) {
        await setDoc(doc(db,"hotels","hotel-a","managedProperties",property),{
          hotelRemoteId:"hotel-a",propertyName:property,isDeleted:false,
        });
      }
    });
    const db=env.authenticatedContext("owner-a").firestore();
    const manager=env.authenticatedContext("manager-a").firestore();
    const vendorId="01234567-89ab-4cde-8f01-23456789abcd";
    const billId="11234567-89ab-4cde-8f01-23456789abcd";
    const p1="21234567-89ab-4cde-8f01-23456789abcd";
    const p2="31234567-89ab-4cde-8f01-23456789abcd";
    const path=["hotels","hotel-a","financeProperties","property-a"];
    const vr=doc(db,...path,"vendors",vendorId);
    const br=doc(db,...path,"bills",billId);
    const scope={hotelRemoteId:"hotel-a",propertyKey:"property-a"};
    const actor={createdByUid:"owner-a",createdAt:serverTimestamp(),updatedByUid:"owner-a",updatedAt:serverTimestamp(),revision:1};
    const date=Timestamp.fromDate(new Date("2026-01-01T00:00:00Z"));
    await assertSucceeds(setDoc(vr,{...scope,...actor,name:"Metro",phone:"",typeCodes:["HE0201","HE0205"],archived:false,changeReason:""}));
    await assertFails(updateDoc(vr,{typeCodes:["HE0101"],revision:2,updatedByUid:"owner-a",updatedAt:serverTimestamp(),changeReason:"Invalid payroll"}));
    await assertSucceeds(updateDoc(vr,{phone:"1234",revision:2,updatedByUid:"owner-a",updatedAt:serverTimestamp(),changeReason:"Phone updated"}));
    const bill={...scope,...actor,vendorId,vendorName:"Metro",categoryCode:"HC02",typeCode:"HE0205",
      department:"Kitchen",amountPaise:100000,paidPaise:0,date,gstBill:false,notes:"",stockPending:false,lastPaymentId:""};
    await assertFails(setDoc(br,{...bill,stockPending:true}));
    await assertFails(setDoc(br,{...bill,typeCode:"HE0201",stockPending:true}));
    await assertFails(setDoc(br,{...bill,typeCode:"HE0201",stockPending:false}));
    await assertFails(setDoc(br,{...bill,typeCode:"HE0202"}));
    await assertFails(setDoc(br,{...bill,categoryCode:"HC03"}));
    await assertFails(setDoc(br,{...bill,vendorId:"no_payee",vendorName:"Random Purchase"}));
    await assertFails(setDoc(br,{...bill,paidPaise:50000,lastPaymentId:p1}));
    await assertFails(setDoc(br,{...bill,stockTracked:false,stockGroups:[]}));
    const catalogPath=["hotels","hotel-a","financeCatalogDefaults","TYPE_HE0205"];
    await assertFails(setDoc(doc(db,...catalogPath),{kind:"TYPE",key:"HE0205",value:{stockable:false,groups:[]}}));
    await env.withSecurityRulesDisabled(async ctx=>{
      await setDoc(doc(ctx.firestore(),...catalogPath),{kind:"TYPE",key:"HE0205",value:{stockable:true,groups:["grocery"]},revision:1});
    });
    await assertFails(setDoc(br,bill));
    await assertFails(getDoc(doc(db,...catalogPath)));
    await env.withSecurityRulesDisabled(async ctx=>{await deleteDoc(doc(ctx.firestore(),...catalogPath));});
    await assertSucceeds(setDoc(br,bill));
    const pay=(amountPaise:number)=>({...scope,billId,vendorId,amountPaise,date,method:"UPI",reference:"",
      createdByUid:"owner-a",createdAt:serverTimestamp()});
    const patch=(paidPaise:number,lastPaymentId:string,revision:number)=>({
      paidPaise,lastPaymentId,revision,updatedByUid:"owner-a",updatedAt:serverTimestamp()});
    await assertFails(setDoc(doc(db,...path,"payments",p1),pay(50000)));
    await assertFails(updateDoc(br,patch(50000,p1,2)));
    const first=writeBatch(db);
    first.update(br,patch(40000,p1,2));
    first.set(doc(db,...path,"payments",p1),pay(40000));
    await assertSucceeds(first.commit());
    const other=await assertSucceeds(getDoc(doc(manager,...path,"bills",billId)));
    if(other.get("paidPaise")!==40000)throw Error("Partial payment did not sync");
    const tooMuch=writeBatch(db);
    tooMuch.update(br,patch(110000,p2,3));
    tooMuch.set(doc(db,...path,"payments",p2),pay(70000));
    await assertFails(tooMuch.commit());
    const mismatch=writeBatch(db);
    mismatch.update(br,patch(100000,p2,3));
    mismatch.set(doc(db,...path,"payments",p2),pay(50000));
    await assertFails(mismatch.commit());
    await env.withSecurityRulesDisabled(async context=>{
      await setDoc(doc(context.firestore(),...path,"financeEntryLocks","2026_1"),{locked:true});
    });
    await assertFails(setDoc(doc(db,...path,"bills","51234567-89ab-4cde-8f01-23456789abcd"),bill));
    const blocked=writeBatch(db);
    blocked.update(br,patch(100000,p2,3));
    blocked.set(doc(db,...path,"payments",p2),pay(60000));
    await assertFails(blocked.commit());
    await assertFails(updateDoc(doc(db,...path,"financeEntryLocks","2026_1"),{locked:false}));
    await env.withSecurityRulesDisabled(async context=>{
      await setDoc(doc(context.firestore(),...path,"financeEntryLocks","2026_1"),{locked:false});
    });
    // A bill stays payable when vendor is archived; new bills are blocked.
    await assertSucceeds(updateDoc(vr,{archived:true,revision:3,updatedByUid:"owner-a",updatedAt:serverTimestamp(),changeReason:"Supplier closed"}));
    const second=writeBatch(db);
    second.update(br,patch(100000,p2,3));
    second.set(doc(db,...path,"payments",p2),pay(60000));
    await assertSucceeds(second.commit());
    await assertFails(updateDoc(br,{amountPaise:200000}));
    await assertFails(deleteDoc(doc(db,...path,"payments",p2)));
    await assertFails(deleteDoc(br));
    const rId="41234567-89ab-4cde-8f01-23456789abcd";
    const random={...bill,vendorId:"no_payee",vendorName:"Random Purchase",paidPaise:100000,lastPaymentId:rId};
    const randomBatch=writeBatch(db);
    randomBatch.set(doc(db,...path,"bills",rId),random);
    randomBatch.set(doc(db,...path,"payments",rId),{...pay(100000),billId:rId,vendorId:"no_payee"});
    await assertSucceeds(randomBatch.commit());
    const staff=env.authenticatedContext("staff-a").firestore();
    const outsider=env.authenticatedContext("owner-b").firestore();
    await assertFails(getDoc(doc(staff,...path,"bills",billId)));
    await assertFails(getDoc(doc(outsider,...path,"payments",p1)));
    const otherProperty=await assertSucceeds(getDocs(collection(manager,"hotels","hotel-a","financeProperties","property-b","bills")));
    if(!otherProperty.empty)throw Error("Bill leaked to another property");
  });

  test("purchase, receipts, stock counts and operation log cannot be mutated by clients", async()=>{
    await seedHotel("hotel-a","owner-a",{role:"OWNER"});
    await seedHotel("hotel-a","staff-a");
    await seedHotel("hotel-b","owner-b",{role:"OWNER"});
    const path=["hotels","hotel-a","financeProperties","property-a"];
    await env.withSecurityRulesDisabled(async ctx=>{
      const db=ctx.firestore();
      await setDoc(doc(db,"hotels","hotel-a","managedProperties","property-a"),{hotelRemoteId:"hotel-a",isDeleted:false});
      for(const name of ["orders","stockReceipts","stockControl","stockMonths","stockDrafts","vendorAdvances","purchaseOperations"])
        await setDoc(doc(db,...path,name,"record"),{hotelRemoteId:"hotel-a",propertyKey:"property-a",revision:1});
    });
    const owner=env.authenticatedContext("owner-a").firestore();
    for(const name of ["orders","stockReceipts","stockControl","stockMonths","stockDrafts","vendorAdvances","purchaseOperations"]){
      const docRef=doc(owner,...path,name,"record");
      if(name==="purchaseOperations")await assertFails(getDoc(docRef));else await assertSucceeds(getDoc(docRef));
      await assertFails(setDoc(doc(owner,...path,name,"new"),{revision:1}));
      await assertFails(updateDoc(docRef,{revision:2}));
      await assertFails(deleteDoc(docRef));
      for(const db of [env.unauthenticatedContext().firestore(),env.authenticatedContext("staff-a").firestore(),env.authenticatedContext("owner-b").firestore()])
        await assertFails(getDocs(collection(db,...path,name)));
    }
  });

  test("unauthenticated access is denied", async () => {
    await seedHotel("hotel-a", "owner-a", { role: "OWNER" });
    await assertFails(getDoc(doc(env.unauthenticatedContext().firestore(), "hotels", "hotel-a")));
  });

  test("inactive member is denied", async () => {
    await seedHotel("hotel-a", "inactive", { active: false });
    await assertFails(getDoc(doc(env.authenticatedContext("inactive").firestore(), "hotels", "hotel-a")));
  });

  test("expired hotel account is denied", async () => {
    await seedHotel("hotel-a", "expired", { expired: true });
    await assertFails(getDoc(doc(env.authenticatedContext("expired").firestore(), "hotels", "hotel-a")));
  });

  test("Hotel A member cannot read Hotel B", async () => {
    await seedHotel("hotel-a", "user-a");
    await seedHotel("hotel-b", "user-b");
    await assertFails(getDoc(doc(env.authenticatedContext("user-a").firestore(), "hotels", "hotel-b")));
  });

  test("authorised member can read own hotel data", async () => {
    await seedHotel("hotel-a", "staff-a");
    const db = env.authenticatedContext("staff-a").firestore();
    await assertSucceeds(getDoc(doc(db, "hotels", "hotel-a")));
    await assertSucceeds(getDoc(doc(db, "hotels", "hotel-a", "rooms", "room-existing")));
  });

  test("clients cannot write server-owned financial collections and locks", async () => {
    await seedHotel("hotel-a", "owner-a", { role: "OWNER" });
    const db = env.authenticatedContext("owner-a").firestore();
    for (const collectionName of [
      "bookingPayments", "bookingFinancialLines", "bookingAccountingCharges",
      "foodBills", "foodBillItems", "bookingLocks",
      "bookingAuditEvents",
    ]) {
      await assertFails(setDoc(doc(db, "hotels", "hotel-a", collectionName, "client-write"), {
        hotelRemoteId: "hotel-a",
      }));
    }
  });

  test("owner and manager can create correctly scoped rooms and menu items", async () => {
    for (const [uid, role] of [["owner-a", "OWNER"], ["manager-a", "MANAGER"]]) {
      await seedHotel("hotel-a", uid, { role });
      const db = env.authenticatedContext(uid).firestore();
      await assertSucceeds(setDoc(doc(db, "hotels", "hotel-a", "rooms", `room-${uid}`), {
        hotelRemoteId: "hotel-a", roomName: `Room ${uid}`,
      }));
      await assertSucceeds(setDoc(doc(db, "hotels", "hotel-a", "foodMenuItems", `food-${uid}`), {
        hotelRemoteId: "hotel-a", itemName: "Tea",
      }));
      await assertSucceeds(setDoc(doc(db, "hotels", "hotel-a", "serviceMenuItems", `service-${uid}`), {
        hotelRemoteId: "hotel-a", itemName: "Laundry",
      }));
    }
  });

  test("staff cannot write rooms or menu items", async () => {
    await seedHotel("hotel-a", "staff-a", { role: "STAFF" });
    const db = env.authenticatedContext("staff-a").firestore();
    await assertFails(setDoc(doc(db, "hotels", "hotel-a", "rooms", "room-new"), { hotelRemoteId: "hotel-a" }));
    await assertFails(setDoc(doc(db, "hotels", "hotel-a", "foodMenuItems", "food-new"), { hotelRemoteId: "hotel-a" }));
  });

  test("manager cannot create room or menu data scoped to another hotel", async () => {
    await seedHotel("hotel-a", "manager-a", { role: "MANAGER" });
    const db = env.authenticatedContext("manager-a").firestore();
    await assertFails(setDoc(doc(db, "hotels", "hotel-a", "rooms", "wrong-hotel"), { hotelRemoteId: "hotel-b" }));
    await assertFails(setDoc(doc(db, "hotels", "hotel-a", "foodMenuItems", "wrong-hotel"), { hotelRemoteId: "hotel-b" }));
  });

  test("manager cannot bypass protected room lifecycle fields or hard-delete rooms", async () => {
    await seedHotel("hotel-a", "manager-a", { role: "MANAGER" });
    const db = env.authenticatedContext("manager-a").firestore();
    const room = doc(db, "hotels", "hotel-a", "rooms", "room-existing");
    await assertFails(setDoc(room, {
      hotelRemoteId: "hotel-a",
      roomName: "Existing",
      lifecycleStatus: "RETIRED",
      lifecycleReason: "Client bypass",
      retiredAtMillis: Date.now(),
      isDeleted: false,
    }));
    await assertFails(deleteDoc(room));
  });

  test("manager can still edit ordinary room details without changing lifecycle", async () => {
    await seedHotel("hotel-a", "manager-a", { role: "MANAGER" });
    const db = env.authenticatedContext("manager-a").firestore();
    await assertSucceeds(setDoc(doc(db, "hotels", "hotel-a", "rooms", "room-existing"), {
      hotelRemoteId: "hotel-a",
      roomName: "Renamed safely",
    }));
  });
});
