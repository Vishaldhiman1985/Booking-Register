import { initializeApp, deleteApp } from "firebase-admin/app";
import { Timestamp, getFirestore } from "firebase-admin/firestore";
import { randomUUID } from "node:crypto";
import { afterAll, beforeAll, describe, expect, test } from "vitest";
import { executePmsFinance, receiveLines, stockRows, completeCounts } from "../src/pmsFinancePurchase";

const projectId="demo-booking-register";
const scope={hotelId:"finance-test",propertyKey:"p1"};
const vendorId="01234567-89ab-4cde-8f01-23456789abcd";
const q=(n:number)=>n*1_000_000;
const d=new Date(Date.now()+330*60_000);
d.setUTCDate(1);d.setUTCMonth(d.getUTCMonth()-1);
const m=d.toISOString().slice(0,7), date=m+"-01";
const current=new Date(Date.now()+330*60_000).toISOString().slice(0,7);
const app=initializeApp({projectId},"pms-purchase-tests");
const db=getFirestore(app);
const root=db.doc("hotels/finance-test/financeProperties/p1");
const entry=(itemId:string,quantity:number,unit="kg",department="Kitchen")=>({itemId,quantity:q(quantity),unit,department});
const invoke=(action:string,fields:Record<string,unknown>,operationId=randomUUID(),uid="owner",target=scope)=>
    executePmsFinance(db,uid,{...target,action,operationId,...fields}) as Promise<any>;
const preview=(month=m)=>executePmsFinance(db,"owner",{...scope,action:"PREVIEW",month}) as Promise<any>;

describe("native property purchasing and stock",()=>{
    beforeAll(async()=>{
        if(process.env.GCLOUD_PROJECT!==projectId||!process.env.FIRESTORE_EMULATOR_HOST)throw Error("Emulator only");
        await db.doc("hotelAccounts/finance-test").set({status:"ACTIVE",accessUntil:Timestamp.fromMillis(Date.now()+86400000)});
        for(const [uid,role] of [["owner","OWNER"],["manager","MANAGER"],["staff","STAFF"]])
            await db.doc("hotelAccounts/finance-test/members/"+uid).set({active:true,role});
        await db.doc("hotels/finance-test").set({hotelRemoteId:"finance-test"});
        await db.doc("hotels/finance-test/managedProperties/p1").set({hotelRemoteId:"finance-test",isDeleted:false});
        await db.doc("hotels/finance-test/managedProperties/p2").set({hotelRemoteId:"finance-test",isDeleted:false});
        await root.collection("vendors").doc(vendorId).set({hotelRemoteId:"finance-test",propertyKey:"p1",name:"Supplier",typeCodes:["HE0201","HE0403"],archived:false});
    });
    afterAll(async()=>{await deleteApp(app)});
    test("a saved order draft resumes with the same serial and posts nothing before placement", async () => {
        const target = {...scope, propertyKey: "draft-purchasing"};
        const root = db.doc("hotels/" + scope.hotelId + "/financeProperties/" + target.propertyKey);
        await db.doc("hotels/" + scope.hotelId + "/managedProperties/" + target.propertyKey).set({
            hotelRemoteId: scope.hotelId, isDeleted: false
        });
        await root.collection("vendors").doc(vendorId).set({
            hotelRemoteId: scope.hotelId, propertyKey: target.propertyKey, name: "Supplier",
            typeCodes: ["HE0201"], archived: false
        });
        const call = (action: string, fields: Record<string, unknown>, op = randomUUID(), uid = "owner") =>
            invoke(action, fields, op, uid, target);
        const initial = {vendorId, typeCode: "HE0201", department: "Kitchen", date, lines: [entry("rice", 1)]};
        const draftId = randomUUID();
        await expect(call("SAVE_ORDER_DRAFT", initial, randomUUID(), "staff")).rejects.toThrow();
        const first = await call("SAVE_ORDER_DRAFT", initial, draftId);
        expect(await call("SAVE_ORDER_DRAFT", initial, draftId)).toEqual(first);
        expect(first).toMatchObject({id: draftId, serial: 1, status: "DRAFT", revision: 1});
        await expect(call("RECEIVE", {orderId: draftId, revision: 1, date, lines: [{itemId: "rice", received: q(1)}]})).rejects.toThrow();
        expect((await root.collection("stockReceipts").get()).empty).toBe(true);
        expect((await root.collection("bills").get()).empty).toBe(true);
        const edited = {...initial, draftId, revision: 1, lines: [entry("rice", 2)]};
        await call("SAVE_ORDER_DRAFT", edited);
        await expect(call("PLACE", edited)).rejects.toThrow();
        const placement = randomUUID();
        expect(await call("PLACE", {...edited, revision: 2}, placement))
            .toMatchObject({id: draftId, serial: 1, status: "PENDING_DELIVERY", revision: 3});
        await call("PLACE", {...edited, revision: 2}, placement);
        await expect(call("SAVE_ORDER_DRAFT", {...edited, revision: 3})).rejects.toThrow();
        expect((await root.collection("orders").doc(draftId).get()).get("lines")[0].quantity).toBe(q(2));
        expect((await root.collection("stockReceipts").get()).empty).toBe(true);
        expect((await root.collection("bills").get()).empty).toBe(true);
    }, 45000);
    test("manual opening settled amounts do not fabricate cash and remain after a payment reversal", async () => {
        const target = {...scope, propertyKey: "expense-opening"};
        const ref = db.doc("hotels/" + scope.hotelId + "/financeProperties/" + target.propertyKey);
        await db.doc("hotels/" + scope.hotelId + "/managedProperties/" + target.propertyKey).set({
            hotelRemoteId: scope.hotelId, isDeleted: false
        });
        await ref.collection("vendors").doc(vendorId).set({
            hotelRemoteId: scope.hotelId, propertyKey: target.propertyKey, name: "Supplier",
            typeCodes: ["HE1003"], archived: false
        });
        const call = (action: string, fields: Record<string, unknown>, op = randomUUID()) =>
            invoke(action, fields, op, "owner", target);
        const initial = {bill: {vendorId, vendorName: "Supplier", amount: 90_000, paid: 40_000,
            date, typeCode: "HE1003", categoryCode: "HC10", department: "Administration",
            gst: true, notes: "Original settled amount captured", stockPending: false}};
        const id = randomUUID();
        await call("CREATE_MANUAL_EXPENSE", initial, id);
        await call("CREATE_MANUAL_EXPENSE", initial, id);
        const bill = ref.collection("bills").doc(id);
        const payments = ref.collection("payments");
        expect((await bill.get()).data()).toMatchObject({paidPaise: 40_000, openingPaidPaise: 40_000, lastPaymentId: ""});
        expect((await payments.get()).size).toBe(0);
        const edit = {billId: id, revision: 1, amount: 90_000, openingPaid: 30_000, date,
            gst: true, notes: "Corrected opening amount", reason: "Verified original bill"};
        await call("EDIT_MANUAL_BILL", edit);
        expect((await payments.get()).size).toBe(0);
        const pay = {billId: id, amount: 10_000, date, method: "UPI", reference: "Actual settlement"};
        const paymentId = randomUUID();
        await call("PAY_EXPENSE_BILL", pay, paymentId);
        await call("PAY_EXPENSE_BILL", pay, paymentId);
        await expect(call("PAY_EXPENSE_BILL", pay)).rejects.toThrow(/Reference/);
        expect((await payments.get()).size).toBe(1);
        expect((await bill.get()).data()).toMatchObject({paidPaise: 40_000, openingPaidPaise: 30_000});
        await expect(call("EDIT_MANUAL_BILL", {...edit, revision: 3})).rejects.toThrow(/recorded payments/);
        await call("REVERSE_VENDOR_PAYMENT", {vendorId, paymentId, isAdvance: false, reason: "Correct recorded payment"});
        expect((await bill.get()).data()).toMatchObject({paidPaise: 30_000, openingPaidPaise: 30_000, lastPaymentId: ""});
        expect((await payments.get()).size).toBe(1);
    }, 45000);
    test("links a delivered order once without duplicating its payable or physical receipt", async () => {
        const target = {...scope, propertyKey: "link-property"};
        const other = db.doc("hotels/finance-test/financeProperties/" + target.propertyKey);
        const storedScope = {hotelRemoteId: scope.hotelId, propertyKey: target.propertyKey};
        await db.doc("hotels/finance-test/managedProperties/" + target.propertyKey).set({
            hotelRemoteId: scope.hotelId, isDeleted: false
        });
        await other.collection("vendors").doc(vendorId).set({
            ...storedScope, name: "Supplier", typeCodes: ["HE0201"], archived: false
        });
        const call = (action: string, fields: Record<string, unknown>, op = randomUUID(), uid = "owner") =>
            invoke(action, fields, op, uid, target);
        const {id: orderId} = await call("PLACE", {
            vendorId, typeCode: "HE0201", department: "Kitchen", date, lines: [entry("rice", 1)]
        });
        await call("RECEIVE", {
            orderId, revision: 1, date, lines: [{itemId: "rice", received: q(1), unavailable: false}],
            invoice: {date, amount: 96000, gst: true, note: "Matching invoice", verified: true}
        });
        const draft = {
            vendorId, vendorName: "Supplier", categoryCode: "HC02", typeCode: "HE0201", department: "Kitchen",
            amount: 96000, paid: 3000, date, gst: true, notes: "", method: "Cash", reference: "Deposit on manual bill"
        };
        const {id: wrong} = await call("CREATE_STOCK_BILL", {bill: {...draft, amount: 99000, reference: "Unrelated deposit"}});
        const {id: manual} = await call("CREATE_STOCK_BILL", {bill: draft});
        const fields = {billId: manual, billRevision: 1, orderId, orderRevision: 2};
        await expect(invoke("LINK_DELIVERED_ORDER", fields)).rejects.toThrow();
        await expect(call("LINK_DELIVERED_ORDER", fields, randomUUID(), "staff")).rejects.toThrow();
        await expect(call("LINK_DELIVERED_ORDER", {...fields, billId: wrong})).rejects.toThrow();
        await expect(call("LINK_DELIVERED_ORDER", {...fields, billRevision: 2})).rejects.toThrow();
        const payable = other.collection("bills").doc(orderId);
        const paidEvent = other.collection("payments").doc(randomUUID());
        await paidEvent.set({...storedScope, billId: orderId, amountPaise: 1000, vendorId});
        await expect(call("LINK_DELIVERED_ORDER", fields)).rejects.toThrow(/reconciliation/);
        await paidEvent.delete(); // Remove only this test fixture in the demo emulator.

        const request = randomUUID();
        const result = await call("LINK_DELIVERED_ORDER", fields, request);
        expect(await call("LINK_DELIVERED_ORDER", fields, request)).toEqual(result);
        await expect(call("LINK_DELIVERED_ORDER", fields)).rejects.toThrow();
        await expect(call("DIRECT_STOCK", {billId: manual, date, lines: [entry("rice", 1)]})).rejects.toThrow();
        expect((await other.collection("stockReceipts").get()).size).toBe(1);
        const generated = await payable.get();
        expect(generated.get("discarded")).toBe(true);
        expect(generated.get("replacedByManualBillId")).toBe(manual);
        const kept = await other.collection("bills").doc(manual).get();
        expect(kept.get("stockPending")).toBe(false);
        expect(kept.get("paidPaise")).toBe(3000);
        expect((await other.collection("payments").get()).size).toBe(2);
        expect((await other.collection("orders").doc(orderId).get()).get("linkedManualBillId")).toBe(manual);
    }, 45000);
    test("expense visibility stays property scoped and never changes the master",async()=>{
        const fields={category:"HC02",visible:false,types:{"HE0201":false},revision:0};
        await expect(invoke("VISIBILITY_SAVE",fields,randomUUID(),"staff")).rejects.toThrow();
        await expect(invoke("VISIBILITY_SAVE",{...fields,types:{"HE0403":true}})).rejects.toThrow();
        await invoke("VISIBILITY_SAVE",fields);
        const data=await executePmsFinance(db,"owner",{...scope,action:"VISIBILITY_LIST"}) as any;
        expect(data.entries[0].visible).toBe(false);
        expect(data.entries[0].types["HE0201"]).toBe(false);
        const other=await executePmsFinance(db,"owner",{...scope,propertyKey:"p2",action:"VISIBILITY_LIST"}) as any;
        expect(other.entries).toHaveLength(0);
        await expect(invoke("VISIBILITY_SAVE",fields)).rejects.toThrow();
    },30000);
    test("catalog defaults are shared across properties and protected by revision",async()=>{
        const change={kind:"DEPARTMENT",key:"HE0201",value:"Kitchen",revision:0,reason:"Shared default for food"};
        const op=randomUUID();
        await expect(invoke("CATALOG_DEFAULT_SAVE",change,randomUUID(),"staff")).rejects.toThrow();
        expect((await invoke("CATALOG_DEFAULT_SAVE",change,op)).revision).toBe(1);
        expect((await invoke("CATALOG_DEFAULT_SAVE",change,op)).revision).toBe(1);
        await expect(invoke("CATALOG_DEFAULT_SAVE",change)).rejects.toThrow();
        await expect(invoke("CATALOG_DEFAULT_SAVE",{...change,revision:1,value:"Invalid"})).rejects.toThrow();
        const target={...scope,propertyKey:"p2"};
        const values=await executePmsFinance(db,"owner",{...target,action:"CATALOG_DEFAULTS"}) as any;
        expect(values.entries.find((x:any)=>x.id==="DEPARTMENT_HE0201").value).toBe("Kitchen");
        const unit={kind:"PURCHASE_UNIT",key:"rice",value:"bag",revision:0,reason:"Purchase rice by bag"};
        await invoke("CATALOG_DEFAULT_SAVE",unit,randomUUID(),"owner",target);
        const other=await executePmsFinance(db,"owner",{...scope,action:"CATALOG_DEFAULTS"}) as any;
        expect(other.entries.find((x:any)=>x.id==="PURCHASE_UNIT_rice").value).toBe("bag");
        await expect(invoke("CATALOG_DEFAULT_SAVE",{...unit,revision:1,value:"service"})).rejects.toThrow();
    },30000);
    test("accounting rule proposals are pending, versioned, scoped, and never applied",async()=>{
        const fields={typeCode:"HE1003",ruleKind:"LEDGER_MAPPING",previousMappingHint:"Other expenses",proposedValue:"Communication charges",proposedGroup:"Other expenses",effectiveFrom:"2027-04-01",sourceReference:"CA paper WP-27",reason:"Reviewed proposed change",status:"PENDING_CA_REVIEW"};
        const op=randomUUID();
        await expect(invoke("RULE_SUBMIT",fields,randomUUID(),"staff")).rejects.toThrow();
        await expect(invoke("RULE_SUBMIT",{...fields,status:"APPROVED"})).rejects.toThrow();
        await expect(invoke("RULE_SUBMIT",{...fields,effectiveFrom:"2027-02-30"})).rejects.toThrow();
        await expect(invoke("RULE_SUBMIT",{...fields,reason:"short"})).rejects.toThrow();
        expect((await invoke("RULE_SUBMIT",fields,op)).revisionNumber).toBe(1);
        expect((await invoke("RULE_SUBMIT",fields,op)).revisionNumber).toBe(1);
        expect((await invoke("RULE_SUBMIT",fields)).revisionNumber).toBe(2);
        const result=await executePmsFinance(db,"owner",{...scope,action:"RULE_LIST"}) as any;
        expect(result.proposals).toHaveLength(2);
        expect(result.proposals.every((p:any)=>p.status==="PENDING_CA_REVIEW")).toBe(true);
        const other=await executePmsFinance(db,"owner",{...scope,propertyKey:"p2",action:"RULE_LIST"}) as any;
        expect(other.proposals).toHaveLength(0);
    },30000);
    test("tax evidence is property-scoped, auditable and separate from cash postings",async()=>{
        const fields={kind:"OUTPUT_GST",date,documentRef:"TAX-123",party:"Guest",propertyLabel:"Test Hotel",amountPaise:10000,gstin:"",section:"",note:"Declared evidence"};
        const before=(await root.collection("payments").get()).size;
        await expect(invoke("TAX_ADD",fields,randomUUID(),"staff")).rejects.toThrow();
        const created=await invoke("TAX_ADD",fields);
        await expect(invoke("TAX_ADD",fields)).rejects.toThrow();
        const {id}=created;
        const credit=await invoke("TAX_ADD",{...fields,kind:"INPUT_GST"});
        const settlement={entryId:id,amountPaise:4000,date,method:"Bank",reference:"Challan 123"};
        await expect(invoke("TAX_SETTLE",{...settlement,entryId:credit.id})).rejects.toThrow();
        await expect(invoke("TAX_SETTLE",{...settlement,amountPaise:10001})).rejects.toThrow();
        const payment=await invoke("TAX_SETTLE",settlement);
        await expect(invoke("TAX_SETTLE",settlement)).rejects.toThrow();
        await expect(invoke("TAX_CANCEL",{entryId:id,reason:"Document was wrong"})).rejects.toThrow();
        const list=await executePmsFinance(db,"owner",{...scope,action:"TAX_LIST",month:m}) as any;
        expect(list.entries.find((e:any)=>e.id===id).settledPaise).toBe(4000);
        const other=await executePmsFinance(db,"owner",{...scope,propertyKey:"p2",action:"TAX_LIST",month:m}) as any;
        expect(other.entries).toHaveLength(0);
        await invoke("TAX_VOID",{entryId:id,settlementId:payment.id,reason:"Incorrect payment reference"});
        await invoke("TAX_CANCEL",{entryId:id,reason:"Document was wrong"});
        const history=await executePmsFinance(db,"owner",{...scope,action:"TAX_HISTORY",entryId:id}) as any;
        expect(history.settlements[0].voided).toBe(true);
        expect(history.history.map((x:any)=>x.action)).toEqual(expect.arrayContaining(["EVIDENCE_ADDED","SETTLEMENT_RECORDED","SETTLEMENT_VOIDED","EVIDENCE_CANCELLED"]));
        expect((await root.collection("payments").get()).size).toBe(before);
        await expect(invoke("TAX_ADD",{...fields,kind:"TDS_WITHHELD"})).rejects.toThrow();
    },30000);
    test("audit review receipt is provisional, property scoped and rejects stale source tokens",async()=>{
        const audit=await executePmsFinance(db,"owner",{...scope,action:"AUDIT_REVIEW_LIST",month:m}) as any;
        const receipt={month:m,token:audit.token,fingerprint:"a".repeat(64),reviewer:"Manager",note:"Reviewed source exceptions",blockers:1,reviews:3};
        await expect(invoke("AUDIT_RECORD",receipt,randomUUID(),"staff")).rejects.toThrow();
        const op=randomUUID();
        await invoke("AUDIT_RECORD",receipt,op);
        await invoke("AUDIT_RECORD",receipt,op);
        const recorded=await executePmsFinance(db,"owner",{...scope,action:"AUDIT_REVIEW_LIST",month:m}) as any;
        expect(recorded.token).toBe(audit.token);
        expect(recorded.reviews).toHaveLength(1);
        expect(recorded.locked).toBe(false);
        const other=await executePmsFinance(db,"owner",{...scope,propertyKey:"p2",action:"AUDIT_REVIEW_LIST",month:m}) as any;
        expect(other.reviews).toHaveLength(0);
        await invoke("TAX_ADD",{kind:"INPUT_GST",date,documentRef:"AUDIT-CHANGED",party:"Vendor",propertyLabel:"Test property",amountPaise:100,gstin:"",section:"",note:""});
        await expect(invoke("AUDIT_RECORD",receipt)).rejects.toThrow();
    },30000);
    test("quantity policy rejects over-receipt and separates departments and packaging",()=>{
        const base={itemId:"rice",name:"Rice",unit:"kg",department:"Kitchen",quantity:q(10),received:0,unavailable:0};
        expect(()=>receiveLines([base],[{itemId:"rice",received:q(11),unavailable:false}],true)).toThrow();
        expect(()=>receiveLines([base],[{itemId:"rice",received:0,unavailable:true}],true)).toThrow();
        const rows=stockRows([{...base,quantity:q(1)}],[{...base,unit:"gram",quantity:q(500)},{...base,department:"Housekeeping",quantity:q(2)},{...base,unit:"packet",quantity:q(1)}]);
        expect(rows).toHaveLength(3);
        const rice=rows.find(r=>r.department==="Kitchen"&&r.unit==="kg")!;
        expect(rice.opening+rice.received).toBe(q(1.5));
        expect(()=>completeCounts(rows,[],true)).toThrow();
        expect(()=>completeCounts(rows,[{key:rice.key,quantity:q(2)}],false)).toThrow();
    });
    test("orders, short delivery, invoice, manual receipt, draft and month close reconcile exactly",async()=>{
        const place={vendorId,typeCode:"HE0201",department:"Kitchen",date,lines:[entry("rice",10),entry("ginger",1)]};
        await expect(invoke("PLACE",place,randomUUID(),"staff")).rejects.toThrow();
        await expect(invoke("PLACE",place,randomUUID(),"outsider")).rejects.toThrow();
        await expect(invoke("PLACE",place,randomUUID(),"owner",{...scope,propertyKey:"p2"})).rejects.toThrow();
        await expect(invoke("PLACE",place,randomUUID(),"owner",{...scope,propertyKey:"__MAIN_PROPERTY__"})).rejects.toThrow();
        await expect(invoke("PLACE",{...place,lines:[entry("toothbrush",1)]})).rejects.toThrow();
        const o=randomUUID();
        const placed=await invoke("PLACE",place,o);
        expect(placed.serial).toBe(1);
        expect(await invoke("PLACE",place,o)).toEqual(placed);
        await expect(invoke("PLACE",{...place,lines:[entry("rice",99)]},o)).rejects.toThrow();
        const more=await Promise.all([invoke("PLACE",place),invoke("PLACE",place)]);
        expect(new Set(more.map(x=>x.serial))).toEqual(new Set([2,3]));
        const receive={orderId:o,revision:1,date,invoice:{date,amount:90000,gst:false,note:"Provisional"},lines:[{itemId:"rice",received:q(7),unavailable:false},{itemId:"ginger",received:0,unavailable:false}]};
        const receiptId=randomUUID();
        expect((await invoke("RECEIVE",receive,receiptId)).status).toBe("SHORT_DELIVERY");
        expect((await invoke("RECEIVE",receive,receiptId)).status).toBe("SHORT_DELIVERY");
        await expect(invoke("RECEIVE",receive)).rejects.toThrow();
        expect((await root.collection("bills").doc(o).get()).exists).toBe(false);
        const shortHistory=await executePmsFinance(db,"owner",{...scope,action:"ORDER_HISTORY",orderId:o}) as any;
        expect(shortHistory.updates).toHaveLength(1);
        expect(shortHistory.updates[0].invoice.amount).toBe(90000);
        await expect(invoke("INVOICE",{orderId:o,revision:2,invoice:{date,amount:100000,gst:true,note:""}})).rejects.toThrow();
        expect((await invoke("RECEIVE",{orderId:o,revision:2,date,lines:[{itemId:"rice",received:q(2),unavailable:true},{itemId:"ginger",received:q(1),unavailable:false}]})).status).toBe("PENDING_INVOICE");
        expect((await root.collection("bills").get()).size).toBe(0);
        const invoice={orderId:o,revision:3,invoice:{date,amount:105050,gst:true,note:"INV-1",verified:true}};
        await expect(invoke("INVOICE",{...invoice,invoice:{...invoice.invoice,verified:false}})).rejects.toThrow();
        const invoiceId=randomUUID();
        expect((await invoke("INVOICE",invoice,invoiceId)).status).toBe("DELIVERED");
        await invoke("INVOICE",invoice,invoiceId);
        const bill=await root.collection("bills").doc(o).get();
        expect(bill.get("amountPaise")).toBe(105050);expect(bill.get("paidPaise")).toBe(0);expect(bill.get("stockPending")).toBe(false);
        expect(bill.get("notes")).toContain("PO-0001");
        expect((await root.collection("stockReceipts").get()).size).toBe(2);
        const manual=randomUUID(),manualFields={bill:{vendorId,vendorName:"Supplier",categoryCode:"HC02",typeCode:"HE0201",department:"Kitchen",amount:65000,paid:25000,date,gst:false,notes:"",method:"Cash",reference:""}};
        await invoke("CREATE_STOCK_BILL",manualFields,manual);
        expect((await root.collection("payments").doc(manual).get()).get("amountPaise")).toBe(25000);
        await expect(invoke("INITIAL",{month:current,lines:[]})).rejects.toThrow();
        await invoke("INITIAL",{month:m,lines:[entry("rice",2)]});
        let p=await preview();
        expect(p.canAmendOpening).toBe(true);
        await expect(invoke("AMEND_OPENING",{month:m,revision:p.revision,lines:[],reason:"bad"})).rejects.toThrow();
        await invoke("AMEND_OPENING",{month:m,revision:p.revision,lines:[entry("rice",2)],reason:"Confirmed opening recount"});
        p=await preview();
        expect(p.pending).toBe(1);
        expect(p.rows.find((r:any)=>r.itemId==="rice").received).toBe(q(9));
        const savedRows = p.rows;
        const ownerFields = {month: m, itemId: "rice", owner: "Housekeeping", expectedOwner: ""};
        const ownershipRequest = randomUUID();
        const ownership = await invoke("SET_STOCK_OWNER", ownerFields, ownershipRequest);
        expect(await invoke("SET_STOCK_OWNER", ownerFields, ownershipRequest)).toEqual(ownership);
        await expect(invoke("SET_STOCK_OWNER", {...ownerFields, owner: "Bar"})).rejects.toThrow();
        await expect(invoke("SET_STOCK_OWNER", {...ownerFields, itemId: "unknown"})).rejects.toThrow();
        p = await preview();
        expect(p.ownerOverrides).toEqual({rice: "Housekeeping"});
        expect(p.rows).toEqual(savedRows);
        const counts=p.rows.map((r:any)=>({key:r.key,quantity:0}));
        await expect(invoke("CLOSE",{month:m,revision:p.revision,draftRevision:p.draftRevision,counts})).rejects.toThrow();
        await invoke("SAVE_DRAFT",{month:m,revision:p.revision,draftRevision:p.draftRevision,counts:counts.slice(0,1)});
        await expect(invoke("SAVE_DRAFT",{month:m,revision:p.revision,draftRevision:p.draftRevision,counts})).rejects.toThrow();
        const direct=randomUUID();
        await invoke("DIRECT_STOCK",{billId:manual,date,lines:[entry("rice",1)]},direct);
        await invoke("DIRECT_STOCK",{billId:manual,date,lines:[entry("rice",1)]},direct);
        await expect(invoke("DIRECT_STOCK",{billId:manual,date,lines:[entry("rice",1)]})).rejects.toThrow();
        p=await preview();expect(p.pending).toBe(0);
        expect(p.rows.every((r:any)=>r.closing===null)).toBe(true);
        const rice=p.rows.find((r:any)=>r.itemId==="rice");
        expect(rice.opening+rice.received).toBe(q(12));
        await expect(invoke("CLOSE",{month:m,revision:p.revision,draftRevision:p.draftRevision,counts:[]})).rejects.toThrow();
        const closeFields={month:m,revision:p.revision,draftRevision:p.draftRevision,counts:p.rows.map((r:any)=>({key:r.key,quantity:r.itemId==="rice"?q(3):0}))};
        await expect(invoke("CLOSE",{...closeFields, manager:" "})).rejects.toThrow();
        await invoke("CLOSE",{...closeFields, manager:"Test stock manager"});
        expect(await preview()).toMatchObject({closed:true,approvedByName:"Test stock manager"});
        await expect(invoke("SET_STOCK_OWNER", {...ownerFields, expectedOwner: "Housekeeping", owner: "Bar"})).rejects.toThrow();
        const next=await preview(current);expect(next.openingReady).toBe(true);
        expect(next.rows.find((r:any)=>r.itemId==="rice").opening).toBe(q(3));
        const valued=await executePmsFinance(db,"owner",{...scope,action:"VALUATION",month:m}) as any;
        expect(valued.blocked).toBe(false);
        const evidence={openingUnitPaise:1000,receivedUnitPaise:2000,openingReference:"Opening sheet",receivedReference:"Invoice 246"};
        const costFields={month:m,fingerprint:valued.fingerprint,itemId:"rice",evidence,reason:"Verified cost evidence"};
        await expect(invoke("SAVE_COST",{...costFields,evidence:{...evidence,receivedReference:"x"}})).rejects.toThrow();
        await invoke("SAVE_COST",costFields);
        const priced=await executePmsFinance(db,"owner",{...scope,action:"VALUATION",month:m}) as any;
        expect(priced.items.find((r:any)=>r.itemId==="rice").evidence.receivedUnitPaise).toBe(2000);
        const split={month:m,sourceKey:"stock:rice",amountPaise:16500,roomsBps:0,kitchenBps:10000,servicesBps:0,reason:"Kitchen stock allocation"};
        await expect(invoke("BRIDGE_SAVE",split)).rejects.toThrow();
        for(const item of priced.items.filter((r:any)=>r.itemId!=="rice")){
            await invoke("SAVE_COST",{...costFields,itemId:item.itemId,evidence});
        }
        await expect(invoke("BRIDGE_SAVE",{...split,amountPaise:16501})).rejects.toThrow();
        await expect(invoke("BRIDGE_SAVE",{...split,kitchenBps:9999})).rejects.toThrow();
        await invoke("BRIDGE_SAVE",split);
        const bridge=await executePmsFinance(db,"owner",{...scope,action:"BRIDGE_LIST",month:m}) as any;
        expect(bridge.assignments).toEqual([expect.objectContaining({sourceKey:"stock:rice",amountPaise:16500,kitchenBps:10000})]);

        const approved=await preview();expect(approved.canAmendClosing).toBe(true);
        const corrected={month:m,revision:approved.revision,reason:"Verified physical recount",manager:"Manager",counts:approved.rows.map((r:any)=>({key:r.key,quantity:r.itemId==="rice"?q(4):0}))};
        const amendment=await invoke("AMEND_CLOSING",corrected);
        expect(amendment.before.find((r:any)=>r.itemId==="rice").closing).toBe(q(3));
        expect((await preview(current)).rows.find((r:any)=>r.itemId==="rice").opening).toBe(q(4));
        const revised=await executePmsFinance(db,"owner",{...scope,action:"VALUATION",month:m}) as any;
        expect(revised.fingerprint).not.toBe(priced.fingerprint);
        expect(revised.items.find((r:any)=>r.itemId==="rice").evidence.fingerprint).toBe(priced.fingerprint);
        await expect(invoke("SAVE_COST",costFields)).rejects.toThrow();
        await expect(invoke("BRIDGE_SAVE",split)).rejects.toThrow();
        await expect(invoke("AMEND_CLOSING",corrected)).rejects.toThrow();
        await expect(invoke("AMEND_OPENING",{month:m,revision:approved.revision,lines:[],reason:"Not allowed"})).rejects.toThrow();
        await expect(invoke("CREATE_STOCK_BILL",manualFields)).rejects.toThrow();
        await expect(invoke("RECEIVE",{orderId:more[0].id,revision:1,date,lines:[{itemId:"rice",received:q(1),unavailable:false}]})).rejects.toThrow();
        expect((await root.collection("bills").get()).size).toBe(2);
        expect((await root.collection("stockReceipts").get()).size).toBe(3);
    },30000);
    test("one vendor payment settles oldest invoices atomically and is idempotent",async()=>{
        const target={...scope,propertyKey:"p2"}, r=db.doc("hotels/finance-test/financeProperties/p2");
        await r.collection("vendors").doc(vendorId).set({hotelRemoteId:scope.hotelId,propertyKey:"p2",name:"Supplier",archived:false});
        const first=randomUUID(),second=randomUUID();
        const create=(id:string,day:string,amount:number)=>r.collection("bills").doc(id).set({
            hotelRemoteId:scope.hotelId,propertyKey:"p2",vendorId,vendorName:"Supplier",date:Timestamp.fromDate(new Date(day+"T00:00:00Z")),
            amountPaise:amount,paidPaise:0,revision:1
        });
        await create(first,date,10000);await create(second,m+"-02",20000);
        const fields={vendorId,date:m+"-02",amount:15000,method:"UPI",reference:"test",
            allocations:[{billId:first,amountPaise:10000},{billId:second,amountPaise:5000}]};
        await expect(invoke("PAY_VENDOR",fields,randomUUID(),"staff",target)).rejects.toThrow();
        await expect(invoke("PAY_VENDOR",{...fields,allocations:fields.allocations.slice().reverse()},randomUUID(),"owner",target)).rejects.toThrow();
        await expect(invoke("PAY_VENDOR",{...fields,date},randomUUID(),"owner",target)).rejects.toThrow();
        expect((await r.collection("payments").get()).size).toBe(0);
        const op=randomUUID();
        const result=await invoke("PAY_VENDOR",fields,op,"owner",target);
        expect(await invoke("PAY_VENDOR",fields,op,"owner",target)).toEqual(result);
        await expect(invoke("PAY_VENDOR",fields,randomUUID(),"owner",target)).rejects.toThrow();
        const docs=(await r.collection("payments").get()).docs;
        expect(docs).toHaveLength(2);
        expect(docs.every(d=>d.get("groupId")===op&&d.get("groupAmount")===15000)).toBe(true);
        expect(docs.reduce((a,d)=>a+d.get("amountPaise"),0)).toBe(15000);
        expect((await r.collection("bills").doc(first).get()).get("paidPaise")).toBe(10000);
        expect((await r.collection("bills").doc(second).get()).get("paidPaise")).toBe(5000);
        expect((await root.collection("payments").where("groupId","==",op).get()).size).toBe(0);
        const advance=randomUUID(),adv={vendorId,date,amount:9000,method:"Cash",reference:"ADV-1"};
        await invoke("VENDOR_ADVANCE",adv,advance,"owner",target);
        await invoke("VENDOR_ADVANCE",adv,advance,"owner",target);
        await expect(invoke("VENDOR_ADVANCE",adv,randomUUID(),"owner",target)).rejects.toThrow();
        const allocation=randomUUID(),alloc={advanceId:advance,billId:second,amount:5000};
        await expect(invoke("ALLOCATE_VENDOR_ADVANCE",alloc,randomUUID(),"owner",scope)).rejects.toThrow();
        await invoke("ALLOCATE_VENDOR_ADVANCE",alloc,allocation,"owner",target);
        await invoke("ALLOCATE_VENDOR_ADVANCE",alloc,allocation,"owner",target);
        await expect(invoke("ALLOCATE_VENDOR_ADVANCE",alloc,randomUUID(),"owner",target)).rejects.toThrow();
        expect((await r.collection("vendorAdvances").doc(advance).get()).get("allocatedPaise")).toBe(5000);
        expect((await r.collection("bills").doc(second).get()).get("paidPaise")).toBe(10000);
        expect((await r.collection("payments").doc(allocation).get()).get("advanceId")).toBe(advance);
        const reverse={vendorId,paymentId:op,isAdvance:false,reason:"Duplicate cash entry"};
        await expect(invoke("REVERSE_VENDOR_PAYMENT",reverse,randomUUID(),"owner",scope)).rejects.toThrow();
        const reversal=randomUUID();
        expect(await invoke("REVERSE_VENDOR_PAYMENT",reverse,reversal,"owner",target)).toMatchObject({amount:15000});
        await invoke("REVERSE_VENDOR_PAYMENT",reverse,reversal,"owner",target);
        await expect(invoke("REVERSE_VENDOR_PAYMENT",reverse,randomUUID(),"owner",target)).rejects.toThrow();
        expect((await r.collection("bills").doc(first).get()).get("paidPaise")).toBe(0);
        expect((await r.collection("bills").doc(second).get()).get("paidPaise")).toBe(5000);
        await expect(invoke("REVERSE_VENDOR_PAYMENT",{...reverse,paymentId:advance,isAdvance:true},randomUUID(),"owner",target)).rejects.toThrow();
        const unused=randomUUID();
        await invoke("VENDOR_ADVANCE",{...adv,reference:"ADV-2"},unused,"owner",target);
        await invoke("REVERSE_VENDOR_PAYMENT",{...reverse,paymentId:unused,isAdvance:true},randomUUID(),"owner",target);
        await expect(invoke("ALLOCATE_VENDOR_ADVANCE",{...alloc,advanceId:unused},randomUUID(),"owner",target)).rejects.toThrow();


    },30000);

    test("manual bill corrections retain history and discard only unpaid unlinked records",async()=>{
        const target={...scope,propertyKey:"p2"},r=db.doc("hotels/finance-test/financeProperties/p2"),billId=randomUUID();
        await r.collection("bills").doc(billId).set({hotelRemoteId:scope.hotelId,propertyKey:"p2",vendorId,vendorName:"Supplier",date:Timestamp.fromDate(new Date(date+"T00:00:00Z")),amountPaise:10000,paidPaise:0,revision:1,typeCode:"HE0205",stockPending:false,gstBill:false,notes:"Original"});
        const fields={billId,revision:1,reason:"Invoice amount corrected",amount:12000,date,gst:true,notes:"Corrected"};
        await expect(invoke("EDIT_MANUAL_BILL",fields)).rejects.toThrow();
        const op=randomUUID();
        await invoke("EDIT_MANUAL_BILL",fields,op,"owner",target);
        await invoke("EDIT_MANUAL_BILL",fields,op,"owner",target);
        expect((await r.collection("bills").doc(billId).get()).get("amountPaise")).toBe(12000);
        const newVendor=randomUUID();
        await r.collection("vendors").doc(newVendor).set({name:"New supplier",typeCodes:["HE0403"],archived:false});
        const correction={...fields,revision:2,vendorId:newVendor,typeCode:"HE0403",department:"Kitchen"};
        await expect(invoke("EDIT_MANUAL_BILL",{...correction,typeCode:"HE0201"},randomUUID(),"owner",target)).rejects.toThrow();
        await invoke("EDIT_MANUAL_BILL",correction,randomUUID(),"owner",target);
        const updated=await r.collection("bills").doc(billId).get();
        expect(updated.get("vendorId")).toBe(newVendor);
        expect(updated.get("categoryCode")).toBe("HC04");
        expect(updated.get("stockPending")).toBe(true);
        await r.collection("bills").doc(billId).update({paidPaise:100});
        await expect(invoke("EDIT_MANUAL_BILL",{...correction,revision:3},randomUUID(),"owner",target)).rejects.toThrow();
        await r.collection("bills").doc(billId).update({paidPaise:0});
        await expect(invoke("EDIT_MANUAL_BILL",fields,randomUUID(),"owner",target)).rejects.toThrow();
        await invoke("DISCARD_MANUAL_BILL",{billId,revision:3,reason:"Duplicate erroneous bill"},randomUUID(),"owner",target);
        expect((await r.collection("bills").doc(billId).get()).get("discarded")).toBe(true);
        await expect(invoke("EDIT_MANUAL_BILL",{...fields,revision:4},randomUUID(),"owner",target)).rejects.toThrow();
    },30000);

    test("shared operational catalog preserves historical stock classification and custom item units",async()=>{
        const target={...scope,propertyKey:"p2"},r=db.doc("hotels/finance-test/financeProperties/p2");
        const group="custom_"+randomUUID(),item="custom_"+randomUUID(),vendor=randomUUID();
        const save=(kind:string,key:string,value:unknown,revision=0)=>invoke("CATALOG_DEFAULT_SAVE",{kind,key,value,revision,reason:"Catalog update"},randomUUID(),"owner",target);
        await save("GROUP",group,{name:"Custom test group",active:true});
        await save("ITEM",item,{name:"Custom test ingredient",group,stockUnit:"kg",active:true,aliases:["test"]});
        await save("ITEM",item,{name:"Edited test ingredient",group,stockUnit:"gram",active:true,aliases:["test"]},1);
        await r.collection("vendors").doc(vendor).set({name:"Custom supplier",typeCodes:["HE0205"],archived:false});
        const bill={vendorId:vendor,vendorName:"Custom supplier",categoryCode:"HC02",typeCode:"HE0205",department:"Kitchen",amount:1000,paid:0,date,gst:false,notes:"",method:"Cash",reference:"",stockPending:false};
        const first=randomUUID();await invoke("CREATE_STOCK_BILL",{bill},first,"owner",target);
        await save("TYPE","HE0205",{stockable:true,groups:[group]});
        await expect(invoke("CREATE_STOCK_BILL",{bill},randomUUID(),"owner",target)).rejects.toThrow();
        const second=randomUUID();await invoke("CREATE_STOCK_BILL",{bill:{...bill,stockPending:true}},second,"owner",target);
        expect((await r.collection("bills").doc(first).get()).get("stockTracked")).toBe(false);
        expect((await r.collection("bills").doc(second).get()).get("stockTracked")).toBe(true);
        await expect(save("GROUP",group,{name:"Custom test group",active:false},1)).rejects.toThrow();
        await invoke("DIRECT_STOCK",{billId:second,date,lines:[entry(item,1,"kg")]},randomUUID(),"owner",target);
        await expect(save("ITEM",item,{name:"Edited test ingredient",group,stockUnit:"kg",active:true,aliases:["test"]},2)).rejects.toThrow();
        await save("ITEM",item,{name:"Edited test ingredient",group,stockUnit:"gram",active:false,aliases:["test"]},2);
        await expect(invoke("PLACE",{vendorId:vendor,typeCode:"HE0205",department:"Kitchen",date,lines:[entry(item,1,"kg")]},randomUUID(),"owner",target)).rejects.toThrow();
        await save("ITEM",item,{name:"Edited test ingredient",group,stockUnit:"gram",active:true,aliases:["test"]},3);
        const preview=await executePmsFinance(db,"owner",{...target,action:"PREVIEW",month:m}) as any;
        expect(preview.rows.find((x:any)=>x.itemId===item).received).toBe(q(1000));
        expect(preview.rows.find((x:any)=>x.itemId===item).unit).toBe("gram");
    },30000);

});
