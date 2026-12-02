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
        const receive={orderId:o,revision:1,date,lines:[{itemId:"rice",received:q(7),unavailable:false},{itemId:"ginger",received:0,unavailable:false}]};
        const receiptId=randomUUID();
        expect((await invoke("RECEIVE",receive,receiptId)).status).toBe("SHORT_DELIVERY");
        expect((await invoke("RECEIVE",receive,receiptId)).status).toBe("SHORT_DELIVERY");
        await expect(invoke("RECEIVE",receive)).rejects.toThrow();
        expect((await root.collection("bills").doc(o).get()).exists).toBe(false);
        await expect(invoke("INVOICE",{orderId:o,revision:2,invoice:{date,amount:100000,gst:true,note:""}})).rejects.toThrow();
        expect((await invoke("RECEIVE",{orderId:o,revision:2,date,lines:[{itemId:"rice",received:q(2),unavailable:true},{itemId:"ginger",received:q(1),unavailable:false}]})).status).toBe("PENDING_INVOICE");
        expect((await root.collection("bills").get()).size).toBe(0);
        const invoice={orderId:o,revision:3,invoice:{date,amount:105050,gst:true,note:"INV-1"}};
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
        await invoke("CLOSE",{month:m,revision:p.revision,draftRevision:p.draftRevision,counts:p.rows.map((r:any)=>({key:r.key,quantity:r.itemId==="rice"?q(3):0}))});
        expect((await preview()).closed).toBe(true);
        const next=await preview(current);expect(next.openingReady).toBe(true);
        expect(next.rows.find((r:any)=>r.itemId==="rice").opening).toBe(q(3));
        const approved=await preview();expect(approved.canAmendClosing).toBe(true);
        const corrected={month:m,revision:approved.revision,reason:"Verified physical recount",manager:"Manager",counts:approved.rows.map((r:any)=>({key:r.key,quantity:r.itemId==="rice"?q(4):0}))};
        const amendment=await invoke("AMEND_CLOSING",corrected);
        expect(amendment.before.find((r:any)=>r.itemId==="rice").closing).toBe(q(3));
        expect((await preview(current)).rows.find((r:any)=>r.itemId==="rice").opening).toBe(q(4));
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
        await expect(invoke("EDIT_MANUAL_BILL",fields,randomUUID(),"owner",target)).rejects.toThrow();
        await invoke("DISCARD_MANUAL_BILL",{billId,revision:2,reason:"Duplicate erroneous bill"},randomUUID(),"owner",target);
        expect((await r.collection("bills").doc(billId).get()).get("discarded")).toBe(true);
        await expect(invoke("EDIT_MANUAL_BILL",{...fields,revision:3},randomUUID(),"owner",target)).rejects.toThrow();
    },30000);

});
