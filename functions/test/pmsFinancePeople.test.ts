import {initializeApp,deleteApp} from "firebase-admin/app";
import {Timestamp,getFirestore} from "firebase-admin/firestore";
import {randomUUID} from "node:crypto";
import {beforeAll,afterAll,describe,expect,test} from "vitest";
import {executePmsPeople,salaryPreview,advancePlan,leaseSplit} from "../src/pmsFinancePeople";
import {executePmsFinance} from "../src/pmsFinancePurchase";

const projectId="demo-booking-register",hotelId="people-test",propertyKey="p1";
const app=initializeApp({projectId},"pms-people-tests"),db=getFirestore(app);
const d=new Date(Date.now()+330*60_000);
d.setUTCDate(1);d.setUTCMonth(d.getUTCMonth()-1);
const m=d.toISOString().slice(0,7),date=m+"-01";
const invoke=(action:string,fields:Record<string,unknown>={},operationId=randomUUID(),uid="owner",property=propertyKey)=>
    executePmsPeople(db,uid,{hotelId,propertyKey:property,action,operationId,...fields}) as Promise<any>;

describe("native payroll and recurring costs",()=>{
    beforeAll(async()=>{
        if(process.env.GCLOUD_PROJECT!==projectId||!process.env.FIRESTORE_EMULATOR_HOST)throw Error("Emulator only");
        await db.doc("hotelAccounts/"+hotelId).set({status:"ACTIVE",accessUntil:Timestamp.fromMillis(Date.now()+86400000)});
        for(const [uid,role] of [["owner","OWNER"],["manager","MANAGER"],["staff","STAFF"]])
            await db.doc("hotelAccounts/"+hotelId+"/members/"+uid).set({active:true,role});
        await db.doc("hotels/"+hotelId).set({hotelRemoteId:hotelId});
        for(const p of ["p1","p2","p3","p4"])await db.doc("hotels/"+hotelId+"/managedProperties/"+p).set({hotelRemoteId:hotelId,isDeleted:false});
        const food=(id:string,p:string,status:string,taxableAmount:number)=>db.doc("hotels/"+hotelId+"/foodBills/"+id).set({hotelRemoteId:hotelId,propertyRemoteId:p,status,taxableAmount,billMillis:Date.parse(date),isDeleted:false});
        await food("f1","p1","ISSUED",100);await food("f2","p2","ISSUED",999);await food("f3","p1","CANCELLED",444);
    });
    afterAll(async()=>{await deleteApp(app)});
    test("staff profiles can be corrected without rewriting an issued salary", async () => {
        const property = "staff-profile";
        await db.doc("hotels/" + hotelId + "/managedProperties/" + property).set({hotelRemoteId: hotelId, isDeleted: false});
        const root = db.doc("hotels/" + hotelId + "/financeProperties/" + property);
        const call = (action: string, fields: Record<string, unknown>, operation = randomUUID()) =>
            invoke(action, fields, operation, "owner", property);
        const {id} = await call("ADD_EMPLOYEE", {name: "Original Staff", role: "Helper", department: "Kitchen",
            joined: date, monthly: 150_000, rest: 4, payDay: 7});
        const {id: issued} = await call("ISSUE_SALARY", {employeeId: id, period: m, revision: 1, absence: 0, extra: 0,
            adjustment: 0, reason: ""});
        const issuedBill = root.collection("peopleCharges").doc(issued);
        const before = (await issuedBill.get()).data();
        const fields = {employeeId: id, revision: 1, name: "Staff corrected", role: "Senior Chef", department: "Kitchen",
            joined: date, monthly: 150_000, effective: m, reason: "Verified staff directory"};
        await expect(call("EDIT_STAFF", {...fields, joined: m + "-02"})).rejects.toThrow(/issued salary/);
        await expect(call("EDIT_STAFF", {...fields, monthly: 160_000})).rejects.toThrow(/issued and existing rates/);
        const request = randomUUID();
        expect(await call("EDIT_STAFF", fields, request)).toMatchObject({id});
        await call("EDIT_STAFF", fields, request);
        await expect(call("EMPLOYEE_DESIGNATION", {employeeId: id, revision: 1, role: "Chef", reason: "Verified staff promotion"}))
            .rejects.toThrow(/changed/);
        await call("EMPLOYEE_DESIGNATION", {employeeId: id, revision: 2, role: "Chef", reason: "Verified staff promotion"});
        expect((await root.collection("peopleEmployees").doc(id).get()).data())
            .toMatchObject({name: "Staff corrected", role: "Chef", revision: 3});
        expect((await issuedBill.get()).data()).toEqual(before);
    }, 45000);
    test("one vendor payment settles recurring and direct liabilities in order and reverses atomically", async () => {
        const property = "vendor-account";
        await db.doc("hotels/" + hotelId + "/managedProperties/" + property).set({hotelRemoteId: hotelId, isDeleted: false});
        const root = db.doc("hotels/" + hotelId + "/financeProperties/" + property);
        const vendorId = randomUUID(), billId = randomUUID();
        const scope = {hotelRemoteId: hotelId, propertyKey: property};
        await root.collection("vendors").doc(vendorId).set({
            ...scope, name: "Vendor across expenses", typeCodes: ["HE0501", "HE1003"], archived: false, revision: 1
        });
        const people = (action: string, fields: Record<string, unknown> = {}, op = randomUUID()) =>
            invoke(action, fields, op, "owner", property);
        const purchase = (action: string, fields: Record<string, unknown>, operationId = randomUUID(), propertyId = property) =>
            executePmsFinance(db, "owner", {hotelId, propertyKey: propertyId, action, operationId, ...fields}) as Promise<any>;
        const contract = (await people("ADD_CONTRACT", {vendorId, department: "Administration", typeCode: "HE0501",
            effective: m, amount: 20_000, mode: "NONE", rate: 0, day: 2,
            propertyGst: "UNKNOWN", landlordStatus: "UNKNOWN"})).id;
        const archive = {vendorId, archived: true, revision: 1, reason: "Vendor no longer supplies the property"};
        await expect(purchase("SET_VENDOR_ARCHIVED", archive)).rejects.toThrow(/active recurring/);
        const charge = (await people("ISSUE_FIXED", {contractId: contract, period: m, revision: 1})).id;
        const direct = root.collection("bills").doc(billId);
        const recurring = root.collection("peopleCharges").doc(charge);
        await direct.set({...scope, vendorId, date: Timestamp.fromDate(new Date(m + "-03T00:00:00Z")),
            typeCode: "HE1003", amountPaise: 30_000, paidPaise: 0, revision: 1, lastPaymentId: ""});

        const fields = {vendorId, date: m + "-04", amount: 35_000, method: "UPI", reference: "Shared bank proof",
            allocations: [{billId: "recurring_" + charge, amountPaise: 20_000}, {billId, amountPaise: 15_000}]};
        await expect(purchase("PAY_VENDOR_ACCOUNT", fields, randomUUID(), "p2")).rejects.toThrow();
        await expect(purchase("PAY_VENDOR_ACCOUNT", {...fields, allocations: fields.allocations.slice().reverse()})).rejects.toThrow();
        const batch = randomUUID();
        const result = await purchase("PAY_VENDOR_ACCOUNT", fields, batch);
        expect(await purchase("PAY_VENDOR_ACCOUNT", fields, batch)).toEqual(result);
        await expect(purchase("PAY_VENDOR_ACCOUNT", {...fields, amount: 1}, batch)).rejects.toThrow();
        await expect(purchase("VENDOR_ADVANCE", {vendorId, date: fields.date, method: fields.method,
            amount: 1, reference: fields.reference})).rejects.toThrow(/Reference/);
        expect((await direct.get()).get("paidPaise")).toBe(15_000);
        expect((await recurring.get()).get("paid")).toBe(20_000);
        const directPayments = await root.collection("payments").get();
        const recurringPayments = await root.collection("peoplePayments").get();
        expect(directPayments.docs).toHaveLength(1);
        expect(recurringPayments.docs).toHaveLength(1);
        expect(directPayments.docs[0].get("vendorBatchId")).toBe(batch);
        expect(recurringPayments.docs[0].get("vendorBatchId")).toBe(batch);
        await expect(people("REVERSE_PEOPLE_PAYMENT", {sourceId: contract, paymentId: recurringPayments.docs[0].get("groupId"),
            reason: "Correct shared vendor payment"})).rejects.toThrow(/vendor ledger/);
        const reversal = {vendorId, paymentId: batch, isAdvance: false, reason: "Correct shared vendor payment"};
        const reversalId = randomUUID();
        const reversed = await purchase("REVERSE_VENDOR_PAYMENT", reversal, reversalId);
        expect(await purchase("REVERSE_VENDOR_PAYMENT", reversal, reversalId)).toEqual(reversed);
        await expect(purchase("REVERSE_VENDOR_PAYMENT", reversal)).rejects.toThrow();
        expect((await direct.get()).get("paidPaise")).toBe(0);
        expect((await recurring.get()).get("paid")).toBe(0);
        expect((await directPayments.docs[0].ref.get()).get("reversedOn")).toBeInstanceOf(Timestamp);
        expect((await recurringPayments.docs[0].ref.get()).get("reversedOn")).toMatch(/^20/);

        const advanceId = randomUUID(), allocationId = randomUUID();
        await purchase("VENDOR_ADVANCE", {vendorId, date: fields.date, method: "Cash", reference: "",
            amount: 12_000}, advanceId);
        const allocation = {advanceId, chargeId: charge, amount: 7_000};
        await expect(purchase("ALLOCATE_RECURRING_ADVANCE", allocation, randomUUID(), "p2")).rejects.toThrow();
        const applied = await purchase("ALLOCATE_RECURRING_ADVANCE", allocation, allocationId);
        expect(await purchase("ALLOCATE_RECURRING_ADVANCE", allocation, allocationId)).toEqual(applied);
        await expect(purchase("ALLOCATE_RECURRING_ADVANCE", allocation)).rejects.toThrow(/exceeds/);
        expect((await recurring.get()).get("paid")).toBe(7_000);
        const advance = root.collection("vendorAdvances").doc(advanceId);
        expect((await advance.get()).data()).toMatchObject({allocatedPaise: 7_000,
            recurringAllocations: [{id: allocationId, amount: 7_000, chargeId: charge}]});
        expect((await root.collection("peoplePayments").doc(allocationId).get()).data())
            .toMatchObject({vendorAdvanceId: advanceId, chargeId: charge, amount: 7_000, reference: ""});
        await expect(people("REVERSE_PEOPLE_PAYMENT", {sourceId: contract, paymentId: allocationId,
            reason: "Correct the recorded payment"})).rejects.toThrow(/accountant review/);
        await expect(purchase("REVERSE_VENDOR_PAYMENT", {...reversal, paymentId: advanceId, isAdvance: true}))
            .rejects.toThrow(/allocated/);
        await people("CONTRACT_END", {contractId: contract, revision: 1, lastMonth: m, reason: "Agreement ended"});
        const archiveId = randomUUID();
        const archived = await purchase("SET_VENDOR_ARCHIVED", archive, archiveId);
        expect(await purchase("SET_VENDOR_ARCHIVED", archive, archiveId)).toEqual(archived);
        expect((await root.collection("vendors").doc(vendorId).get()).data()).toMatchObject({archived: true, revision: 2});
        expect((await recurring.get()).get("paid")).toBe(7_000);
    }, 45000);
    test("verified vendor identity and future contract successors preserve every issued bill", async () => {
        const property = "contract-parity";
        await db.doc("hotels/" + hotelId + "/managedProperties/" + property).set({hotelRemoteId: hotelId, isDeleted: false});
        const root = db.doc("hotels/" + hotelId + "/financeProperties/" + property);
        const vendorId = randomUUID(), successorVendor = randomUUID(), outside = randomUUID();
        for (const [id, name] of [[vendorId, "Existing landlord"], [successorVendor, "New landlord"]]) {
            await root.collection("vendors").doc(id).set({
                hotelRemoteId: hotelId, propertyKey: property, name, typeCodes: ["HE0501", "HE0201"], archived: false
            });
        }
        await db.doc("hotels/" + hotelId + "/financeProperties/p1/vendors/" + outside).set({
            hotelRemoteId: hotelId, propertyKey: "p1", name: "Other property", typeCodes: ["HE0501"], archived: false
        });
        const command = (action: string, fields: Record<string, unknown> = {}, op = randomUUID(), uid = "owner") =>
            invoke(action, fields, op, uid, property);
        const current = new Date(Date.now() + 330 * 60_000).toISOString().slice(0, 7);
        const next = new Date(current + "-01T00:00:00Z");
        next.setUTCMonth(next.getUTCMonth() + 1);
        const future = next.toISOString().slice(0, 7);
        const terms = {typeCode: "HE0501", effective: m, amount: 100_000, mode: "NONE", rate: 0, day: 5,
            propertyGst: "UNKNOWN", landlordStatus: "UNKNOWN", department: "Administration"};
        await expect(command("ADD_CONTRACT", {...terms, vendorId: outside})).rejects.toThrow();
        await expect(command("ADD_CONTRACT", {...terms, vendorId, typeCode: "HE0201"})).rejects.toThrow(/stock-tracked/);
        const {id: contract} = await command("ADD_CONTRACT", {...terms, name: "Frozen vendor name"});
        const charge = (await command("ISSUE_FIXED", {contractId: contract, period: m, revision: 1})).id;
        const before = (await root.collection("peopleCharges").doc(charge).get()).data();
        const link = {contractId: contract, vendorId, revision: 1, reason: "Original lease identifies this vendor"};
        await expect(command("LINK_CONTRACT_VENDOR", {...link, vendorId: outside})).rejects.toThrow();
        await expect(command("LINK_CONTRACT_VENDOR", link, randomUUID(), "staff")).rejects.toThrow();
        const request = randomUUID();
        expect(await command("LINK_CONTRACT_VENDOR", link, request)).toMatchObject({id: contract, vendorId});
        await command("LINK_CONTRACT_VENDOR", link, request);
        await expect(command("LINK_CONTRACT_VENDOR", {...link, vendorId: successorVendor, revision: 2})).rejects.toThrow();
        expect((await root.collection("peopleContracts").doc(contract).get()).data()).toMatchObject({
            vendorId, name: "Frozen vendor name", revision: 2
        });
        const changes = {...terms, contractId: contract, vendorId: successorVendor, revision: 2,
            reason: "Ownership transferred", amount: 150_000};
        await expect(command("EDIT_CONTRACT", {...changes, effective: current})).rejects.toThrow();
        const editRequest = randomUUID();
        expect(await command("EDIT_CONTRACT", {...changes, effective: future}, editRequest))
            .toMatchObject({id: editRequest, predecessorId: contract, lastMonth: current});
        await command("EDIT_CONTRACT", {...changes, effective: future}, editRequest);
        expect((await root.collection("peopleCharges").doc(charge).get()).data()).toEqual(before);
        expect((await root.collection("peopleContracts").doc(editRequest).get()).data()).toMatchObject({
            name: "New landlord", vendorId: successorVendor, predecessorId: contract
        });
        const unissued = (await command("ADD_CONTRACT", {...terms, vendorId, effective: future})).id;
        const result = await command("EDIT_CONTRACT", {...changes, contractId: unissued, vendorId, effective: future, revision: 1});
        expect(result.id).toBe(unissued);
        expect((await root.collection("peopleContracts").doc(unissued).get()).data()).toMatchObject({
            vendorId, revision: 2, terms: [{effective: future, amount: 150_000, day: 5}]
        });
    }, 45000);
    test("pure parity: calendar proration, credits not deductions, tax split, advance allocation",()=>{
        expect(salaryPreview("2024-02","2024-02-15","",2900000,4,3,0,0)).toMatchObject({covered:15,base:1500000,gross:1500000,credit:2,unresolved:1});
        expect(()=>salaryPreview("2024-02","2024-02-30","",2900000,4,3,0,0)).toThrow();
        expect(leaseSplit(10000000,"RCM",1800)).toEqual({base:10000000,tax:1800000,payee:10000000,government:1800000});
        expect(leaseSplit(10000000,"LANDLORD_GST",1800)).toMatchObject({payee:11800000,government:0});
        expect(advancePlan("2024-02",900,[{id:"a",date:"2024-01-01",amount:1000,available:1000},{id:"b",date:"2024-01-01",amount:1000,available:500},{id:"c",date:"2024-02-01",amount:1000,available:1000}])).toEqual([{id:"b",amount:500},{id:"c",amount:400}]);
    });
    test("property isolation, replay, partial salary payment and recurring RCM settlement",async()=>{
        const fields={name:"Employee",role:"Chef",department:"Kitchen",joined:date,monthly:1500000,rest:4,payDay:7};
        await expect(invoke("ADD_EMPLOYEE",fields,randomUUID(),"staff")).rejects.toThrow();
        await expect(invoke("LIST",{},randomUUID(),"outside")).rejects.toThrow();
        await expect(invoke("LIST",{},randomUUID(),"owner","__MAIN_PROPERTY__")).rejects.toThrow();
        const id=randomUUID(),created=await invoke("ADD_EMPLOYEE",fields,id);
        expect(await invoke("ADD_EMPLOYEE",fields,id)).toEqual(created);
        await expect(invoke("ADD_EMPLOYEE",{...fields,monthly:1},id)).rejects.toThrow();
        const advance={employeeId:id,date,amount:500000,method:"Cash",reference:""};
        await expect(invoke("ADVANCE",advance,randomUUID(),"owner","p2")).rejects.toThrow();
        await invoke("ADVANCE",advance);
        const salary={employeeId:id,period:m,revision:1,absence:5,extra:0,adjustment:0,reason:""};
        const charge=(await invoke("ISSUE_SALARY",salary)).id;
        await expect(invoke("ISSUE_SALARY",salary)).rejects.toThrow();
        const pay={chargeId:charge,party:"PAYEE",amount:400000,date,method:"Cash",reference:""};
        const payId=randomUUID();await invoke("PAY",pay,payId);await invoke("PAY",pay,payId);
        await expect(invoke("PAY",{...pay,amount:600001})).rejects.toThrow();
        await expect(invoke("PAY",{...pay,party:"GOVERNMENT"})).rejects.toThrow();
        await invoke("PAY",{...pay,amount:600000});
        const fixed=(await invoke("ADD_CONTRACT",{name:"Lease",department:"Administration",typeCode:"HE0501",effective:m,amount:10000000,mode:"RCM",rate:1800,day:31,propertyGst:"REGISTERED",landlordStatus:"UNREGISTERED"})).id;
        const fixedCharge=(await invoke("ISSUE_FIXED",{contractId:fixed,period:m,revision:1})).id;
        await expect(invoke("ISSUE_FIXED",{contractId:fixed,period:m,revision:1})).rejects.toThrow();
        const taxCharge="lease_tax_"+fixed+"_"+m;
        const fixedPay={chargeId:taxCharge,party:"GOVERNMENT",amount:1800000,date,method:"Bank transfer",reference:"Tax transfer"};
        await invoke("PAY",fixedPay);await expect(invoke("PAY",fixedPay)).rejects.toThrow();
        const list=await invoke("LIST",{},randomUUID(),"manager");
        expect(list.charges.find((c:any)=>c.id===charge)).toMatchObject({amount:1500000,paid:1500000,allocated:500000});
        expect(list.charges.find((c:any)=>c.id===fixedCharge)).toMatchObject({amount:10000000,paid:0,government:0,governmentPaid:0});
        expect(list.charges.find((c:any)=>c.id===taxCharge)).toMatchObject({kind:"LEASE_TAX",amount:0,government:1800000,governmentPaid:1800000});
        expect(list.advances[0].available).toBe(0);
        expect(list.foodByDate[date]).toBe(10000);
        expect((await invoke("LIST",{},randomUUID(),"owner","p2")).employees).toEqual([]);
        await invoke("CONTRACT_END",{contractId:fixed,revision:1,lastMonth:m});
        await expect(invoke("ISSUE_FIXED",{contractId:fixed,period:new Date(Date.now()+330*60000).toISOString().slice(0,7),revision:2})).rejects.toThrow();
    },30000);
    test("recurring issue catches up, clamps due dates and is replay safe",async()=>{
        const current=new Date(Date.now()+330*60000).toISOString().slice(0,7);
        const fields={name:"Electricity",department:"Administration",typeCode:"HE0501",effective:m,amount:100000,mode:"NONE",rate:0,day:31,propertyGst:"UNKNOWN",landlordStatus:"UNKNOWN"};
        const contract=(await invoke("ADD_CONTRACT",fields,randomUUID(),"owner","p2")).id;
        await expect(invoke("SYNC_RECURRING",{},randomUUID(),"staff","p2")).rejects.toThrow();
        const op=randomUUID();
        expect(await invoke("SYNC_RECURRING",{},op,"owner","p2")).toEqual({created:2,more:false});
        expect(await invoke("SYNC_RECURRING",{},op,"owner","p2")).toEqual({created:2,more:false});
        expect(await invoke("SYNC_RECURRING",{},randomUUID(),"owner","p2")).toEqual({created:0,more:false});
        const list=await invoke("LIST",{},randomUUID(),"owner","p2");
        expect(list.charges.filter((c:any)=>c.sourceId===contract).map((c:any)=>c.period).sort()).toEqual([m,current]);
        expect(list.charges.find((c:any)=>c.period===m).date).toBe(new Date(Date.parse(current+"-01")-86400000).toISOString().slice(0,10));
        expect((await invoke("LIST")).charges.some((c:any)=>c.sourceId===contract)).toBe(false);
    },30000);

    test("attendance: original elapsed-day bulk, audit correction and isolation",async()=>{
        const employee=(await invoke("ADD_EMPLOYEE",{name:"Attendance",role:"Chef",department:"Kitchen",joined:date,monthly:1500000,rest:4,payDay:7},randomUUID(),"owner","p2")).id;
        const f={employeeId:employee,period:m,date,previous:"",status:"A",reason:""};
        await expect(invoke("ATTENDANCE_DAY",f,randomUUID(),"staff","p2")).rejects.toThrow();
        await expect(invoke("ATTENDANCE_DAY",f)).rejects.toThrow();
        await invoke("ATTENDANCE_DAY",f,randomUUID(),"owner","p2");
        await expect(invoke("ATTENDANCE_DAY",{...f,status:"P"},randomUUID(),"owner","p2")).rejects.toThrow();
        await expect(invoke("ATTENDANCE_DAY",{...f,previous:"A",status:"P"},randomUUID(),"owner","p2")).rejects.toThrow();
        const result=await invoke("ATTENDANCE_BULK",{employeeId:employee,period:m},randomUUID(),"owner","p2");
        expect(result.after[date]).toBe("A");
        expect(Object.keys(result.after).length).toBe(new Date(Date.UTC(d.getUTCFullYear(),d.getUTCMonth()+1,0)).getUTCDate());
        await invoke("ATTENDANCE_DAY",{...f,previous:"A",status:"",reason:"Correction after review"},randomUUID(),"owner","p2");
        const list=await invoke("LIST",{},randomUUID(),"owner","p2");
        expect(list.attendance.find((a:any)=>a.sourceId===employee).days[date]).toBeUndefined();
        expect((await invoke("LIST")).attendance.some((a:any)=>a.sourceId===employee)).toBe(false);
    },30000);

    test("manager leave exceptions preserve full salary and clamp after attendance corrections",async()=>{
        const employee=(await invoke("ADD_EMPLOYEE",{name:"Extra leave",role:"Chef",department:"Kitchen",joined:date,monthly:1500000,rest:4,payDay:7},randomUUID(),"owner","p2")).id;
        const fields={employeeId:employee,period:m,previous:0,absent:6,credits:4,approvedExtra:2,reason:"Manager approved"};
        await expect(invoke("APPROVE_EXTRA_LEAVE",fields,randomUUID(),"owner","p2")).rejects.toThrow();
        await invoke("ATTENDANCE_BULK",{employeeId:employee,period:m},randomUUID(),"owner","p2");
        for(let n=1;n<=6;n++)await invoke("ATTENDANCE_DAY",{employeeId:employee,period:m,date:m+"-"+String(n).padStart(2,"0"),previous:"P",status:"A",reason:"Verified absence"},randomUUID(),"owner","p2");
        await expect(invoke("APPROVE_EXTRA_LEAVE",{...fields,approvedExtra:3},randomUUID(),"owner","p2")).rejects.toThrow();
        await expect(invoke("APPROVE_EXTRA_LEAVE",{...fields,reason:""},randomUUID(),"owner","p2")).rejects.toThrow();
        await invoke("APPROVE_EXTRA_LEAVE",fields,randomUUID(),"owner","p2");
        await expect(invoke("APPROVE_EXTRA_LEAVE",fields,randomUUID(),"owner","p2")).rejects.toThrow();
        const salary={employeeId:employee,period:m,revision:1,absence:6,extra:2,adjustment:0,reason:""};
        await expect(invoke("ISSUE_SALARY",salary,randomUUID(),"owner","p2")).rejects.toThrow();
        await invoke("ISSUE_SALARY",{...salary,reason:"Approved leave exception"},randomUUID(),"owner","p2");
        await invoke("ATTENDANCE_DAY",{employeeId:employee,period:m,date:m+"-06",previous:"A",status:"P",reason:"Verified correction"},randomUUID(),"owner","p2");
        const list=await invoke("LIST",{},randomUUID(),"owner","p2");
        expect(list.attendance.find((a:any)=>a.sourceId===employee).approvedExtraPaid).toBe(1);
        expect(list.charges.find((c:any)=>c.sourceId===employee&&c.kind==="SALARY").amount).toBe(1500000);
    },30000);

    test("approved bonuses retain cancellation history and cannot change issued payroll",async()=>{
        const employee=(await invoke("ADD_EMPLOYEE",{name:"Bonus",role:"Chef",department:"Kitchen",joined:date,monthly:1500000,rest:4,payDay:7},randomUUID(),"owner","p2")).id;
        const fields={employeeId:employee,date,title:"Performance bonus",amount:10000,reason:"Manager approved"};
        const b=(await invoke("ADD_BONUS",fields,randomUUID(),"owner","p2")).id;
        const b2=(await invoke("ADD_BONUS",fields,randomUUID(),"owner","p2")).id;
        await expect(invoke("VOID_BONUS",{bonusId:b,reason:"Manager revised approval"})).rejects.toThrow();
        await invoke("VOID_BONUS",{bonusId:b,reason:"Manager revised approval"},randomUUID(),"owner","p2");
        const salary={employeeId:employee,period:m,revision:1,absence:0,extra:0,adjustment:10000,reason:"Approved recorded bonuses"};
        await expect(invoke("ISSUE_SALARY",salary,randomUUID(),"owner","p2")).rejects.toThrow();
        const charge=(await invoke("ISSUE_SALARY",{...salary,bonusTotal:10000},randomUUID(),"owner","p2")).id;
        await expect(invoke("VOID_BONUS",{bonusId:b2,reason:"Attempt after issuance"},randomUUID(),"owner","p2")).rejects.toThrow();
        await expect(invoke("ADD_BONUS",fields,randomUUID(),"owner","p2")).rejects.toThrow();
        const list=await invoke("LIST",{},randomUUID(),"owner","p2");
        expect(list.charges.find((c:any)=>c.id===charge)).toMatchObject({amount:1510000,bonusTotal:10000});
        expect(list.bonuses.find((x:any)=>x.id===b)).toMatchObject({active:false,voidReason:"Manager revised approval"});
    },30000);

    test("scheduled salary: first activation cutoff, due date, approved bonus and advances",async()=>{
        const current=new Date(Date.now()+330*60000).toISOString().slice(0,7);
        const older=new Date(Date.parse(date)-86400000).toISOString().slice(0,7)+"-01";
        const e=(await invoke("ADD_EMPLOYEE",{name:"Scheduled",role:"Chef",department:"Kitchen",joined:older,monthly:1500000,rest:4,payDay:1},randomUUID(),"owner","p3")).id;
        await invoke("ADD_BONUS",{employeeId:e,date,title:"Performance",amount:10000,reason:"Approved bonus"},randomUUID(),"owner","p3");
        await invoke("ADVANCE",{employeeId:e,date,amount:50000,method:"Cash",reference:""},randomUUID(),"owner","p3");
        const op=randomUUID();
        const result=await invoke("SYNC_SALARY",{},op,"owner","p3");
        expect(result).toEqual({created:1,more:false,review:0});
        expect(await invoke("SYNC_SALARY",{},op,"owner","p3")).toEqual(result);
        expect(await invoke("SYNC_SALARY",{},randomUUID(),"owner","p3")).toEqual({created:0,more:false,review:0});
        const list=await invoke("LIST",{},randomUUID(),"owner","p3");
        expect(list.charges).toHaveLength(1);
        expect(list.charges[0]).toMatchObject({period:m,dueDate:current+"-01",amount:1510000,paid:50000,allocated:50000,bonusTotal:10000});
        expect(list.advances[0].available).toBe(0);
        expect(list.payments).toHaveLength(0);
    },30000);

    test("customized salary draft survives scheduler and historical leave does not substitute for attendance",async()=>{
        const p="p4",employeeId=(await invoke("ADD_EMPLOYEE",{name:"Draft employee",role:"Chef",department:"Kitchen",joined:date,monthly:1500000,rest:4,payDay:1},randomUUID(),"owner",p)).id;
        const salary={employeeId,period:m,revision:1,absence:6,extra:1,adjustment:20000,bonusTotal:0,reason:"Approved custom draft"};
        const saved=await invoke("SAVE_SALARY_DRAFT",salary,randomUUID(),"owner",p);
        expect(saved.revision).toBe(1);
        await expect(invoke("SAVE_SALARY_DRAFT",salary,randomUUID(),"owner",p)).rejects.toThrow();
        expect(await invoke("SYNC_SALARY",{},randomUUID(),"owner",p)).toEqual({created:0,more:false,review:1});
        const before=await invoke("LIST",{},randomUUID(),"owner",p);
        expect(before.charges).toHaveLength(0);
        expect(before.salaryDrafts[0]).toMatchObject({revision:1,calculation:{gross:1520000,absence:6,extra:1}});
        await expect(invoke("ISSUE_SALARY",{...salary,draftRevision:1,adjustment:30000},randomUUID(),"owner",p)).rejects.toThrow();
        await invoke("SAVE_LEAVE_MONTH",{employeeId,period:m,revision:1,absence:6,extra:1,reason:"Historical approved totals"},randomUUID(),"owner",p);
        const afterLeave=await invoke("LIST",{},randomUUID(),"owner",p);
        expect(afterLeave.attendance[0]).toMatchObject({days:{},manualLeave:{nonWorking:6,approvedExtra:1}});
        const last=new Date(Date.parse(new Date(Date.now()+330*60000).toISOString().slice(0,7)+"-01")-86400000).toISOString().slice(0,10);
        await expect(invoke("REVIEW_EXIT",{employeeId,revision:1,exit:last,noticeCompleted:true,reason:"Approved",expectedDays:0,expectedAmount:0},randomUUID(),"owner",p)).rejects.toThrow();
        await invoke("ISSUE_SALARY",{...salary,draftRevision:1},randomUUID(),"owner",p);
        const after=await invoke("LIST",{},randomUUID(),"owner",p);
        expect(after.salaryDrafts).toHaveLength(0);
        expect(after.charges[0]).toMatchObject({amount:1520000,paid:0});
    },30000);

    test("exit benefit needs complete attendance, matching review, and becomes immutable",async()=>{
        const employee=(await invoke("ADD_EMPLOYEE",{name:"Exit",role:"Chef",department:"Kitchen",joined:date,monthly:1500000,rest:4,payDay:7},randomUUID(),"owner","p3")).id;
        const last=new Date(Date.parse(new Date(Date.now()+330*60000).toISOString().slice(0,7)+"-01")-86400000).toISOString().slice(0,10);
        const due=Math.floor((1500000*4+Number(last.slice(-2))/2)/Number(last.slice(-2)));
        const fields={employeeId:employee,revision:1,exit:last,noticeCompleted:true,reason:"Approved exit",expectedDays:4,expectedAmount:due};
        await expect(invoke("REVIEW_EXIT",fields,randomUUID(),"owner","p3")).rejects.toThrow();
        await invoke("ATTENDANCE_BULK",{employeeId:employee,period:m},randomUUID(),"owner","p3");
        await expect(invoke("REVIEW_EXIT",{...fields,expectedAmount:due+1},randomUUID(),"owner","p3")).rejects.toThrow();
        const op=randomUUID();
        expect(await invoke("REVIEW_EXIT",fields,op,"owner","p3")).toMatchObject({companyDays:4,companyAmount:due});
        await expect(invoke("ATTENDANCE_DAY",{employeeId:employee,period:m,date,previous:"P",status:"A",reason:"Correction"},randomUUID(),"owner","p3")).rejects.toThrow();
        await expect(invoke("REVIEW_EXIT",fields,randomUUID(),"owner","p3")).rejects.toThrow();
        const list=await invoke("LIST",{},randomUUID(),"owner","p3");
        expect(list.charges.find((c:any)=>c.id==="exit_"+employee)).toMatchObject({amount:due,paid:0,kind:"EXIT_BENEFIT"});
        await invoke("ISSUE_SALARY",{employeeId:employee,period:m,revision:2,absence:0,extra:0,adjustment:0,reason:""},randomUUID(),"owner","p3");
    },30000);

    test("landlord GST is separate from base rent, and tax payment needs evidence",async()=>{
        const fixed=(await invoke("ADD_CONTRACT",{name:"Landlord GST",department:"Administration",typeCode:"HE0501",effective:m,amount:10000000,mode:"LANDLORD_GST",rate:1800,day:1,propertyGst:"REGISTERED",landlordStatus:"REGISTERED"},randomUUID(),"owner","p3")).id;
        const rent=(await invoke("ISSUE_FIXED",{contractId:fixed,period:m,revision:1},randomUUID(),"owner","p3")).id;
        const tax="lease_tax_"+fixed+"_"+m;
        const payment={chargeId:tax,party:"PAYEE",amount:900000,date,method:"Bank transfer",reference:""};
        await expect(invoke("PAY",payment,randomUUID(),"owner","p3")).rejects.toThrow();
        await invoke("PAY",{...payment,reference:"GST transfer"},randomUUID(),"owner","p3");
        const list=await invoke("LIST",{},randomUUID(),"owner","p3");
        expect(list.charges.find((c:any)=>c.id===rent)).toMatchObject({amount:10000000,paid:0,government:0,taxSeparate:true});
        expect(list.charges.find((c:any)=>c.id===tax)).toMatchObject({kind:"LEASE_TAX",amount:1800000,paid:900000,government:0,rentChargeId:rent});
    },30000);

    test("provisional lock is reviewed, enforced on dated transfers and reversible",async()=>{
        const list=await invoke("LIST",{},randomUUID(),"owner","p3");
        const charge=list.charges.find((c:any)=>c.kind==="LEASE_TAX"&&c.amount>c.paid);
        const before=await invoke("PERIOD_REVIEW",{period:m},randomUUID(),"owner","p3");
        const fields={period:m,locked:true,fingerprint:before.fingerprint,reason:"Reviewed recorded entries"};
        await expect(invoke("SET_PERIOD_LOCK",{...fields,fingerprint:"0".repeat(64)},randomUUID(),"owner","p3")).rejects.toThrow();
        await invoke("SET_PERIOD_LOCK",fields,randomUUID(),"owner","p3");
        const pay={chargeId:charge.id,party:"PAYEE",amount:1,date,method:"Cash",reference:"Tax evidence"};
        await expect(invoke("PAY",pay,randomUUID(),"owner","p3")).rejects.toThrow();
        const after=await invoke("PERIOD_REVIEW",{period:m},randomUUID(),"owner","p3");
        expect(after.locked).toBe(true);
        expect((await invoke("PERIOD_REVIEW",{period:m})).locked).toBe(false);
        await invoke("SET_PERIOD_LOCK",{...fields,locked:false,fingerprint:after.fingerprint},randomUUID(),"owner","p3");
        await invoke("PAY",pay,randomUUID(),"owner","p3");
    },30000);

    test("payee settlement allocates oldest bills as a single cash event",async()=>{
        const current=new Date(Date.now()+330*60000).toISOString().slice(0,7);
        const sourceId=(await invoke("ADD_CONTRACT",{name:"Payee grouping",department:"Administration",typeCode:"HE1001",effective:m,amount:100000,mode:"NONE",rate:0,day:1,propertyGst:"UNKNOWN",landlordStatus:"UNKNOWN"},randomUUID(),"owner","p3")).id;
        const b1=(await invoke("ISSUE_FIXED",{contractId:sourceId,period:m,revision:1},randomUUID(),"owner","p3")).id;
        const b2=(await invoke("ISSUE_FIXED",{contractId:sourceId,period:current,revision:1},randomUUID(),"owner","p3")).id;
        const fields={sourceId,date:current+"-01",amount:150000,method:"Cash",reference:"Combined payee",allocations:[{billId:b1,amountPaise:100000},{billId:b2,amountPaise:50000}]};
        await expect(invoke("PAY_PEOPLE",fields)).rejects.toThrow();
        await expect(invoke("PAY_PEOPLE",{...fields,allocations:fields.allocations.slice().reverse()},randomUUID(),"owner","p3")).rejects.toThrow();
        const op=randomUUID();
        const result=await invoke("PAY_PEOPLE",fields,op,"owner","p3");
        expect(await invoke("PAY_PEOPLE",fields,op,"owner","p3")).toEqual(result);
        const list=await invoke("LIST",{},randomUUID(),"owner","p3");
        expect(list.charges.find((c:any)=>c.id===b1).paid).toBe(100000);
        expect(list.charges.find((c:any)=>c.id===b2).paid).toBe(50000);
        const payments=list.payments.filter((p:any)=>p.groupId===op);
        expect(payments).toHaveLength(2);
        expect(payments.every((p:any)=>p.groupAmount===150000)).toBe(true);
        const reversal={sourceId,paymentId:op,reason:"Duplicate payment entered"};
        await expect(invoke("REVERSE_PEOPLE_PAYMENT",reversal)).rejects.toThrow();
        const correction=randomUUID();
        await invoke("REVERSE_PEOPLE_PAYMENT",reversal,correction,"owner","p3");
        await invoke("REVERSE_PEOPLE_PAYMENT",reversal,correction,"owner","p3");
        await expect(invoke("REVERSE_PEOPLE_PAYMENT",reversal,randomUUID(),"owner","p3")).rejects.toThrow();
        const revised=await invoke("LIST",{},randomUUID(),"owner","p3");
        expect(revised.charges.find((c:any)=>c.id===b1).paid).toBe(0);
        expect(revised.charges.find((c:any)=>c.id===b2).paid).toBe(0);
        expect(revised.payments.filter((p:any)=>p.groupId===op).every((p:any)=>p.reversedOn&&p.reversalReason===reversal.reason)).toBe(true);
    },30000);

    test("unallocated advance reversal retains history and never allocates to salary",async()=>{
        const employeeId=(await invoke("ADD_EMPLOYEE",{name:"Advance reversal",role:"Chef",department:"Kitchen",joined:date,monthly:1500000,rest:4,payDay:7},randomUUID(),"owner","p3")).id;
        const advanceId=randomUUID();
        await invoke("ADVANCE",{employeeId,date,amount:50000,method:"Cash",reference:"Entered twice"},advanceId,"owner","p3");
        await invoke("REVERSE_EMPLOYEE_ADVANCE",{employeeId,advanceId,reason:"Duplicate advance entry"},randomUUID(),"owner","p3");
        const salary=(await invoke("ISSUE_SALARY",{employeeId,period:m,revision:1,absence:0,extra:0,adjustment:0,reason:""},randomUUID(),"owner","p3")).id;
        const list=await invoke("LIST",{},randomUUID(),"owner","p3");
        expect(list.advances.find((a:any)=>a.id===advanceId).reversedOn).toBeTruthy();
        expect(list.charges.find((c:any)=>c.id===salary).allocated).toBe(0);
    },30000);

    test("advance recorded after issuance applies once to the eligible salary without new payment",async()=>{
        const e=(await invoke("ADD_EMPLOYEE",{name:"Late recorded advance",role:"Chef",department:"Kitchen",joined:date,monthly:1500000,rest:4,payDay:7},randomUUID(),"owner","p3")).id;
        const salary=(await invoke("ISSUE_SALARY",{employeeId:e,period:m,revision:1,absence:0,extra:0,adjustment:0,reason:""},randomUUID(),"owner","p3")).id;
        const fields={employeeId:e,date,amount:50000,method:"Cash",reference:"Advance evidence"};
        const op=randomUUID();await invoke("ADVANCE",fields,op,"owner","p3");await invoke("ADVANCE",fields,op,"owner","p3");
        const list=await invoke("LIST",{},randomUUID(),"owner","p3");
        expect(list.charges.find((c:any)=>c.id===salary)).toMatchObject({paid:50000,allocated:50000,allocations:[{id:op,amount:50000,allocatedOn:new Date(Date.now()+330*60000).toISOString().slice(0,10)}]});
        expect(list.advances.find((a:any)=>a.id===op).available).toBe(0);
        await expect(invoke("REVERSE_EMPLOYEE_ADVANCE",{employeeId:e,advanceId:op,reason:"Incorrect advance record"},randomUUID(),"owner","p3")).rejects.toThrow();
        expect(list.payments.filter((p:any)=>p.sourceId===e)).toHaveLength(0);
    },30000);

});
