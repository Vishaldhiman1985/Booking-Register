import {getApp} from "firebase-admin/app";
import {FieldValue, Firestore, getFirestore} from "firebase-admin/firestore";
import {HttpsError,onCall} from "firebase-functions/v2/https";
import {createHash} from "node:crypto";
import {checkedScope,isStockTrackedExpense,requireEntryOpen} from "./pmsFinancePurchase";
import {typeCategories} from "./pmsFinanceMaster";
import {linkedPayments, linkedVendorContracts} from "./pmsVendorAccount";

type Bag=Record<string,unknown>;
const fail=(message:string):never=>{throw new HttpsError("invalid-argument",message);};
const conflict=(message:string):never=>{throw new HttpsError("failed-precondition",message);};
const object=(v:unknown):Bag=>v&&typeof v==="object"&&!Array.isArray(v)?v as Bag:fail("Invalid request");
const string=(v:unknown,max=120,min=1):string=>typeof v==="string"&&v.trim().length>=min&&v.length<=max?v.trim():fail("Invalid text");
const id=(v:unknown):string=>{const s=string(v,150);return /^[A-Za-z0-9_-]+$/.test(s)?s:fail("Invalid ID");};
const uuid=(v:unknown):string=>{const s=id(v);return /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(s)?s:fail("Invalid operation ID");};
const number=(v:unknown,min=0,max=100_000_000_000):number=>typeof v==="number"&&Number.isSafeInteger(v)&&v>=min&&v<=max?v:fail("Invalid amount or number");
const today=()=>new Date(Date.now()+330*60_000).toISOString().slice(0,10);
const month=(v:unknown):string=>{const s=string(v,7);return /^20[2-9][0-9]-(0[1-9]|1[0-2])$/.test(s)?s:fail("Invalid month");};
const date=(v:unknown):string=>{const s=string(v,10),d=new Date(s+"T00:00:00Z");return /^20[2-9][0-9]-\d\d-\d\d$/.test(s)&&Number.isFinite(+d)&&d.toISOString().slice(0,10)===s?s:fail("Invalid date");};
const pastDate=(v:unknown):string=>{const d=date(v);return d<=today()?d:fail("Date cannot be in the future");};
const methods=["Cash","UPI","Bank transfer","Card","Other"];
const departments=["Kitchen","Housekeeping","Maintenance","Bar","Administration","Services","F&B","Rooms","Sales & Marketing","Shared Operations"];
const department=(v:unknown)=>{const s=string(v,30);return departments.includes(s)?s:fail("Invalid department");};
const end=(m:string)=>{const d=new Date(m+"-01T00:00:00Z");d.setUTCMonth(d.getUTCMonth()+1);d.setUTCDate(0);return d.toISOString().slice(0,10);};
const previousMonth = (m: string) => {
    const day = new Date(m + "-01T00:00:00Z");
    day.setUTCMonth(day.getUTCMonth() - 1);
    return day.toISOString().slice(0, 7);
};
const canonical=(v:unknown):unknown=>Array.isArray(v)?v.map(canonical):v&&typeof v==="object"?Object.fromEntries(Object.entries(v).sort(([a],[b])=>a.localeCompare(b)).map(([k,x])=>[k,canonical(x)])):v;
export function salaryPreview(period:string,join:string,exit:string,monthly:number,rest:number,absence:number,extra:number,adjustment:number){
    month(period);date(join);if(exit)date(exit);
    number(monthly,1);number(rest,0,10);number(absence,0,31);number(extra,0,31);number(adjustment,-100_000_000_000);
    const last=end(period), first=period+"-01";
    const start=join>first?join:first, stop=exit&&exit<last?exit:last;
    if(start>stop)return fail("Employee not employed in this month");
    const days=Number(last.slice(-2)),covered=(Date.parse(stop)-Date.parse(start))/86400000+1;
    if(absence>covered)return fail("Absence exceeds employment days");
    const credit=Math.floor(rest*covered/days), used=Math.min(credit,absence);
    if(extra>absence-used)return fail("Extra paid leave exceeds uncovered days");
    const base=Math.floor((monthly*covered+days/2)/days),gross=number(base+adjustment);
    return {days,covered,credit,used,absence,extra,unused:credit-used,unresolved:absence-used-extra,base,adjustment,gross};
}
export function leaseSplit(amount:number,mode:string,rate:number){
    number(amount,1);number(rate,0,10000);
    if(!["NONE","LANDLORD_GST","RCM"].includes(mode)||mode!=="NONE"&&rate===0)return fail("Invalid declared tax treatment");
    const tax=mode==="NONE"?0:Math.floor((amount*rate+5000)/10000);
    return {base:amount,tax,payee:amount+(mode==="LANDLORD_GST"?tax:0),government:mode==="RCM"?tax:0};
}
export function advancePlan(period:string,due:number,advances:{id:string;date:string;amount:number;available:number}[]){
    let remaining=number(due);
    return advances.filter(a=>a.available>0&&(a.date.slice(0,7)===period||(a.date.slice(0,7)<period&&a.available<a.amount)))
        .sort((a,b)=>a.date.localeCompare(b.date)||a.id.localeCompare(b.id)).flatMap(a=>{
            const amount=Math.min(number(a.available,0,a.amount),remaining);remaining-=amount;return amount?[{id:a.id,amount}]:[];
        });
}
/** Private server-owned paths. Existing client rules deliberately grant no access. */
export async function executePmsPeople(db:Firestore,uid:string,raw:unknown):Promise<unknown>{
    const input=object(raw),hotel=id(input.hotelId),property=id(input.propertyKey),action=string(input.action,30);
    const read=action==="LIST"||action==="PERIOD_REVIEW",op=read?"":uuid(input.operationId);
    const hash=read?"":createHash("sha256").update(JSON.stringify(canonical(input))).digest("hex");
    return db.runTransaction(async tx=>{
        const root=await checkedScope(tx,db,uid,hotel,property);
        const employees=root.collection("peopleEmployees"), plans=root.collection("peopleContracts"),
            bonuses=root.collection("peopleBonuses"), attendance=root.collection("peopleAttendance"), charges=root.collection("peopleCharges"), advances=root.collection("peopleAdvances"), payments=root.collection("peoplePayments");
        const drafts=root.collection("peopleSalaryDrafts");
        const opRef=root.collection("peopleOperations").doc(op||"read");
        const all=async (c:FirebaseFirestore.CollectionReference):Promise<(Bag & {id:string})[]>=>{
            const docs=(await tx.get(c.limit(5001))).docs;
            if(docs.length>5000)return conflict("Too many records for this view; contact support");
            return docs.map(d=>({...d.data(),id:d.id}));
        };
        if(action==="LIST"){
            const [e,p,c,a,m,at,b,dr]=await Promise.all([all(employees),all(plans),all(charges),all(advances),all(payments),all(attendance),all(bonuses),all(drafts)]);
            const clean=(rows:Record<string,unknown>[])=>rows.map(({createdAt,updatedAt,createdByUid,updatedByUid,...rest})=>rest);
            const food=(await tx.get(root.parent.parent!.collection("foodBills").where("propertyRemoteId","==",property==="__MAIN_PROPERTY__"?null:property).limit(10001))).docs;
            if(food.length>10000)return conflict("Too many food bills for this report");
            const foodByDate:Record<string,number>={};
            for(const f of food){
                if(f.get("hotelRemoteId")!==hotel||f.get("isDeleted")===true||f.get("status")!=="ISSUED")continue;
                const millis=f.get("billMillis"),taxable=f.get("taxableAmount");
                if(typeof millis!=="number"||!Number.isFinite(millis)||typeof taxable!=="number"||!Number.isFinite(taxable)||taxable<0)return conflict("Food bill has invalid report data");
                const key=new Date(millis+330*60_000).toISOString().slice(0,10);
                foodByDate[key]=(foodByDate[key]||0)+Math.round(taxable*100);
            }
            return {employees:clean(e),contracts:clean(p),charges:clean(c),advances:clean(a),payments:clean(m),attendance:clean(at),bonuses:clean(b),salaryDrafts:clean(dr).filter(d=>!d.issued),foodByDate};
        }
        if(action==="PERIOD_REVIEW"||action==="SET_PERIOD_LOCK"){
            const period=month(input.period),key=period.slice(0,4)+"_"+Number(period.slice(5)),ref=root.collection("financeEntryLocks").doc(key);
            const lock=await tx.get(ref);
            const collections=["bills","payments","vendorAdvances","peopleCharges","peoplePayments","peopleAdvances"];
            const rows:Bag[]=[];
            for(const collection of collections){
                const records=await all(root.collection(collection));
                for(const r of records){
                    const value=r.date as {toDate?:()=>Date}|string|undefined;
                    const day=typeof value==="string"?value:value?.toDate?.().toISOString().slice(0,10);
                    if(day?.slice(0,7)===period)rows.push({collection,id:r.id,amount:r.amount??r.amountPaise??0,paid:r.paid??r.paidPaise??0,government:r.government??0,taxPaid:r.governmentPaid??0,allocated:r.allocated??r.allocatedPaise??0,revision:r.revision??0,date:day});
                    const reversal=r.reversedOn as {toDate?:()=>Date}|string|undefined;
                    const reversedDay=typeof reversal==="string"?reversal:reversal?.toDate?.().toISOString().slice(0,10);
                    if(reversedDay?.slice(0,7)===period)rows.push({collection,id:"reversal:"+r.id,amount:r.amount??r.amountPaise??0,date:reversedDay,reason:r.reversalReason??""});
                }
            }
            rows.sort((a,b)=>String(a.collection).localeCompare(String(b.collection))||String(a.id).localeCompare(String(b.id)));
            const locked=lock.get("locked")===true;
            const fingerprint=createHash("sha256").update(JSON.stringify(canonical({period,locked,rows}))).digest("hex");
            const review={period,locked,fingerprint,records:rows.length};
            if(action==="PERIOD_REVIEW")return review;
            const existing=await tx.get(opRef);
            if(existing.exists){if(existing.get("hash")!==hash||existing.get("uid")!==uid)return conflict("Operation ID reused");return existing.get("result");}
            if(typeof input.locked!=="boolean"||input.locked===locked||input.locked&&period>=today().slice(0,7))return conflict("Only completed past months can be provisionally locked");
            if(input.fingerprint!==fingerprint)return conflict("Financial review changed; refresh and review");
            const reason=string(input.reason,240,8);
            const result={...review,locked:input.locked,reason};
            const stamp=FieldValue.serverTimestamp();
            tx.set(ref,{period,locked:input.locked,fingerprint,reason,updatedAt:stamp,updatedByUid:uid});
            tx.create(opRef,{hash,uid,result,createdAt:stamp,createdByUid:uid});
            return result;
        }
        const existing=await tx.get(opRef);
        if(existing.exists){if(existing.get("hash")!==hash||existing.get("uid")!==uid)return conflict("Operation ID reused");return existing.get("result");}
        const stamp=FieldValue.serverTimestamp(),audit={createdAt:stamp,createdByUid:uid},edit={updatedAt:stamp,updatedByUid:uid};
        const complete=(result:Bag)=>{tx.create(opRef,{hash,uid,result,...audit});return result;};
        const target=async(c:FirebaseFirestore.CollectionReference,value:unknown)=>{
            const ref=c.doc(uuid(value)),snap=await tx.get(ref);if(!snap.exists)return conflict("Record unavailable");return {ref,data:snap.data()!};
        };
        const contractVendor = async (value: unknown, type: string, historical = false) => {
            const vendorId = uuid(value);
            const vendor = await tx.get(root.collection("vendors").doc(vendorId));
            if (!vendor.exists || vendor.get("hotelRemoteId") !== hotel || vendor.get("propertyKey") !== property) {
                return conflict("Choose a vendor from the selected property");
            }
            const types = vendor.get("typeCodes");
            if (!historical && (vendor.get("archived") === true || !Array.isArray(types) || !types.includes(type))) {
                return conflict("Choose an active vendor that supplies this expense type");
            }
            return {vendorId, name: string(vendor.get("name"))};
        };
        const checkSharedReference = async (source: string, method: string, reference: string) => {
            if (!reference) return;
            const contract = await tx.get(plans.doc(source));
            const vendorId = contract.get("vendorId");
            if (typeof vendorId !== "string") return;
            const [direct, vendorAdvances, linked] = await Promise.all([
                tx.get(root.collection("payments").where("vendorId", "==", vendorId).limit(5001)),
                tx.get(root.collection("vendorAdvances").where("vendorId", "==", vendorId).limit(5001)),
                linkedVendorContracts(tx, root, vendorId)
            ]);
            if (direct.size > 5000 || vendorAdvances.size > 5000) return conflict("Too many historic payments for this vendor");
            const contractPayments = await linkedPayments(tx, root, linked);
            if ([...direct.docs, ...vendorAdvances.docs, ...contractPayments].some(p =>
                p.get("method") === method && p.get("reference") === reference)) return conflict("Reference already recorded for this vendor and method");
        };
        if(action==="ADD_EMPLOYEE"){
            const joined=pastDate(input.joined),name=string(input.name),role=string(input.role,80),dept=department(input.department),
                monthly=number(input.monthly,1),rest=number(input.rest,0,10),payDay=number(input.payDay,1,28);
            tx.create(employees.doc(op),{name,role,department:dept,joined,exit:"",terms:[{effective:joined.slice(0,7),monthly,rest,payDay}],revision:1,...audit});
            return complete({id:op});
        }
        if (action === "EDIT_STAFF" || action === "EMPLOYEE_DESIGNATION") {
            const employee = await target(employees, input.employeeId);
            const record = employee.data;
            const revision = number(input.revision, 1);
            const reason = string(input.reason, 240, 5);
            const role = string(input.role, 80);
            if (record.revision !== revision) return conflict("Employee changed; refresh");
            if (action === "EMPLOYEE_DESIGNATION") {
                if (role === record.role) return conflict("Designation is unchanged");
                tx.update(employee.ref, {role, revision: revision + 1, ...edit});
                return complete({id: employee.ref.id, reason, oldDesignation: record.role, designation: role});
            }
            if (record.exitReview) return conflict("Final settlement already reviewed. Accountant correction required.");
            const name = string(input.name);
            const dept = department(input.department);
            const joined = pastDate(input.joined);
            const monthly = number(input.monthly, 1);
            const effective = month(input.effective);
            if (record.exit && joined > record.exit) return conflict("Joining date cannot be later than departure");
            const terms = (record.terms as Bag[]).map(term => ({...term}));
            const lastTerm = terms[terms.length - 1];
            if (!lastTerm) return conflict("Original salary terms are unavailable");
            const joinChanged = joined !== record.joined;
            const rateChanged = monthly !== lastTerm.monthly;
            if (!joinChanged && !rateChanged && record.name === name && record.role === role && record.department === dept) {
                return conflict("No staff details changed");
            }
            if (joinChanged || rateChanged) {
                const issued = await tx.get(charges.where("sourceId", "==", employee.ref.id).limit(1001));
                if (issued.size > 1000) return conflict("Too many issued records for a staff correction");
                const posted = issued.docs.filter(row => row.get("kind") === "SALARY").map(row => String(row.get("period"))).sort();
                const first = joined.slice(0, 7), previous = String(record.joined).slice(0, 7);
                const impacted = [first, previous].sort();
                if (joinChanged) {
                    if (posted.some(period => period <= first || period >= impacted[0] && period <= impacted[1])) {
                        return conflict("Joining date affects issued salary. Accountant review required.");
                    }
                    const [marked, bonusRows, advanceRows, cash] = await Promise.all([
                        tx.get(attendance.where("sourceId", "==", employee.ref.id).limit(1001)),
                        tx.get(bonuses.where("sourceId", "==", employee.ref.id).limit(1001)),
                        tx.get(advances.where("sourceId", "==", employee.ref.id).limit(1001)),
                        tx.get(payments.where("sourceId", "==", employee.ref.id).limit(1001))
                    ]);
                    if ([marked, bonusRows, advanceRows, cash].some(rows => rows.size > 1000)) return conflict("Too many historical records to correct joining");
                    if (marked.docs.some(row => Object.keys(row.get("days") ?? {}).some(day => day < joined) ||
                        String(row.get("period")) >= impacted[0] && String(row.get("period")) <= impacted[1] &&
                        (row.get("manualLeave") || (row.get("approvedExtraPaid") ?? 0) > 0))) {
                        return conflict("Joining date conflicts with attendance or confirmed leave");
                    }
                    if (bonusRows.docs.some(row => row.get("active") === true && String(row.get("date")) < joined) ||
                        [...advanceRows.docs, ...cash.docs].some(row => !row.get("reversedOn") && String(row.get("date")) < joined)) {
                        return conflict("Joining date falls after a documented bonus, advance or payment");
                    }
                    if (terms.length === 1 && first !== previous) terms[0].effective = first;
                }
                if (rateChanged) {
                    if (effective < first || posted.some(period => period >= effective) ||
                        effective < String(terms[terms.length - 1]?.effective)) return conflict("Choose a salary month after issued and existing rates");
                    const sameMonth = terms.findIndex(term => term.effective === effective);
                    const next = {...terms[terms.length - 1], monthly, effective};
                    if (sameMonth >= 0) terms[sameMonth] = next;
                    else terms.push(next);
                }
            }
            const previous = {name: record.name, role: record.role, department: record.department,
                joined: record.joined, monthly: lastTerm.monthly};
            tx.update(employee.ref, {name, role, department: dept, joined, terms, revision: revision + 1, ...edit});
            return complete({id: employee.ref.id, previous, updated: {name, role, department: dept, joined, monthly},
                reason, effective});
        }
        if(action==="EMPLOYEE_TERMS"||action==="EMPLOYEE_EXIT"){
            const e=await target(employees,input.employeeId),rev=number(input.revision,1);
            if(e.data.revision!==rev)return conflict("Employee changed; refresh");
            const issued=await tx.get(charges.where("sourceId","==",e.ref.id).limit(1001));
            if(issued.size>1000)return conflict("Too many salary records");
            const latest=issued.docs.map(x=>String(x.get("period"))).sort().pop()||"";
            if(action==="EMPLOYEE_EXIT"){
                const exit=pastDate(input.exit);
                if(e.data.exit||exit<e.data.joined||exit.slice(0,7)<=latest)return conflict("Exit would change issued salary or employment history");
                const recorded=await tx.get(attendance.where("sourceId","==",e.ref.id).limit(1001));
                if(recorded.size>1000||recorded.docs.some(x=>Object.keys(x.get("days")||{}).some(d=>d>exit)))return conflict("Exit conflicts with recorded attendance");
                tx.update(e.ref,{exit,revision:rev+1,...edit});
            }else{
                const effective=month(input.effective),terms=e.data.terms as Bag[];
                if(e.data.exit||terms.length>=120||effective<=String(terms[terms.length-1].effective)||effective<=latest)return conflict("Choose a future unissued salary month");
                tx.update(e.ref,{terms:[...terms,{effective,monthly:number(input.monthly,1),rest:number(input.rest,0,10),payDay:number(input.payDay,1,28)}],revision:rev+1,...edit});
            }
            return complete({id:e.ref.id});
        }
        if(action==="REVIEW_EXIT"){
            const e=await target(employees,input.employeeId),rev=number(input.revision,1),last=pastDate(input.exit);
            if(e.data.revision!==rev||e.data.exitReview||last<e.data.joined||e.data.exit&&e.data.exit!==last)return conflict("Exit changed or already approved");
            if(typeof input.noticeCompleted!=="boolean")return fail("Confirm notice decision");
            const reason=string(input.reason,240),period=last.slice(0,7);
            const [issued,recorded]=await Promise.all([tx.get(charges.where("sourceId","==",e.ref.id).limit(1001)),tx.get(attendance.where("sourceId","==",e.ref.id).limit(1001))]);
            if(issued.size>1000||recorded.size>1000||issued.docs.some(x=>x.get("kind")==="SALARY"&&String(x.get("period"))>=period))return conflict("Salary already issued for departure month or later; accountant review required");
            if(recorded.docs.some(x=>Object.keys(x.get("days")||{}).some(d=>d>last)))return conflict("Exit conflicts with recorded attendance");
            const terms=e.data.terms as Bag[];
            let net=0,unresolved=0;
            for(let m=String(e.data.joined).slice(0,7);m<=period;){
                const first=String(e.data.joined)>m+"-01"?String(e.data.joined):m+"-01";
                const stop=last<end(m)?last:end(m);
                const days=(recorded.docs.find(x=>x.get("period")===m)?.get("days")||{}) as Record<string,string>;
                let absent=0,covered=0;
                for(let d=first;d<=stop;d=new Date(Date.parse(d)+86400000).toISOString().slice(0,10)){
                    if(!["P","A"].includes(days[d]))return conflict("Confirm each leave month first: "+m);
                    covered++;if(days[d]==="A")absent++;
                }
                const term=terms.filter(t=>String(t.effective)<=m).pop()!;
                const credits=Math.floor(Number(term.rest)*covered/Number(end(m).slice(-2)));
                const approval=number(recorded.docs.find(x=>x.get("period")===m)?.get("approvedExtraPaid")??0,0,31);
                const extra=Math.min(approval,Math.max(0,absent-credits));
                net+=credits-absent+extra;unresolved+=Math.max(0,absent-credits-extra);
                const next=new Date(m+"-01T00:00:00Z");next.setUTCMonth(next.getUTCMonth()+1);m=next.toISOString().slice(0,7);
            }
            const term=terms.filter(t=>String(t.effective)<=period).pop()!;
            const companyDays=input.noticeCompleted?Math.max(0,net):0;
            const companyAmount=number(Math.floor((Number(term.monthly)*companyDays+Number(end(period).slice(-2))/2)/Number(end(period).slice(-2))));
            if(number(input.expectedDays)!==companyDays||number(input.expectedAmount)!==companyAmount)return conflict("Leave estimate changed; refresh and review");
            const exitReview={lastDay:last,noticeCompleted:input.noticeCompleted,companyDays,companyAmount,unresolved,reason};
            tx.update(e.ref,{exit:last,exitReview,revision:rev+1,...edit});
            if(companyAmount>0)tx.create(charges.doc("exit_"+e.ref.id),{kind:"EXIT_BENEFIT",sourceId:e.ref.id,name:e.data.name,department:e.data.department,typeCode:"HE0101",period,date:last,dueDate:last,amount:companyAmount,paid:0,government:0,governmentPaid:0,allocated:0,...audit});
            return complete(exitReview);
        }
        if(action==="ADD_BONUS"){
            const e=await target(employees,input.employeeId),d=pastDate(input.date),period=d.slice(0,7);
            if(d<e.data.joined||e.data.exit&&d>e.data.exit)return fail("Bonus date must be within employment");
            if((await tx.get(charges.doc("salary_"+e.ref.id+"_"+period))).exists)return conflict("Salary already issued; accountant review required");
            tx.create(bonuses.doc(op),{sourceId:e.ref.id,date:d,period,title:string(input.title,120),amount:number(input.amount,1),active:true,reason:string(input.reason,240,5),voidReason:"",...audit});
            return complete({id:op});
        }
        if(action==="VOID_BONUS"){
            const b=await target(bonuses,input.bonusId),reason=string(input.reason,240,8);
            if(!b.data.active||(await tx.get(charges.doc("salary_"+b.data.sourceId+"_"+b.data.period))).exists)return conflict("Bonus cancelled or salary already issued");
            tx.update(b.ref,{active:false,voidReason:reason,...edit});
            return complete({id:b.ref.id});
        }
        if(action==="SAVE_LEAVE_MONTH"){
            const e=await target(employees,input.employeeId),period=month(input.period);
            if(e.data.exitReview||e.data.revision!==number(input.revision,1))return conflict("Employee changed or exit approved");
            const first=String(e.data.joined)>period+"-01"?String(e.data.joined):period+"-01",last=e.data.exit&&e.data.exit<end(period)?String(e.data.exit):end(period);
            if(first>last||last>today())return conflict("Select completed employment month");
            const ref=attendance.doc(e.ref.id+"_"+period),snap=await tx.get(ref),days=(snap.get("days")||{}) as Record<string,string>;
            let completeMonth=true;
            for(let d=first;d<=last;d=new Date(Date.parse(d)+86400000).toISOString().slice(0,10))if(!["P","A"].includes(days[d]))completeMonth=false;
            if(completeMonth)return conflict("Completed attendance determines leave; correct attendance instead");
            const term=(e.data.terms as Bag[]).filter(t=>String(t.effective)<=period).pop();
            if(!term)return conflict("No terms for month");
            const previous=snap.get("manualLeave") as Bag|undefined,rev=number(previous?.revision??0);
            if(number(input.manualRevision??0)!==rev)return conflict("Historical leave record changed; refresh");
            const calc=salaryPreview(period,String(e.data.joined),String(e.data.exit||""),Number(term.monthly),Number(term.rest),number(input.absence,0,31),number(input.extra,0,31),0);
            const reason=string(input.reason,240);
            const manualLeave={revision:rev+1,nonWorking:calc.absence,approvedExtra:calc.extra,reason};
            tx.set(ref,{sourceId:e.ref.id,period,days,manualLeave,approvedExtraPaid:calc.extra,approvalReason:reason,...edit},{merge:true});
            return complete({id:ref.id,period,before:previous??null,after:manualLeave});
        }
        if(action==="APPROVE_EXTRA_LEAVE"){
            const e=await target(employees,input.employeeId),period=month(input.period);
            if(e.data.exitReview)return conflict("Exit approved; accountant review required");
            const first=String(e.data.joined)>period+"-01"?String(e.data.joined):period+"-01",last=e.data.exit&&e.data.exit<end(period)?String(e.data.exit):end(period);
            if(first>last||last>today())return conflict("Complete attendance before approving extra days");
            const ref=attendance.doc(e.ref.id+"_"+period),snap=await tx.get(ref);
            const days=(snap.get("days")||{}) as Record<string,string>;
            let covered=0,absent=0;
            for(let d=first;d<=last;d=new Date(Date.parse(d)+86400000).toISOString().slice(0,10)){
                if(!["P","A"].includes(days[d]))return conflict("Complete attendance first");
                covered++;if(days[d]==="A")absent++;
            }
            const term=(e.data.terms as Bag[]).filter(t=>String(t.effective)<=period).pop();
            if(!term)return conflict("No employee terms");
            const credits=Math.floor(Number(term.rest)*covered/Number(end(period).slice(-2))),maxExtra=Math.max(0,absent-credits);
            const previous=number(snap.get("approvedExtraPaid")??0,0,31),extra=number(input.approvedExtra,0,maxExtra);
            if(number(input.previous,0,31)!==previous||number(input.absent,0,31)!==absent||number(input.credits,0,10)!==credits)return conflict("Attendance or approval changed; refresh");
            const reason=string(input.reason,240);
            tx.update(ref,{approvedExtraPaid:extra,approvalReason:reason,...edit});
            return complete({id:ref.id,period,before:previous,after:extra,absent,credits,reason});
        }
        if(action==="ATTENDANCE_DAY"||action==="ATTENDANCE_BULK"){
            const e=await target(employees,input.employeeId),period=month(input.period);
            if(e.data.exitReview)return conflict("Exit approved; accountant review required");
            const first=e.data.joined>period+"-01"?String(e.data.joined):period+"-01";
            const last=e.data.exit&&e.data.exit<end(period)?String(e.data.exit):end(period);
            if(first>last||first>today())return fail("No elapsed employment in month");
            const ref=attendance.doc(e.ref.id+"_"+period),snap=await tx.get(ref);
            const days={...(snap.get("days")||{})} as Record<string,string>;
            const before={...days};
            let reason="Bulk present for unmarked elapsed days";
            if(action==="ATTENDANCE_DAY"){
                const d=pastDate(input.date),status=string(input.status,1,0),expected=string(input.previous,1,0);
                if(d<first||d>last||!["","P","A"].includes(status)||!["","P","A"].includes(expected))return fail("Invalid attendance");
                if((days[d]||"")!==expected)return conflict("Attendance changed; refresh");
                reason=string(input.reason,240,0);
                if(expected!==status&&expected&&last<=today()&&reason.length<5)return fail("Correction needs a reason");
                if(status)days[d]=status;else delete days[d];
            }else{
                for(let d=first;d<=last&&d<=today();){
                    if(!days[d])days[d]="P";
                    d=new Date(Date.parse(d)+86400000).toISOString().slice(0,10);
                }
            }
            // A separate immutable operation includes before/after and reason, even for clears.
            const oldExtra=number(snap.get("approvedExtraPaid")??0,0,31);
            let approvedExtraPaid=oldExtra;
            if(last<=today()){
                let covered=0,absent=0,completeMonth=true;
                for(let d=first;d<=last;d=new Date(Date.parse(d)+86400000).toISOString().slice(0,10)){
                    if(!["P","A"].includes(days[d]))completeMonth=false;
                    covered++;if(days[d]==="A")absent++;
                }
                const term=(e.data.terms as Bag[]).filter(t=>String(t.effective)<=period).pop();
                if(completeMonth&&term)approvedExtraPaid=Math.min(oldExtra,Math.max(0,absent-Math.floor(Number(term.rest)*covered/Number(end(period).slice(-2)))));
            }
            tx.set(ref,{sourceId:e.ref.id,period,days,approvedExtraPaid,approvalReason:snap.get("approvalReason")??"",...(snap.get("manualLeave")?{manualLeave:snap.get("manualLeave")}:{}),...edit});
            return complete({id:ref.id,before,after:days,reason,previousApprovedExtra:oldExtra,approvedExtraPaid});
        }
        if(action==="ADVANCE"){
            const e=await target(employees,input.employeeId),d=pastDate(input.date),amount=number(input.amount,1),method=string(input.method,30);
            await requireEntryOpen(tx,root,d);
            if(!methods.includes(method)||d<e.data.joined||(e.data.exit&&d>e.data.exit))return fail("Invalid advance date or payment method");
            const issued=await tx.get(charges.where("sourceId","==",e.ref.id).limit(1001));
            if(issued.size>1000)return conflict("Too many salary records");
            let available=amount,appliedCount=0;
            for(const c of issued.docs.filter(c=>c.get("kind")==="SALARY").sort((a,b)=>String(a.get("period")).localeCompare(String(b.get("period"))))){
                const applied=advancePlan(String(c.get("period")),number(c.get("amount"))-number(c.get("paid")),[{id:op,date:d,amount,available}])[0]?.amount||0;
                if(!applied)continue;
                if(++appliedCount>200)return conflict("Too many salary allocations");
                available-=applied;
                tx.update(c.ref,{paid:c.get("paid")+applied,allocated:(c.get("allocated")||0)+applied,allocations:[...(c.get("allocations")||[]),{id:op,amount:applied,allocatedOn:today()}],...edit});
            }
            tx.create(advances.doc(op),{sourceId:e.ref.id,name:e.data.name,date:d,amount,available,method,reference:string(input.reference,120,0),...audit});
            return complete({id:op});
        }
        if(action==="ISSUE_SALARY"||action==="SAVE_SALARY_DRAFT"){
            const e=await target(employees,input.employeeId),period=month(input.period);
            if(period>today().slice(0,7)||action==="ISSUE_SALARY"&&today()<end(period)&&!(e.data.exit&&e.data.exit<=today()&&e.data.exit.slice(0,7)===period))return conflict("Salary can be issued after month end or confirmed exit");
            if(e.data.revision!==number(input.revision,1))return conflict("Employee changed; refresh");
            const terms=(e.data.terms as Bag[]).filter(t=>String(t.effective)<=period).pop();
            if(!terms)return conflict("No salary terms for month");
            const ref=charges.doc("salary_"+e.ref.id+"_"+period);
            const nextMonth=new Date(period+"-01T00:00:00Z");nextMonth.setUTCMonth(nextMonth.getUTCMonth()+1);
            const dueDate=nextMonth.toISOString().slice(0,7)+"-"+String(terms.payDay).padStart(2,"0");
            const issued=await tx.get(charges.where("sourceId","==",e.ref.id).limit(1001));
            if(issued.size>1000||issued.docs.some(x=>x.get("kind")==="SALARY"&&String(x.get("period"))>=period))return conflict("Salary already issued for this or later month");
            const bonusDocs=await tx.get(bonuses.where("sourceId","==",e.ref.id).limit(1001));
            if(bonusDocs.size>1000)return conflict("Too many bonuses");
            const bonusTotal=bonusDocs.docs.filter(b=>b.get("period")===period&&b.get("active")===true).reduce((t,b)=>t+number(b.get("amount"),1),0);
            if(number(input.bonusTotal??0)!==bonusTotal)return conflict("Bonus total changed; refresh salary review");
            const calc=salaryPreview(period,e.data.joined,e.data.exit,Number(terms.monthly),Number(terms.rest),number(input.absence,0,31),number(input.extra,0,31),number(input.adjustment,-100_000_000_000));
            if(calc.gross<=0)return fail("Zero salary requires a separate approved exception");
            const reason=string(input.reason,240,0);if((calc.adjustment!==0||calc.extra>0)&&!reason)return fail("Enter approval reason");
            const draftRef=drafts.doc(ref.id),draft=await tx.get(draftRef);
            const previous=number(draft.get("revision")??0,0);
            const draftRevision=number(input.draftRevision??0,0);
            if(previous!==draftRevision||draft.get("issued")===true)return conflict("Salary draft changed; refresh");
            if(action==="SAVE_SALARY_DRAFT"){
                const saved={sourceId:e.ref.id,period,employeeRevision:e.data.revision,revision:previous+1,calculation:calc,bonusTotal,dueDate,reason,issued:false};
                tx.set(draftRef,{...saved,...edit}, {merge:true});
                return complete({id:ref.id,revision:previous+1,before:draft.exists?{revision:previous,calculation:draft.get("calculation"),reason:draft.get("reason")}:null,after:saved});
            }
            if(draft.exists&&(draft.get("employeeRevision")!==e.data.revision||draft.get("bonusTotal")!==bonusTotal||draft.get("dueDate")!==dueDate||
                JSON.stringify(canonical(draft.get("calculation")))!==JSON.stringify(canonical(calc))||draft.get("reason")!==reason))return conflict("Salary inputs changed; save and review draft again");
            const fixed=await tx.get(charges.where("period","==",period).limit(5001));
            if(fixed.size>5000||fixed.docs.some(c=>c.get("kind")==="FIXED"&&String(c.get("name")).trim().toLowerCase()===String(e.data.name).trim().toLowerCase()&&/salary|wage/i.test(String(c.get("title")||c.get("typeCode")))))return conflict("Recurring salary already exists or too many records");
            const a=await tx.get(advances.where("sourceId","==",e.ref.id).limit(1001));
            if(a.size>1000)return conflict("Too many advances");
            const plan=advancePlan(period,calc.gross,a.docs.filter(d=>!d.get("reversedOn")).map(d=>({id:d.id,date:d.get("date"),amount:d.get("amount"),available:d.get("available")})));
            if(plan.length>200)return conflict("Too many advance allocations for one salary");
            const allocated=plan.reduce((t,x)=>t+x.amount,0);
            for(const x of plan){const d=a.docs.find(v=>v.id===x.id)!;tx.update(d.ref,{available:d.get("available")-x.amount,...edit});}
            tx.create(ref,{kind:"SALARY",sourceId:e.ref.id,name:e.data.name,department:e.data.department,typeCode:"HE0101",period,date:e.data.exit&&e.data.exit.slice(0,7)===period?e.data.exit:end(period),dueDate,bonusTotal,amount:calc.gross,paid:allocated,government:0,governmentPaid:0,allocated,allocations:plan.map(a=>({...a,allocatedOn:today()})),calculation:calc,reason,...audit});
            if(draft.exists)tx.update(draftRef,{issued:true,...edit});
            return complete({id:ref.id});
        }
        if(action==="CONTRACT_END"){
            const c=await target(plans,input.contractId),rev=number(input.revision,1),last=month(input.lastMonth);
            const issued=await tx.get(charges.where("sourceId","==",c.ref.id).limit(1001));
            if(c.data.revision!==rev||c.data.lastMonth||issued.size>1000||issued.docs.some(x=>String(x.get("period"))>last)||last<String(c.data.terms[0].effective))return conflict("Contract changed or end would invalidate issued costs");
            const reason = input.reason === undefined && !c.data.vendorId ? "" : string(input.reason, 240, 3);
            tx.update(c.ref,{lastMonth:last,revision:rev+1,...edit});
            return complete({id:c.ref.id,lastMonth:last,reason});
        }
        if (action === "LINK_CONTRACT_VENDOR") {
            const contract = await target(plans, input.contractId);
            const rev = number(input.revision, 1);
            if (contract.data.revision !== rev || contract.data.vendorId) {
                return conflict("The contract changed or already has a vendor");
            }
            const vendor = await contractVendor(input.vendorId, String(contract.data.typeCode), true);
            const reason = string(input.reason, 240, 3);
            // The existing contract name, bills, payments and their evidence stay intact.
            tx.update(contract.ref, {vendorId: vendor.vendorId, revision: rev + 1, ...edit});
            return complete({id: contract.ref.id, vendorId: vendor.vendorId, reason});
        }
        if(action==="ADD_CONTRACT"||action==="CONTRACT_TERMS"||action==="EDIT_CONTRACT"){
            const structural = action === "EDIT_CONTRACT";
            const e=action!=="ADD_CONTRACT"?await target(plans,input.contractId):null;
            const effective=month(input.effective),amount=number(input.amount,1),mode=string(input.mode,20),rate=number(input.rate,0,10000),day=number(input.day,1,31);
            const type=e&&!structural?String(e.data.typeCode):string(input.typeCode,12);
            if (!/^HE[0-9]{4}$/.test(type) || !typeCategories[type] || typeCategories[type] === "HC01") {
                return fail("Select an expense type outside staff expenses");
            }
            if (await isStockTrackedExpense(tx, root, type)) return fail("Use Purchase / Stock for stock-tracked expenses");
            if(!["HE0501","HE0502","HE0503"].includes(type)&&mode!=="NONE")return fail("Lease tax declaration applies to lease/rent only");
            leaseSplit(amount,mode,rate);
            const propertyGst=string(input.propertyGst,20),landlordStatus=string(input.landlordStatus,20);
            if(!["REGISTERED","UNREGISTERED","UNKNOWN"].includes(propertyGst)||!["REGISTERED","UNREGISTERED","UNKNOWN"].includes(landlordStatus))return fail("Invalid GST declaration");
            if(mode==="RCM"&&(propertyGst!=="REGISTERED"||landlordStatus!=="UNREGISTERED"))return fail("RCM selection requires confirmed registered property and unregistered landlord");
            if(mode==="LANDLORD_GST"&&landlordStatus!=="REGISTERED")return fail("Confirm landlord registration for landlord GST");
            const term={effective,amount,mode,rate,day,propertyGst,landlordStatus};
            if (structural && e) {
                const rev = number(input.revision, 1);
                const terms = e.data.terms as Bag[];
                const reason = string(input.reason, 240, 3);
                const vendor = await contractVendor(input.vendorId, type);
                const dept = department(input.department);
                if (e.data.revision !== rev || e.data.lastMonth || !e.data.vendorId) {
                    return conflict("Contract changed, ended or needs a verified vendor link");
                }
                const oldVendor = await contractVendor(e.data.vendorId, String(e.data.typeCode), true);
                const oldVendorDoc = await tx.get(root.collection("vendors").doc(oldVendor.vendorId));
                if (oldVendorDoc.get("archived") === true) return conflict("Restore the existing vendor before editing");
                const issued = await tx.get(charges.where("sourceId", "==", e.ref.id).limit(1001));
                if (issued.size > 1000) return conflict("Too many issued records");
                const latest = issued.docs.map(row => String(row.get("period"))).sort().pop();
                const current = today().slice(0, 7);
                if (latest ? effective <= latest || effective <= current || effective <= String(terms[0].effective)
                    : effective < current || terms.length !== 1) {
                    return conflict("Choose an eligible unissued month and review any pending revisions");
                }
                if (vendor.vendorId !== e.data.vendorId || type !== e.data.typeCode) {
                    const siblings = await tx.get(plans.where("vendorId", "==", vendor.vendorId).limit(501));
                    if (siblings.size > 500 || siblings.docs.some(row => row.id !== e.ref.id &&
                        row.get("typeCode") === type && (!row.get("lastMonth") || row.get("lastMonth") >= effective))) {
                        return conflict("The changed vendor and expense type overlap another agreement");
                    }
                }
                const fields = {...vendor, typeCode: type, department: dept, terms: [term]};
                if (!latest) {
                    tx.update(e.ref, {...fields, revision: rev + 1, ...edit});
                    return complete({id: e.ref.id, reason, previous: terms, effective});
                }
                const lastMonth = previousMonth(effective);
                tx.update(e.ref, {lastMonth, successorId: op, revision: rev + 1, ...edit});
                tx.create(plans.doc(op), {...fields, lastMonth: "", predecessorId: e.ref.id, revision: 1, ...audit});
                return complete({id: op, predecessorId: e.ref.id, lastMonth, reason, effective});
            }
            if(e){
                const rev=number(input.revision,1),terms=e.data.terms as Bag[];
                const issued=await tx.get(charges.where("sourceId","==",e.ref.id).limit(1001));
                if(issued.size>1000)return conflict("Too many issued records");
                const latest=issued.docs.map(x=>String(x.get("period"))).sort().pop()||"";
                if(e.data.revision!==rev||e.data.lastMonth||terms.length>=120||effective<=String(terms[terms.length-1].effective)||effective<=latest)return conflict("Choose a later unissued month");
                tx.update(e.ref,{terms:[...terms,term],revision:rev+1,...edit});return complete({id:e.ref.id});
            }
            const party = input.vendorId === undefined ? {name: string(input.name)} : await contractVendor(input.vendorId, type);
            tx.create(plans.doc(op),{...party,department:department(input.department),typeCode:type,lastMonth:"",terms:[term],revision:1,...audit});
            return complete({id:op});
        }
        if(action==="SYNC_SALARY"){
            // Original first activation month is property-scoped and permanent.
            const activation=root.collection("peopleConfiguration").doc("salaryAuto");
            const activationSnap=await tx.get(activation);
            const current=today().slice(0,7),first=activationSnap.exists?month(activationSnap.get("firstMonth")):current;
            const shift=(p:string,delta:number)=>{const d=new Date(p+"-01T00:00:00Z");d.setUTCMonth(d.getUTCMonth()+delta);return d.toISOString().slice(0,7);};
            const earliest=shift(first,-1),latest=shift(current,-1);
            const [staff,issued,employeeAdvances,bonusRows,draftRows]=await Promise.all([all(employees),all(charges),all(advances),all(bonuses),all(drafts)]);
            const issuedIds=new Set(issued.map(c=>c.id));
            let created=0,more=false,review=0;
            const pendingAdvanceEdits=new Map<string,number>();
            let allocationWrites=0;
            outer:for(let period=earliest;period<=latest;period=shift(period,1)){
                for(const e of staff){
                    const terms=(e.terms as Bag[]).filter(t=>String(t.effective)<=period).pop();
                    if(!terms||String(e.joined)>end(period)||e.exit&&String(e.exit)<period+"-01")continue;
                    const due=shift(period,1)+"-"+String(terms.payDay).padStart(2,"0");
                    if(due>today())continue;
                    const ref=charges.doc("salary_"+e.id+"_"+period);
                    if(issuedIds.has(ref.id))continue;
                    if(issued.some(c=>c.kind==="SALARY"&&c.sourceId===e.id&&String(c.period)>period)){review++;continue;}
                    if(issued.some(c=>c.kind==="FIXED"&&c.period===period&&String(c.name).trim().toLowerCase()===String(e.name).trim().toLowerCase()&&/salary|wage/i.test(String(c.title||c.typeCode)))){review++;continue;}
                    const bonusTotal=bonusRows.filter(b=>b.sourceId===e.id&&b.period===period&&b.active===true).reduce((t,b)=>t+number(b.amount,1),0);
                    const calc=salaryPreview(period,String(e.joined),String(e.exit||""),Number(terms.monthly),Number(terms.rest),0,0,bonusTotal);
                    const draft=draftRows.find(d=>d.id===ref.id&&!d.issued);
                    if(draft&&(draft.employeeRevision!==e.revision||draft.bonusTotal!==bonusTotal||draft.dueDate!==due||JSON.stringify(canonical(draft.calculation))!==JSON.stringify(canonical(calc)))){review++;continue;}
                    const plan=advancePlan(period,calc.gross,employeeAdvances.filter(a=>a.sourceId===e.id&&!a.reversedOn).map(a=>({id:a.id,date:String(a.date),amount:Number(a.amount),available:pendingAdvanceEdits.get(a.id)??Number(a.available)})));
                    if(plan.length>200){review++;continue;}
                    if(created>=100||allocationWrites+plan.length>250){more=true;break outer;}
                    const allocated=plan.reduce((t,x)=>t+x.amount,0);
                    for(const x of plan){
                        const a=employeeAdvances.find(v=>v.id===x.id)!;
                        pendingAdvanceEdits.set(x.id,(pendingAdvanceEdits.get(x.id)??Number(a.available))-x.amount);
                    }
                    allocationWrites+=plan.length;
                    tx.create(ref,{kind:"SALARY",sourceId:e.id,name:e.name,department:e.department,typeCode:"HE0101",period,date:e.exit&&String(e.exit).slice(0,7)===period?e.exit:end(period),dueDate:due,bonusTotal,amount:calc.gross,paid:allocated,government:0,governmentPaid:0,allocated,allocations:plan.map(a=>({...a,allocatedOn:today()})),calculation:calc,reason:"Scheduled salary bill on contracted payment date; attendance leave bank separate",...audit});
                    if(draft)tx.update(drafts.doc(draft.id),{issued:true,...edit});
                    created++;
                }
            }
            for(const [aid,available] of pendingAdvanceEdits)tx.update(advances.doc(aid),{available,...edit});
            if(!activationSnap.exists)tx.create(activation,{firstMonth:first,...audit});
            return complete({created,more,review});
        }
        if(action==="SYNC_RECURRING"){
            // Original issueThrough: every month from start to current month, inclusive,
            // respecting end month and effective revisions. Stable IDs prevent duplicates.
            const current=today().slice(0,7);
            const earliest=String(Number(current.slice(0,4))-12)+current.slice(4);
            const [contracts,issued]=await Promise.all([all(plans),all(charges)]);
            const existingIds=new Set(issued.map(c=>c.id));
            let created=0,more=false;
            for(const c of contracts){
                const terms=c.terms as Bag[];
                const start=String(terms[0].effective);
                let period=start>earliest?start:earliest;
                while(period<=current&&(!c.lastMonth||period<=String(c.lastMonth))){
                    const ref=charges.doc("fixed_"+c.id+"_"+period);
                    if(!existingIds.has(ref.id)){
                        if(created>=180){more=true;break;}
                        const term=terms.filter(t=>String(t.effective)<=period).pop()!;
                        const split=leaseSplit(Number(term.amount),String(term.mode),Number(term.rate));
                        const due=period+"-"+String(Math.min(Number(term.day),Number(end(period).slice(-2)))).padStart(2,"0");
                        tx.create(ref,{kind:"FIXED",sourceId:c.id,name:c.name,department:c.department,typeCode:c.typeCode,period,date:due,amount:split.base,paid:0,government:0,governmentPaid:0,base:split.base,tax:split.tax,taxMode:term.mode,taxSeparate:true,propertyGst:term.propertyGst,landlordStatus:term.landlordStatus,...audit});
            if(split.tax>0)tx.create(charges.doc("lease_tax_"+c.id+"_"+period),{kind:"LEASE_TAX",sourceId:c.id,name:c.name,department:c.department,typeCode:c.typeCode,period,date:due,amount:term.mode==="LANDLORD_GST"?split.tax:0,paid:0,government:split.government,governmentPaid:0,base:split.base,tax:split.tax,taxMode:term.mode,taxSeparate:true,rentChargeId:ref.id,...audit});
                        created++;
                    }
                    const next=new Date(period+"-01T00:00:00Z");
                    next.setUTCMonth(next.getUTCMonth()+1);period=next.toISOString().slice(0,7);
                }
                if(more)break;
            }
            return complete({created,more});
        }
        if(action==="ISSUE_FIXED"){
            const c=await target(plans,input.contractId),period=month(input.period);
            if(period>today().slice(0,7)||c.data.lastMonth&&period>c.data.lastMonth||c.data.revision!==number(input.revision,1))return conflict("Invalid month or contract changed");
            const term=(c.data.terms as Bag[]).filter(t=>String(t.effective)<=period).pop();
            if(!term)return conflict("No contract terms for month");
            const ref=charges.doc("fixed_"+c.ref.id+"_"+period);
            if((await tx.get(ref)).exists)return conflict("Fixed expense already issued");
            const split=leaseSplit(Number(term.amount),String(term.mode),Number(term.rate));
            const due=period+"-"+String(Math.min(Number(term.day),Number(end(period).slice(-2)))).padStart(2,"0");
            tx.create(ref,{kind:"FIXED",sourceId:c.ref.id,name:c.data.name,department:c.data.department,typeCode:c.data.typeCode,period,date:due,amount:split.base,paid:0,government:0,governmentPaid:0,base:split.base,tax:split.tax,taxMode:term.mode,taxSeparate:true,propertyGst:term.propertyGst,landlordStatus:term.landlordStatus,...audit});
            if(split.tax>0)tx.create(charges.doc("lease_tax_"+c.ref.id+"_"+period),{kind:"LEASE_TAX",sourceId:c.ref.id,name:c.data.name,department:c.data.department,typeCode:c.data.typeCode,period,date:due,amount:term.mode==="LANDLORD_GST"?split.tax:0,paid:0,government:split.government,governmentPaid:0,base:split.base,tax:split.tax,taxMode:term.mode,taxSeparate:true,rentChargeId:ref.id,...audit});
            return complete({id:ref.id});
        }
        if(action==="REVERSE_PEOPLE_PAYMENT"){
            const sourceId=uuid(input.sourceId),paymentId=id(input.paymentId),reason=string(input.reason,240,8),d=today();
            await requireEntryOpen(tx,root,d);
            const prior=await tx.get(payments.where("sourceId","==",sourceId).limit(5001));
            if(prior.size>5000)return conflict("Too many payee payments");
            const group=prior.docs.filter(p=>p.get("groupId")===paymentId||p.id===paymentId&&!p.get("groupId"));
            if(!group.length||group.length>200||group.some(p=>p.get("reversedOn")))return conflict("Payment not found or already reversed");
            if (group.some(p => p.get("vendorBatchId"))) return conflict("Reverse this grouped payment from the vendor ledger");
            if (group.some(p => p.get("vendorAdvanceId"))) return conflict("Allocated advances require accountant review");
            if(group.some(p=>p.get("groupId"))&&(group.some(p=>p.get("groupId")!==paymentId||p.get("party")!=="PAYEE"||p.get("groupAmount")!==group[0].get("groupAmount"))||group.reduce((a,p)=>a+number(p.get("amount"),1),0)!==group[0].get("groupAmount")))return conflict("Payment group does not reconcile");
            const chargeIds=[...new Set(group.map(p=>String(p.get("chargeId"))))];
            const bills=await Promise.all(chargeIds.map(cid=>tx.get(charges.doc(cid))));
            const updates=bills.map(c=>{
                if(!c.exists||c.get("sourceId")!==sourceId)return conflict("Charge not found");
                const payee=group.filter(p=>p.get("chargeId")===c.id&&p.get("party")==="PAYEE").reduce((a,p)=>a+number(p.get("amount"),1),0);
                const government=group.filter(p=>p.get("chargeId")===c.id&&p.get("party")==="GOVERNMENT").reduce((a,p)=>a+number(p.get("amount"),1),0);
                const paid=number(c.get("paid"))-payee,governmentPaid=number(c.get("governmentPaid"))-government;
                if(paid<number(c.get("allocated")??0)||governmentPaid<0)return conflict("Payment history does not reconcile");
                return {ref:c.ref,paid,governmentPaid};
            });
            for(const u of updates)tx.update(u.ref,{paid:u.paid,governmentPaid:u.governmentPaid,...edit});
            for(const p of group)tx.update(p.ref,{reversedOn:d,reversalReason:reason,reversedByUid:uid,...edit});
            return complete({id:paymentId,amount:group.reduce((a,p)=>a+number(p.get("amount"),1),0),reversedOn:d,reason});
        }
        if(action==="REVERSE_EMPLOYEE_ADVANCE"){
            const e=await target(employees,input.employeeId),aid=uuid(input.advanceId),reason=string(input.reason,240,8),d=today();
            await requireEntryOpen(tx,root,d);
            const a=await tx.get(advances.doc(aid));
            if(!a.exists||a.get("sourceId")!==e.ref.id||a.get("reversedOn")||a.get("available")!==a.get("amount"))return conflict("Allocated or already reversed advances require accountant review");
            const issued=await tx.get(charges.where("sourceId","==",e.ref.id).limit(1001));
            if(issued.size>1000||issued.docs.some(c=>(c.get("allocations")||[]).some((x:Bag)=>x.id===aid)))return conflict("Allocated advance requires accountant review");
            tx.update(a.ref,{reversedOn:d,reversalReason:reason,reversedByUid:uid,...edit});
            return complete({id:aid,reversedOn:d,reason});
        }
        if(action==="PAY_PEOPLE"){
            const sourceId=uuid(input.sourceId),d=pastDate(input.date),amount=number(input.amount,1),method=string(input.method,30),reference=string(input.reference,120,0);
            if(!methods.includes(method))return fail("Invalid payment method");
            await requireEntryOpen(tx,root,d);
            const [bills,prior]=await Promise.all([tx.get(charges.where("sourceId","==",sourceId).limit(1001)),tx.get(payments.where("sourceId","==",sourceId).limit(5001))]);
            if(bills.size>1000||prior.size>5000)return conflict("Too many payee entries");
            if(reference&&prior.docs.some(p=>p.get("method")===method&&p.get("reference")===reference))return conflict("Reference already recorded");
            await checkSharedReference(sourceId, method, reference);
            const candidates=bills.docs.filter(c=>c.get("kind")!=="LEASE_TAX"&&String(c.get("date"))<=d).sort((a,b)=>String(a.get("date")).localeCompare(String(b.get("date")))||String(a.get("dueDate")||a.get("date")).localeCompare(String(b.get("dueDate")||b.get("date")))||a.id.localeCompare(b.id));
            let remaining=amount;
            const plan:{billId:string;amountPaise:number}[]=[];
            for(const c of candidates){
                const applied=Math.min(remaining,number(c.get("amount"))-number(c.get("paid")));
                if(applied>0){plan.push({billId:c.id,amountPaise:applied});remaining-=applied;}
                if(!remaining)break;
            }
            if(remaining||!plan.length||plan.length>200)return conflict("Payment exceeds available dues or too many invoices");
            if(!Array.isArray(input.allocations)||JSON.stringify(canonical(input.allocations))!==JSON.stringify(canonical(plan)))return conflict("Outstanding bills changed; review again");
            for(const a of plan){
                const c=candidates.find(b=>b.id===a.billId)!;
                tx.update(c.ref,{paid:c.get("paid")+a.amountPaise,...edit});
                tx.create(payments.doc(op+"_"+c.id),{chargeId:c.id,sourceId,name:c.get("name"),party:"PAYEE",amount:a.amountPaise,date:d,method,reference,groupId:op,groupAmount:amount,...audit});
            }
            return complete({id:op,amount,allocations:plan});
        }
        if(action==="PAY"){
            const chargeId=id(input.chargeId),ref=charges.doc(chargeId),snap=await tx.get(ref);
            if(!snap.exists)return conflict("Charge not found");
            const c=snap.data()!,amount=number(input.amount,1),d=pastDate(input.date),method=string(input.method,30),party=string(input.party,20);
            await requireEntryOpen(tx,root,d);
            if(!methods.includes(method)||!["PAYEE","GOVERNMENT"].includes(party)||d<c.period+"-01")return fail("Invalid payment");
            const gov=party==="GOVERNMENT",total=gov?c.government:c.amount,paid=gov?c.governmentPaid:c.paid;
            const reference = string(input.reference, 120, c.kind === "LEASE_TAX" ? 3 : 0);
            if (!gov && c.kind === "FIXED") await checkSharedReference(String(c.sourceId), method, reference);
            if(amount>total-paid)return conflict("Payment exceeds outstanding balance");
            tx.update(ref,{[gov?"governmentPaid":"paid"]:paid+amount,...edit});
            tx.create(payments.doc(op),{chargeId,sourceId:c.sourceId,name:c.name,party,amount,date:d,method,reference,...audit});
            return complete({id:op});
        }
        return fail("Unknown action");
    });
}
export const pmsFinancePeopleServer=onCall({region:"asia-south1",invoker:"public",timeoutSeconds:60},async request=>{
    const project=getApp().options.projectId||process.env.GCLOUD_PROJECT||"";
    if(project!=="booking-register-staging"&&!(project==="demo-booking-register"&&process.env.FUNCTIONS_EMULATOR==="true"))throw new HttpsError("permission-denied","Staging only");
    if(!request.auth)throw new HttpsError("unauthenticated","Sign in again");
    return executePmsPeople(getFirestore(),request.auth.uid,request.data);
});
