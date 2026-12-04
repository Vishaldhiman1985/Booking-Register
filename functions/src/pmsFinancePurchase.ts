import { getApp } from "firebase-admin/app";
import { DocumentData, FieldValue, Firestore, Timestamp, Transaction, getFirestore } from "firebase-admin/firestore";
import { HttpsError, onCall } from "firebase-functions/v2/https";
import { createHash, randomUUID } from "node:crypto";
import { itemMaster, typeCategories, typeGroups } from "./pmsFinanceMaster";
import {linkedPayments, linkedVendorContracts, postVendorAccount, reverseVendorAccount} from "./pmsVendorAccount";

const owners = ["Kitchen", "Housekeeping", "Maintenance", "Bar", "Administration", "Services"] as const;
const units = ["kg","gram","litre","ml","piece","packet","box","bottle","dozen","bag","roll","set","pair","carton","ream"];
const financialDepartments = [...owners, "F&B", "Rooms", "Sales & Marketing", "Shared Operations"];
const MAX_QTY = 1_000_000_000_000; // 1 million units, exact millionths.
const MAX_LINES = 200;
const mandatoryStock=new Set(["HE0201","HE0202","HE0203","HE0204","HE0302","HE0303","HE0402","HE0403","HE0404","HE0405","HE0407","HE0604","HE0605","HE0606","HE0610","HE1708"]);
type Bag = Record<string, unknown>;
type Line = {itemId:string; name:string; unit:string; department:string; quantity:number; stockUnit?:string};
type CatalogRow={kind:string;key:string;value:any;revision:number;used?:boolean};
type CatalogItem={group:string;name:string;unit:string;stockUnit:string;active:boolean};
type OrderLine = Line & {received:number; unavailable:number};
type StockRow = {key:string; itemId:string; name:string; unit:string; department:string; opening:number; received:number; closing:number|null};
type Control = {serial:number; revision:number; firstReceiptMonth:string; startMonth:string; closedThrough:string; opening:Line[]};
const blank = (): Control => ({serial:0,revision:0,firstReceiptMonth:"",startMonth:"",closedThrough:"",opening:[]});
const invalid = (msg:string): never => { throw new HttpsError("invalid-argument",msg); };
const denied = (msg:string): never => { throw new HttpsError("permission-denied",msg); };
const precondition = (msg:string): never => { throw new HttpsError("failed-precondition",msg); };
const stale = (): never => { throw new HttpsError("aborted","Stock/order changed on another device. Refresh and review."); };
function obj(value:unknown):Bag { if (!value || typeof value!=="object" || Array.isArray(value)) return invalid("Invalid fields"); return value as Bag; }
function str(value:unknown,max:number,min=1):string { if(typeof value!=="string"||value.trim().length<min||value.length>max) return invalid("Invalid text field"); return value.trim(); }
function id(value:unknown):string { const v=str(value,150); if(!/^[A-Za-z0-9_-]+$/.test(v))return invalid("Invalid record ID"); return v; }
function operationId(value:unknown):string { const v=str(value,36); if(!/^[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$/.test(v))return invalid("Invalid operation ID");return v; }
function int(value:unknown,min:number,max:number):number { if(typeof value!=="number" || !Number.isSafeInteger(value)||value<min||value>max) return invalid("Invalid quantity or amount");return value; }
function bool(value:unknown):boolean { if(typeof value!=="boolean") return invalid("Choose Yes or No");return value; }
function arr(value:unknown,max=MAX_LINES,min=1):unknown[] { if(!Array.isArray(value)||value.length<min||value.length>max)return invalid("Invalid number of items");return value; }
function unique<T>(values:T[]):T[] { if(new Set(values).size!==values.length)return invalid("Duplicate items");return values; }
function today():string { return new Date(Date.now()+330*60_000).toISOString().slice(0,10); }
function month(value:unknown):string { const v=str(value,7);if(!/^20[2-9][0-9]-(0[1-9]|1[0-2])$/.test(v)||v>today().slice(0,7))return invalid("Invalid month");return v; }
function businessDate(value:unknown):string { const v=str(value,10);const d=new Date(v+"T00:00:00Z");if(!/^20[2-9][0-9]-\d\d-\d\d$/.test(v)||!Number.isFinite(d.getTime())||d.toISOString().slice(0,10)!==v||v>today())return invalid("Invalid business date");return v; }
const timestamp=(date:string)=>Timestamp.fromDate(new Date(date+"T00:00:00Z"));
export function nextMonth(m:string):string { const d=new Date(m+"-01T00:00:00Z");d.setUTCMonth(d.getUTCMonth()+1);return d.toISOString().slice(0,7); }
function monthEnd(m:string):string { return new Date(new Date(nextMonth(m)+"-01T00:00:00Z").getTime()-86400000).toISOString().slice(0,10); }
const family=(u:string)=>["kg","gram"].includes(u)?"kg":["litre","ml"].includes(u)?"litre":u;
const factor=(u:string)=>["kg","litre"].includes(u)?1000:1;
const seedGroups=new Set(Object.values(itemMaster).map(i=>i[0]));
function itemOf(itemId:string,rows:CatalogRow[]=[]):CatalogItem|undefined{
    const seed=Object.prototype.hasOwnProperty.call(itemMaster,itemId)?itemMaster[itemId]:undefined;
    const v=rows.find(r=>r.kind==="ITEM"&&r.key===itemId)?.value;
    if(v)return {group:v.group,name:v.name,unit:v.stockUnit,stockUnit:v.stockUnit,active:v.active};
    return seed?{group:seed[0],name:seed[1],unit:seed[2],stockUnit:seed[3],active:true}:undefined;
}
function activeGroup(group:string,rows:CatalogRow[]){const v=rows.find(r=>r.kind==="GROUP"&&r.key===group)?.value;return v?v.active===true:seedGroups.has(group);}
function groupsOf(type:string,rows:CatalogRow[]){return (rows.find(r=>r.kind==="TYPE"&&r.key===type)?.value.groups??typeGroups[type]??[]) as string[];}
function tracks(type:string,rows:CatalogRow[]){return (rows.find(r=>r.kind==="TYPE"&&r.key===type)?.value.stockable??mandatoryStock.has(type))===true;}
export async function isStockTrackedExpense(tx: Transaction, root: FirebaseFirestore.DocumentReference, type: string) {
    const hotel = root.parent.parent!;
    const override = await tx.get(hotel.collection("financeCatalogDefaults").doc("TYPE_" + type));
    const stockable = override.get("value.stockable");
    return typeof stockable === "boolean" ? stockable : tracks(type, []);
}
function historicalTracks(b:FirebaseFirestore.DocumentSnapshot){return (b.get("stockTracked")??mandatoryStock.has(b.get("typeCode")))===true;}
function canUse(type:string,itemId:string,rows:CatalogRow[]=[],snapshotGroups?:string[]):boolean {
    const x=itemOf(itemId,rows);
    if(!x||x.unit==="service"||!(snapshotGroups??groupsOf(type,rows)).includes(x.group))return false;
    if(["HE0604","HE0605","HE0606","HE0610"].includes(type)) {
        if(x.group==="garden")return ["master_1126","master_1127"].includes(itemId)&&["HE0606","HE0610"].includes(type);
        if(x.group==="fuel")return type==="HE0604"?!["fuel_diesel","fuel_coal"].includes(itemId):type==="HE0605"?!["fuel_lpg_refill","fuel_coal"].includes(itemId):true;
    }
    return true;
}
function physicalLines(value:unknown,type?:string,allowEmpty=false,rows:CatalogRow[]=[],snapshotGroups?:string[]):Line[] {
    const result=arr(value,MAX_LINES,allowEmpty?0:1).map(raw=>{
        const a=obj(raw), itemId=id(a.itemId), item=itemOf(itemId,rows);
        if(!item||item.unit==="service"||(!snapshotGroups&&(!item.active||!activeGroup(item.group,rows)))||(type&&!canUse(type,itemId,rows,snapshotGroups)))return invalid("Item not available for this expense type");
        const unit=str(a.unit,15), department=str(a.department,24);
        if(!units.includes(unit)||!owners.includes(department as typeof owners[number]))return invalid("Select a physical unit and owning department");
        const quantity=int(a.quantity,1,MAX_QTY);
        if(type&&quantity%1000!==0)return invalid("Use at most three decimal places for purchases");
        return {itemId,name:item.name,unit,department,quantity,...(!Object.prototype.hasOwnProperty.call(itemMaster,itemId)?{stockUnit:item.stockUnit}:{})};
    });
    unique(result.map(x=>x.itemId+"|"+x.department+"|"+x.unit));
    if(type)unique(result.map(x=>x.itemId));
    return result;
}
export function normalizeLine(line:Line):Line {
    const target=line.stockUnit??itemMaster[line.itemId]?.[3]??line.unit;
    const unit=family(line.unit)===family(target)?target:line.unit;
    const quantity=line.quantity*factor(line.unit)/factor(unit);
    if(!Number.isSafeInteger(quantity)||quantity<0)return invalid("Quantity cannot be converted exactly");
    return {...line,unit,quantity};
}
const key=(x:Line)=>x.department+"|"+x.itemId+"|"+x.unit;
export function stockRows(opening:Line[],received:Line[]):StockRow[] {
    const rows=new Map<string,StockRow>();
    for(const [lines,column] of [[opening,"opening"],[received,"received"]] as const){
        for(const raw of lines){
            const l=normalizeLine(raw), k=key(l);
            if(!l.quantity)continue;
            const r=rows.get(k)||{key:k,itemId:l.itemId,name:l.name,unit:l.unit,department:l.department,opening:0,received:0,closing:null};
            r[column]+=l.quantity;
            if(!Number.isSafeInteger(r[column])||!Number.isSafeInteger(r.opening+r.received))return invalid("Stock quantity too large");
            rows.set(k,r);
        }
    }
    return [...rows.values()].sort((a,b)=>a.department.localeCompare(b.department)||a.name.localeCompare(b.name)||a.unit.localeCompare(b.unit));
}
export function completeCounts(rows:StockRow[],raw:unknown,complete:boolean):StockRow[] {
    const counts=new Map(arr(raw,3000,0).map(v=>{const r=obj(v);return [str(r.key,180),int(r.quantity,0,Number.MAX_SAFE_INTEGER)] as const;}));
    if(counts.size!==(raw as unknown[]).length)return invalid("Duplicate closing item");
    if([...counts.keys()].some(k=>!rows.some(r=>r.key===k)))return invalid("Unexpected closing item");
    return rows.map(r=>{
        const c=counts.get(r.key);
        if(c===undefined){if(complete)return invalid("Count all items, including zero: "+r.name);return r;}
        if(c>r.opening+r.received)return invalid("Closing exceeds available stock: "+r.name);
        return {...r,closing:c};
    });
}
/** Original V22 costing aggregates departments only when the physical unit is identical. */
export function valuationLines(rows:StockRow[]) {
    const items=new Map<string,StockRow>();
    for(const row of rows) {
        if(row.closing===null)return precondition("Approve physical stock first");
        const previous=items.get(row.itemId);
        if(previous&&(previous.unit!==row.unit||previous.name!==row.name))return precondition("Item name/unit mismatch: "+row.name);
        if(previous){
            for(const field of ["opening","received","closing"] as const)previous[field]=int((previous[field]??0)+(row[field]??0),0,Number.MAX_SAFE_INTEGER);
            int(previous.opening+previous.received,0,Number.MAX_SAFE_INTEGER);
        }else items.set(row.itemId,{...row});
    }
    return [...items.values()].sort((a,b)=>a.itemId.localeCompare(b.itemId));
}
export function stockCostEvidence(row:StockRow,raw:unknown){
    const data=obj(raw);
    const openingUnitPaise=data.openingUnitPaise==null?null:int(data.openingUnitPaise,1,1_000_000_000_000);
    const receivedUnitPaise=data.receivedUnitPaise==null?null:int(data.receivedUnitPaise,1,1_000_000_000_000);
    const openingReference=str(data.openingReference,160,row.opening>0?5:0);
    const receivedReference=str(data.receivedReference,160,row.received>0?5:0);
    if(row.opening>0&&openingUnitPaise===null||row.received>0&&receivedUnitPaise===null)return invalid("Unit cost evidence required");
    const scale=1000000n,available=BigInt(row.opening)+BigInt(row.received),ending=BigInt(row.closing??0);
    if(ending>available)return invalid("Closing exceeds available quantity");
    const round=(n:bigint,d:bigint)=>(n*2n+d)/(d*2n);
    const opening=BigInt(row.opening)*BigInt(openingUnitPaise??0),received=BigInt(row.received)*BigInt(receivedUnitPaise??0);
    const total=round(opening,scale)+round(received,scale);
    if(total>9223372036854775807n)return invalid("Stock valuation exceeds monetary limits");
    return {openingUnitPaise,receivedUnitPaise,openingReference,receivedReference};
}
export function receiveLines(lines:OrderLine[],raw:unknown,first:boolean):{lines:OrderLine[];received:Line[];status:string} {
    const updates=arr(raw,MAX_LINES,0).map(x=>{const o=obj(x);return {itemId:id(o.itemId),received:int(o.received,0,MAX_QTY),unavailable:bool(o.unavailable)};});
    unique(updates.map(x=>x.itemId));
    if(updates.some(x=>!lines.some(l=>l.itemId===x.itemId)))return invalid("Unknown order item");
    const received:Line[]=[];
    let changed=false;
    const next=lines.map(l=>{
        const x=updates.find(a=>a.itemId===l.itemId);
        if(!x)return l;
        const left=l.quantity-l.received-l.unavailable;
        if(left<=0||x.received>left||x.received%1000||first&&x.unavailable)return invalid("Quantity exceeds outstanding or invalid unavailable selection");
        const unavailable=x.unavailable?left-x.received:0;
        if(x.received>0){received.push({itemId:l.itemId,name:l.name,unit:l.unit,department:l.department,quantity:x.received,...(l.stockUnit?{stockUnit:l.stockUnit}:{})});changed=true;}
        if(unavailable>0)changed=true;
        return {...l,received:l.received+x.received,unavailable:l.unavailable+unavailable};
    });
    if(!first&&!changed)return invalid("Record received or unavailable items");
    const done=next.every(l=>l.received+l.unavailable===l.quantity);
    return {lines:next,received,status:done?(next.some(l=>l.received>0)?"PENDING_INVOICE":"CANCELLED"):"SHORT_DELIVERY"};
}
function canonical(v:unknown):unknown { if(Array.isArray(v))return v.map(canonical);if(v&&typeof v==="object")return Object.fromEntries(Object.entries(v).sort(([a],[b])=>a.localeCompare(b)).map(([k,x])=>[k,canonical(x)]));return v; }
function controlOf(data:DocumentData|undefined):Control {
    if(!data)return blank();
    return {serial:data.serial||0,revision:data.revision||0,firstReceiptMonth:data.firstReceiptMonth||"",startMonth:data.startMonth||"",closedThrough:data.closedThrough||"",opening:data.opening||[]};
}
function openMonth(c:Control,m:string) {
    if(c.closedThrough&&m<=c.closedThrough)return precondition("Stock month is closed");
    if(c.startMonth&&m<c.startMonth)return precondition("Receipt predates initial opening stock");
}
function scopeFields(hotel:string,property:string){return {hotelRemoteId:hotel,propertyKey:property};}
function minMonth(...values:string[]):string {return values.filter(Boolean).sort()[0]||"";}
export async function checkedScope(tx:Transaction,db:Firestore,uid:string,hotel:string,property:string){
    const a=db.collection("hotelAccounts").doc(hotel), h=db.collection("hotels").doc(hotel);
    const [account,member,hotelDoc]=await Promise.all([tx.get(a),tx.get(a.collection("members").doc(uid)),tx.get(h)]);
    if(!hotelDoc.exists||!member.exists||member.get("active")!==true||!["OWNER","MANAGER"].includes(member.get("role")))return denied("Only an active owner or manager may use Finance");
    if(!account.exists||!["ACTIVE","TRIALING"].includes(account.get("status"))||!(account.get("accessUntil") instanceof Timestamp)||account.get("accessUntil").toMillis()<=Date.now())return denied("Subscription is not active");
    if(property==="__MAIN_PROPERTY__"){
        const properties=await tx.get(h.collection("managedProperties"));
        if(properties.docs.some(d=>d.get("isDeleted")!==true))return denied("Select an actual managed property");
    }else{
        const p=await tx.get(h.collection("managedProperties").doc(property));
        if(!p.exists||p.get("hotelRemoteId")!==hotel||p.get("isDeleted")===true)return denied("Property unavailable");
    }
    return h.collection("financeProperties").doc(property);
}
export async function requireEntryOpen(tx:Transaction,root:FirebaseFirestore.DocumentReference,date:string){
    const key=date.slice(0,4)+"_"+Number(date.slice(5,7));
    const lock=await tx.get(root.collection("financeEntryLocks").doc(key));
    if(lock.get("locked")===true)return precondition("Month provisionally locked for dated entries; reopen with a reason");
}
function invoiceFields(raw:unknown,order:DocumentData,dateLimit:string) {
    const data=obj(raw), date=businessDate(data.date), amount=int(data.amount,1,100_000_000_000), gst=bool(data.gst);
    if(date<order.date||date>dateLimit)return invalid("Invoice date must be on/after order date");
    return {date,amount,gst,note:str(data.note,240,0)};
}

/** Staging-only authenticated transaction handler. No client writes to orders, receipts or counts. */
export async function executePmsFinance(db:Firestore,uid:string,data:unknown):Promise<unknown>{
    const input=obj(data),hotel=id(input.hotelId),property=id(input.propertyKey),action=str(input.action,30);
    const read=["PREVIEW","VALUATION","TAX_LIST","TAX_HISTORY","BRIDGE_LIST","AUDIT_REVIEW_LIST","RULE_LIST","ORDER_HISTORY","CATALOG_DEFAULTS","VISIBILITY_LIST"].includes(action);
    const op=read?"":operationId(input.operationId);
    const hash=read?"":createHash("sha256").update(JSON.stringify(canonical(input))).digest("hex");
    return db.runTransaction(async tx=>{
        const root=await checkedScope(tx,db,uid,hotel,property), scope=scopeFields(hotel,property);
        const controlRef=root.collection("stockControl").doc("main"), opRef=root.collection("purchaseOperations").doc(op||"preview");
        const c=controlOf((await tx.get(controlRef)).data());
        if(!read){
            const existing=await tx.get(opRef);
            if(existing.exists){if(existing.get("hash")!==hash||existing.get("uid")!==uid)return precondition("Operation ID reused");return existing.get("result");}
        }
        const stamp=FieldValue.serverTimestamp();
        const syncControl=(revisionChange:boolean)=>tx.set(controlRef,{...scope,...c,revision:c.revision+(revisionChange?1:0),closedEnd:c.closedThrough?timestamp(monthEnd(c.closedThrough)):timestamp("1970-01-01"),startDate:c.startMonth?timestamp(c.startMonth+"-01"):timestamp("1970-01-01"),updatedAt:stamp});
        const finish=(result:Bag)=>{tx.create(opRef,{...scope,hash,uid,result,createdAt:stamp});return result;};
        if(action==="VISIBILITY_LIST"||action==="VISIBILITY_SAVE"){
            const prefs=root.collection("expenseVisibility");
            if(action==="VISIBILITY_LIST"){
                const docs=await tx.get(prefs.limit(18));
                return {entries:docs.docs.map(d=>({category:d.id,visible:d.get("visible"),types:d.get("types"),revision:d.get("revision")}))};
            }
            const category=str(input.category,4);
            if(!/^HC(0[2-9]|1[0-8])$/.test(category))return invalid("Invalid expense category");
            const visible=bool(input.visible),types=obj(input.types);
            if(Object.keys(types).some(t=>!/^HE[0-9]{4}$/.test(t)||typeCategories[t]!==category||typeof types[t]!=="boolean"))return invalid("Invalid expense visibility");
            const ref=prefs.doc(category),prior=await tx.get(ref),revision=prior.get("revision")??0;
            if(revision!==int(input.revision,0,999999999))return stale();
            tx.set(ref,{...scope,visible,types,revision:revision+1,updatedByUid:uid,updatedAt:stamp});
            return finish({category,revision:revision+1});
        }
        const settings=db.collection("hotels").doc(hotel).collection("financeCatalogDefaults");
        const needsCatalog=["CATALOG_DEFAULTS","CATALOG_DEFAULT_SAVE","CREATE_STOCK_BILL","CREATE_MANUAL_EXPENSE","PLACE","SAVE_ORDER_DRAFT","DIRECT_STOCK","INITIAL","AMEND_OPENING","EDIT_MANUAL_BILL"].includes(action);
        const catalogDocs=needsCatalog?await tx.get(settings.limit(3001)):null;
        if(catalogDocs&&catalogDocs.size>3000)return precondition("Catalog limit reached");
        const catalogRows:CatalogRow[]=catalogDocs?.docs.map(d=>d.data() as CatalogRow)??[];
        const markUsed=(lines:Line[])=>{
            for(const itemId of new Set(lines.map(l=>l.itemId))){
                const item=catalogRows.find(r=>r.kind==="ITEM"&&r.key===itemId);
                if(item&&!item.used)tx.update(settings.doc("ITEM_"+itemId),{used:true});
            }
        };
        // All catalog writes go through this authenticated, hotel-scoped operation.
        if(action==="CATALOG_DEFAULTS"||action==="CATALOG_DEFAULT_SAVE"){
            if(action==="CATALOG_DEFAULTS")return {entries:catalogDocs!.docs.map(d=>({id:d.id,kind:d.get("kind"),key:d.get("key"),value:d.get("value"),revision:d.get("revision"),used:d.get("used")===true}))};
            const kind=str(input.kind,20),key=id(input.key),reason=str(input.reason,240,3);
            const ref=settings.doc(kind+"_"+key),prior=await tx.get(ref),revision=prior.get("revision")??0;
            if(revision!==int(input.revision,0,999999999))return stale();
            let value:unknown;
            if(kind==="DEPARTMENT"){
                value=str(input.value,30);
                if(!/^HE[0-9]{4}$/.test(key)||!typeCategories[key]||!financialDepartments.includes(value as string))return invalid("Invalid expense or department");
            }else if(kind==="PURCHASE_UNIT"){
                value=str(input.value,30);
                const item=itemOf(key,catalogRows);
                if(!item||!((item.unit==="service"&&value==="service")||(item.unit!=="service"&&units.includes(value as string))))return invalid("Invalid purchase unit");
            }else if(kind==="TYPE"){
                const v=obj(input.value),stockable=bool(v.stockable),groups=unique(arr(v.groups,100,0).map(id));
                if(!/^HE[0-9]{4}$/.test(key)||!typeCategories[key]||groups.some(g=>!activeGroup(g,catalogRows))||stockable&&!groups.length)return invalid("Select valid linked groups");
                value={stockable,groups};
            }else if(kind==="GROUP"){
                const v=obj(input.value),name=str(v.name,120,2),active=bool(v.active);
                if(!seedGroups.has(key)&&!/^custom_[a-f0-9-]{36}$/.test(key))return invalid("Invalid group ID");
                if(!active&&Object.keys(typeCategories).some(t=>tracks(t,catalogRows)&&groupsOf(t,catalogRows).includes(key)&&!groupsOf(t,catalogRows).some(g=>g!==key&&activeGroup(g,catalogRows))))return precondition("Relink stock-tracked types before archiving the final group");
                value={name,active};
            }else if(kind==="ITEM"){
                const v=obj(input.value),name=str(v.name,120,2),group=id(v.group),stockUnit=str(v.stockUnit,15),active=bool(v.active);
                const aliases=unique(arr(v.aliases,30,0).map(x=>str(x,80)));
                const seed=Object.prototype.hasOwnProperty.call(itemMaster,key)?itemMaster[key]:undefined,old=itemOf(key,catalogRows);
                if(!seed&&!/^custom_[a-f0-9-]{36}$/.test(key)||!activeGroup(group,catalogRows)&&active||![...units,"service"].includes(stockUnit))return invalid("Invalid item settings");
                if(old&&(seed||prior.get("used")===true)&&(old.name!==name||old.stockUnit!==stockUnit||old.group!==group))return precondition("Used or seeded item name, group and stock unit are protected");
                const purchasePref=catalogRows.find(r=>r.kind==="PURCHASE_UNIT"&&r.key===key)?.value;
                if(purchasePref&&(purchasePref==="service")!==(stockUnit==="service"))return precondition("Update the purchase-unit preference before changing service classification");
                value={name,group,stockUnit,active,aliases};
            }else return invalid("Unknown catalog preference");
            const used=prior.get("used")===true;
            tx.set(ref,{kind,key,value,revision:revision+1,used,updatedAt:stamp,updatedByUid:uid});
            tx.create(ref.collection("history").doc(op),{kind,key,before:prior.get("value")??null,after:value,revision:revision+1,reason,propertyKey:property,uid,recordedAt:stamp});
            return finish({kind,key,value,revision:revision+1});
        }
        // Original pending CA review workflow. This never changes a catalog or posting rule.
        if(action==="RULE_LIST"||action==="RULE_SUBMIT"){
            const proposals=root.collection("accountingRuleProposals");
            if(action==="RULE_LIST"){
                const rows=await tx.get(proposals.orderBy("submittedAt","desc").limit(40));
                return {proposals:rows.docs.map(d=>({id:d.id,...d.data(),submittedAt:d.get("submittedAt")?.toMillis()??0}))};
            }
            const typeCode=str(input.typeCode,12),ruleKind=str(input.ruleKind,24);
            if(!typeCategories[typeCode]&&!["HE0101", "HE0102", "HE0103", "HE0104", "HE0105", "HE0106", "HE0107", "HE0108", "HE0109", "HE0110", "HE0111", "HE0112", "HE0113"].includes(typeCode))return invalid("Invalid expense type code");
            if(!["LEDGER_MAPPING","TAX_POLICY_NOTE"].includes(ruleKind)||input.status!=="PENDING_CA_REVIEW")return invalid("Only pending proposals are allowed");
            const previousMappingHint=str(input.previousMappingHint,240,0),proposedValue=str(input.proposedValue,160,3),proposedGroup=str(input.proposedGroup,100,2);
            const effectiveFrom=str(input.effectiveFrom,10),day=new Date(effectiveFrom+"T00:00:00Z");
            if(!/^\d{4}-\d{2}-\d{2}$/.test(effectiveFrom)||!Number.isFinite(day.getTime())||day.toISOString().slice(0,10)!==effectiveFrom||day.getUTCFullYear()<2020||day.getUTCFullYear()>2100)return invalid("Invalid effective date");
            const sourceReference=str(input.sourceReference,240,5),reason=str(input.reason,240,8);
            const counter=root.collection("accountingRuleRevisions").doc(typeCode+"_"+ruleKind),prior=await tx.get(counter);
            const revisionNumber=int((prior.get("revisionNumber")??0)+1,1,999999999);
            const record={...scope,typeCode,ruleKind,previousMappingHint,proposedValue,proposedGroup,effectiveFrom,sourceReference,reason,status:"PENDING_CA_REVIEW",revisionNumber,submittedAt:stamp,submittedByUid:uid};
            tx.create(proposals.doc(op),record);
            tx.set(counter,{revisionNumber});
            return finish({id:op,revisionNumber,eventType:"SUBMITTED"});
        }
        // V24 provisional review receipt, not an approval, lock or final close.
        if(action==="AUDIT_REVIEW_LIST"||action==="AUDIT_RECORD"){
            const period=month(input.month),reviewRef=root.collection("auditReviewReceipts");
            const lock=await tx.get(root.collection("financeEntryLocks").doc(period.slice(0,4)+"_"+Number(period.slice(5,7))));
            const sourceRows:unknown[]=[];
            const serialize=(v:unknown):unknown=>{
                if(v instanceof Timestamp)return v.toMillis();
                if(Array.isArray(v))return v.map(serialize);
                if(v&&typeof v==="object")return Object.fromEntries(Object.entries(v).sort(([a],[b])=>a.localeCompare(b)).map(([k,x])=>[k,serialize(x)]));
                return v;
            };
            const day=(v:unknown)=>v instanceof Timestamp?v.toDate().toISOString().slice(0,10):typeof v==="string"?v:"";
            for(const name of ["bills","payments","vendorAdvances","peopleCharges","peoplePayments","peopleAdvances","taxEvidence","costCenterAssignments","stockReceipts","orders"]){
                const docs=await tx.get(root.collection(name).limit(5001));
                if(docs.size>5000)return precondition("Too many audit records");
                for(const d of docs.docs){
                    const row=d.data();
                    if(row.period===period||row.month===period||day(row.date).slice(0,7)===period||day(row.reversedOn).slice(0,7)===period)sourceRows.push([name,d.id,serialize(row)]);
                }
            }
            const approved=await tx.get(root.collection("stockMonths").doc(period));
            if(approved.exists){
                sourceRows.push(["stockMonth",period,serialize(approved.data())]);
                const costs=await tx.get(approved.ref.collection("costEvidence").limit(3001));
                if(costs.size>3000)return precondition("Too many stock cost entries");
                for(const d of costs.docs)sourceRows.push(["costEvidence",d.id,serialize(d.data())]);
            }
            sourceRows.sort((a,b)=>JSON.stringify(a).localeCompare(JSON.stringify(b)));
            const token=createHash("sha256").update(JSON.stringify([period,lock.get("locked")===true,sourceRows])).digest("hex");
            if(action==="AUDIT_REVIEW_LIST"){
                const docs=await tx.get(reviewRef.where("month","==",period).limit(10001));
                if(docs.size>10000)return precondition("Review history limit reached");
                return {token,locked:lock.get("locked")===true,reviews:docs.docs.map(d=>({fingerprint:d.get("fingerprint"),token:d.get("token"),reviewer:d.get("reviewer"),note:d.get("note"),blockers:d.get("blockers"),reviews:d.get("reviews"),recordedAt:d.get("recordedAt")?.toMillis()??0})).sort((a,b)=>b.recordedAt-a.recordedAt)};
            }
            if(input.token!==token)return precondition("Source records changed; reopen the audit review");
            const fingerprint=str(input.fingerprint,64),reviewer=str(input.reviewer,80,2),note=str(input.note,500,12);
            if(!/^[0-9a-f]{64}$/.test(fingerprint))return invalid("Report fingerprint missing");
            const blockers=int(input.blockers,0,100000),reviews=int(input.reviews,0,100000);
            const prior=await tx.get(reviewRef.where("month","==",period).limit(10000));
            if(prior.size>=10000)return precondition("Review history limit reached");
            tx.create(reviewRef.doc(op),{...scope,month:period,token,fingerprint,reviewer,note,blockers,reviews,recordedAt:stamp,uid,reviewScope:"PROVISIONAL_REVIEW_ONLY_NOT_FINAL_CLOSE"});
            return finish({month:period,fingerprint,token});
        }
        // V23 evidence-only cost-center assignments. No payable or cash mutation.
        if(action==="BRIDGE_LIST"||action==="BRIDGE_SAVE"){
            const period=month(input.month),splits=root.collection("costCenterAssignments");
            const lock=await tx.get(root.collection("financeEntryLocks").doc(period.slice(0,4)+"_"+Number(period.slice(5,7))));
            if(action==="BRIDGE_LIST"){
                const docs=await tx.get(splits.where("month","==",period).limit(5001));
                if(docs.size>5000)return precondition("Too many cost allocations");
                return {locked:lock.get("locked")===true,assignments:docs.docs.map(d=>({sourceKey:d.get("sourceKey"),amountPaise:d.get("amountPaise"),roomsBps:d.get("roomsBps"),kitchenBps:d.get("kitchenBps"),servicesBps:d.get("servicesBps")}))};
            }
            if(lock.get("locked")===true)return precondition("Month provisionally locked");
            const sourceKey=str(input.sourceKey,200),amountPaise=int(input.amountPaise,1,Number.MAX_SAFE_INTEGER);
            const [kind,source,value]=sourceKey.split(":");
            if(kind==="bill"&&["vendor","charge"].includes(source)&&value){
                const bill=await tx.get(root.collection(source==="vendor"?"bills":"peopleCharges").doc(id(value)));
                if(!bill.exists||bill.get("discarded")===true)return precondition("Source bill unavailable");
                const date=bill.get("date"),billMonth=source==="vendor"?date.toDate().toISOString().slice(0,7):bill.get("period");
                const inventory=source==="vendor"&&(String(bill.get("notes")??"").startsWith("Purchase Order · ")||historicalTracks(bill)&&bill.get("stockPending")===false);
                const current=source==="vendor"?bill.get("amountPaise"):bill.get("kind")==="LEASE_TAX"?0:bill.get("kind")==="FIXED"&&bill.get("taxMode")==="LANDLORD_GST"&&bill.get("taxSeparate")!==true?(bill.get("base")??bill.get("amount")):bill.get("amount");
                if(billMonth!==period||inventory||current!==amountPaise)return precondition("Cost source changed or is inventory; refresh");
            }else if(kind==="stock"&&source&&!value){
                const approved=await tx.get(root.collection("stockMonths").doc(period));
                if(!approved.exists)return precondition("Approve stock before allocation");
                const rows=approved.get("rows") as StockRow[];
                const receiptDocs=await tx.get(root.collection("stockReceipts").where("month","==",period).limit(5001));
                if(receiptDocs.size>5000)return precondition("Too many stock receipts");
                const ids=receiptDocs.docs.map(d=>d.id).sort(),recorded=approved.get("receiptIds") as string[]|undefined;
                const fresh=stockRows(rows.filter(r=>r.opening>0).map(r=>({itemId:r.itemId,name:r.name,unit:r.unit,department:r.department,quantity:r.opening})),receiptDocs.docs.flatMap(d=>d.get("lines") as Line[]));
                if(recorded&&JSON.stringify(recorded)!==JSON.stringify(ids)||fresh.length!==rows.length||fresh.some(r=>!rows.some(b=>b.key===r.key&&b.opening===r.opening&&b.received===r.received)))return precondition("Stock receipts changed");
                const fingerprint=createHash("sha256").update(JSON.stringify([period,approved.get("approvedAt")?.toMillis(),rows,ids])).digest("hex");
                const items=valuationLines(rows),costs=await tx.get(approved.ref.collection("costEvidence").limit(3001));
                if(costs.size>3000||items.some(r=>costs.docs.find(d=>d.id===r.itemId)?.get("fingerprint")!==fingerprint))return precondition("Complete stock cost evidence first");
                const row=items.find(r=>r.itemId===source),evidence=costs.docs.find(d=>d.id===source);
                if(!row||!evidence)return precondition("Stock item unavailable");
                const rate=stockCostEvidence(row,evidence.data()),scale=1000000n,available=BigInt(row.opening)+BigInt(row.received);
                const opening=BigInt(row.opening)*BigInt(rate.openingUnitPaise??0),received=BigInt(row.received)*BigInt(rate.receivedUnitPaise??0);
                const round=(n:bigint,d:bigint)=>(n*2n+d)/(d*2n);
                const total=round(opening,scale)+round(received,scale);
                // Match original 12-place HALF_UP quotient then paise rounding.
                const precision=1000000000000n;
                const closing=available===0n?0n:round(round((opening+received)*BigInt(row.closing??0)*precision,available*scale),precision);
                const consumption=total-(closing>total?total:closing);
                if(consumption!==BigInt(amountPaise))return precondition("Stock consumed value changed; refresh");
            }else return invalid("Unknown allocation source");
            const roomsBps=int(input.roomsBps,0,10000),kitchenBps=int(input.kitchenBps,0,10000),servicesBps=int(input.servicesBps,0,10000),reason=str(input.reason,240,8);
            if(roomsBps+kitchenBps+servicesBps!==10000)return invalid("Cost allocation must total 100.00%");
            const ref=splits.doc(createHash("sha256").update(JSON.stringify([period,sourceKey])).digest("hex")),previous=await tx.get(ref);
            const after={...scope,month:period,sourceKey,amountPaise,roomsBps,kitchenBps,servicesBps};
            tx.set(ref,{...after,updatedAt:stamp,updatedByUid:uid});
            return finish({sourceKey,reason,before:previous.data()??null,after});
        }
        // V21 documentary register, distinct from rent tax, bills and cash ledgers.
        if(action.startsWith("TAX_")){
            const evidence=root.collection("taxEvidence");
            const payable=["OUTPUT_GST","TDS_WITHHELD","TCS_COLLECTED"];
            if(action==="TAX_LIST"){
                const period=month(input.month),docs=await tx.get(evidence.where("period","==",period).limit(3001));
                if(docs.size>3000)return precondition("Too many tax documents");
                return {entries:docs.docs.map(d=>({id:d.id,...d.data(),createdAt:d.get("createdAt")?.toMillis()??0})).sort((a,b)=>b.createdAt-a.createdAt)};
            }
            if(action==="TAX_ADD"){
                const kind=str(input.kind,25),date=businessDate(input.date),period=date.slice(0,7);
                if(![...payable,"INPUT_GST","TCS_CREDIT"].includes(kind))return invalid("Invalid tax evidence kind");
                const documentRef=str(input.documentRef,100,3),party=str(input.party,100,2),propertyLabel=str(input.propertyLabel,100,2);
                const amountPaise=int(input.amountPaise,1,100_000_000_000),gstin=str(input.gstin,15,0).toUpperCase();
                if(gstin&&!/^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$/.test(gstin))return invalid("Invalid GSTIN");
                const section=str(input.section,30,["TDS_WITHHELD","TCS_COLLECTED","TCS_CREDIT"].includes(kind)?2:0),note=str(input.note,500,0);
                await requireEntryOpen(tx,root,date);
                const key=createHash("sha256").update(JSON.stringify([period,kind,documentRef])).digest("hex"),ref=evidence.doc(key);
                if((await tx.get(ref)).exists)return precondition("Document already recorded in this property, month and kind");
                tx.create(ref,{...scope,kind,period,date,documentRef,party,propertyLabel,amountPaise,gstin,section,note,settledPaise:0,cancelled:false,createdAt:stamp,createdByUid:uid});
                tx.create(ref.collection("audit").doc(op),{action:"EVIDENCE_ADDED",detail:kind+" | "+documentRef+" | "+amountPaise+" paise",at:stamp,uid});
                return finish({id:key});
            }
            const ref=evidence.doc(id(input.entryId)),entry=await tx.get(ref);
            if(!entry.exists)return precondition("Tax document not found");
            const settlements=ref.collection("settlements"),audit=ref.collection("audit");
            if(action==="TAX_HISTORY"){
                const [payments,history]=await Promise.all([tx.get(settlements.limit(3001)),tx.get(audit.limit(6001))]);
                if(payments.size>3000||history.size>6000)return precondition("Too many tax history rows");
                return {settlements:payments.docs.map(d=>({id:d.id,...d.data(),createdAt:d.get("createdAt")?.toMillis()??0})).sort((a,b)=>b.createdAt-a.createdAt),
                    history:history.docs.map(d=>({action:d.get("action"),detail:d.get("detail"),at:d.get("at")?.toMillis()??0})).sort((a,b)=>b.at-a.at)};
            }
            const paid=int(entry.get("settledPaise"),0,100_000_000_000),amount=int(entry.get("amountPaise"),1,100_000_000_000);
            if(action==="TAX_SETTLE"){
                if(entry.get("cancelled")===true||!payable.includes(entry.get("kind")))return precondition("Only active payable evidence can be settled");
                const date=businessDate(input.date),method=str(input.method,40,2),reference=str(input.reference,100,3),value=int(input.amountPaise,1,100_000_000_000);
                if(value>amount-paid)return invalid("Payment exceeds outstanding declared liability");
                await requireEntryOpen(tx,root,date);
                const key=createHash("sha256").update(JSON.stringify([method,reference])).digest("hex"),payment=settlements.doc(key);
                if((await tx.get(payment)).exists)return precondition("Settlement reference already recorded");
                tx.create(payment,{date,method,reference,amountPaise:value,voided:false,createdAt:stamp,createdByUid:uid});
                tx.update(ref,{settledPaise:paid+value});
                tx.create(audit.doc(op),{action:"SETTLEMENT_RECORDED",detail:date+" | "+value+" paise | "+method+" | "+reference,at:stamp,uid});
                return finish({id:key});
            }
            const reason=str(input.reason,240,8);
            if(action==="TAX_CANCEL"){
                if(entry.get("cancelled")===true||paid!==0)return precondition("Void recorded settlements before cancelling active evidence");
                await requireEntryOpen(tx,root,entry.get("date"));
                tx.update(ref,{cancelled:true});
                tx.create(audit.doc(op),{action:"EVIDENCE_CANCELLED",detail:reason,at:stamp,uid});
                return finish({id:ref.id});
            }
            if(action==="TAX_VOID"){
                const payment=settlements.doc(id(input.settlementId)),record=await tx.get(payment);
                if(!record.exists||record.get("voided")===true)return precondition("Settlement not found or already voided");
                await requireEntryOpen(tx,root,record.get("date"));
                const value=int(record.get("amountPaise"),1,paid);
                tx.update(payment,{voided:true});tx.update(ref,{settledPaise:paid-value});
                tx.create(audit.doc(op),{action:"SETTLEMENT_VOIDED",detail:"Settlement "+payment.id+" | "+reason,at:stamp,uid});
                return finish({id:payment.id});
            }
            return invalid("Unknown tax evidence action");
        }
        const orders=root.collection("orders"), bills=root.collection("bills"), receipts=root.collection("stockReceipts"), months=root.collection("stockMonths"), drafts=root.collection("stockDrafts");
        const pending=async(m:string)=>(await tx.get(bills.where("stockPending","==",true))).docs.filter(d=>{
            const date=d.get("date") as Timestamp;return date.toDate().toISOString().slice(0,7)<=m;
        });
        const addReceipt=(lines:Line[],date:string,source:string,sourceId:string)=>{
            if(!lines.length)return;
            const m=date.slice(0,7);openMonth(c,m);
            c.firstReceiptMonth=minMonth(c.firstReceiptMonth,m);
            tx.create(receipts.doc(op),{...scope,date,month:m,source,sourceId,lines,createdAt:stamp,createdByUid:uid});
        };
        const billForOrder=(order:DocumentData,orderId:string,inv:ReturnType<typeof invoiceFields>)=>{
            tx.create(bills.doc(orderId),{...scope,vendorId:order.vendorId,vendorName:order.vendorName,
                categoryCode:order.categoryCode,typeCode:order.typeCode,department:order.department,
                amountPaise:inv.amount,paidPaise:0,date:timestamp(inv.date),gstBill:inv.gst,
                notes:"Purchase Order · PO-"+String(order.serial).padStart(4,"0")+(inv.note?" · "+inv.note:""),
                stockPending:false,lastPaymentId:"",revision:1,createdAt:stamp,createdByUid:uid,updatedAt:stamp,updatedByUid:uid});
        };
        if(action==="REVERSE_VENDOR_PAYMENT"){
            const vendorId=operationId(input.vendorId),target=id(input.paymentId),reason=str(input.reason,240,8),date=today();
            await requireEntryOpen(tx,root,date);
            if (input.isAdvance !== true) {
                const original = await tx.get(root.collection("purchaseOperations").doc(target));
                if (original.get("result.kind") === "vendor-account") {
                    if (original.get("result.vendorId") !== vendorId) return precondition("Payment belongs to another vendor");
                    const expected = int(original.get("result.amount"), 1, 100_000_000_000);
                    return finish(await reverseVendorAccount(tx, root, vendorId, target, expected, date, reason, uid, stamp));
                }
            }
            const payments=root.collection("payments"),all=(await tx.get(payments.where("vendorId","==",vendorId).limit(5001))).docs;
            if(all.length>5000)return precondition("Too many payments");
            const advance=input.isAdvance===true;
            if(advance){
                const ref=root.collection("vendorAdvances").doc(target),a=await tx.get(ref);
                if(!a.exists||a.get("vendorId")!==vendorId||a.get("reversedOn")||a.get("allocatedPaise")!==0||all.some(p=>p.get("advanceId")===target))return precondition("Advance unavailable or already allocated");
                tx.update(ref,{reversedOn:timestamp(date),reversalReason:reason,reversedByUid:uid});
                return finish({id:target});
            }
            const group=all.filter(p=>p.get("groupId")===target||(p.id===target&&!p.get("groupId")));
            if(!group.length||group.length>200||group.some(p=>p.get("advanceId")||p.get("reversedOn")||p.get("vendorBatchId")))return precondition("Payment unavailable or already reversed");
            const groupIds=new Set(group.map(p=>p.id));
            const billIds=[...new Set(group.map(p=>String(p.get("billId"))))];
            const current=await Promise.all(billIds.map(b=>tx.get(bills.doc(b))));
            for(const b of current){
                if(!b.exists||b.get("vendorId")!==vendorId)return precondition("Bill unavailable");
                const amount=group.filter(p=>p.get("billId")===b.id).reduce((t,p)=>t+int(p.get("amountPaise"),1,100_000_000_000),0);
                const paid=int(b.get("paidPaise"),0,100_000_000_000)-amount;
                const opening = int(b.get("openingPaidPaise") ?? 0, 0, 100_000_000_000);
                if(paid<opening)return precondition("Bill balance does not reconcile");
                const last=all.filter(p=>p.get("billId")===b.id&&!p.get("reversedOn")&&!groupIds.has(p.id)).sort((a,b)=>b.get("date").toMillis()-a.get("date").toMillis()||b.id.localeCompare(a.id))[0];
                if((paid>opening)!==Boolean(last))return precondition("Bill payment history does not reconcile");
                tx.update(b.ref,{paidPaise:paid,lastPaymentId:last?.id||"",revision:int(b.get("revision"),1,Number.MAX_SAFE_INTEGER-1)+1,updatedAt:stamp,updatedByUid:uid});
            }
            for(const p of group)tx.update(p.ref,{reversedOn:timestamp(date),reversalReason:reason,reversedByUid:uid});
            return finish({id:target,amount:group.reduce((t,p)=>t+p.get("amountPaise"),0)});
        }
        if (action === "SET_VENDOR_ARCHIVED") {
            const vendorId = operationId(input.vendorId), archived = bool(input.archived);
            const revision = int(input.revision, 1, Number.MAX_SAFE_INTEGER - 1), reason = str(input.reason, 240, 5);
            const vendor = await tx.get(root.collection("vendors").doc(vendorId));
            if (!vendor.exists || vendor.get("hotelRemoteId") !== hotel || vendor.get("propertyKey") !== property ||
                vendor.get("revision") !== revision) return precondition("Vendor changed. Refresh and try again.");
            if (vendor.get("archived") === archived) return precondition("Vendor already has this status");
            if (archived) {
                const contracts = await tx.get(root.collection("peopleContracts").where("lastMonth", "==", "").limit(1001));
                const name = String(vendor.get("name")).trim().toLowerCase();
                if (contracts.size > 1000 || contracts.docs.some(contract => contract.get("vendorId") === vendorId ||
                    (!contract.get("vendorId") && String(contract.get("name")).trim().toLowerCase() === name))) {
                    return precondition("Review active recurring agreements before archiving this vendor");
                }
            }
            tx.update(vendor.ref, {archived, revision: revision + 1, changeReason: reason, updatedAt: stamp, updatedByUid: uid});
            return finish({id: vendorId, archived, revision: revision + 1, reason});
        }
        if(action==="VENDOR_ADVANCE"){
            const vendorId=operationId(input.vendorId),date=businessDate(input.date),amount=int(input.amount,1,100_000_000_000);
            await requireEntryOpen(tx,root,date);
            const method=str(input.method,30),reference=str(input.reference,240,0);
            if(!["Bank transfer","UPI","Cash","Other"].includes(method))return invalid("Invalid payment method");
            const vendor=await tx.get(root.collection("vendors").doc(vendorId));
            if(!vendor.exists||vendor.get("archived")===true||vendor.get("hotelRemoteId")!==hotel||vendor.get("propertyKey")!==property)return precondition("Vendor unavailable");
            const advances=root.collection("vendorAdvances");
            if(reference){
                const [priorAdvances,priorPayments,contracts]=await Promise.all([tx.get(advances.where("vendorId","==",vendorId)),tx.get(root.collection("payments").where("vendorId","==",vendorId)),linkedVendorContracts(tx,root,vendorId)]);
                const recurring = await linkedPayments(tx, root, contracts);
                if([...priorAdvances.docs,...priorPayments.docs,...recurring].some(d=>d.get("method")===method&&d.get("reference")===reference))return precondition("Reference already recorded for this vendor and method");
            }
            tx.create(advances.doc(op),{...scope,vendorId,amountPaise:amount,allocatedPaise:0,date:timestamp(date),method,reference,createdAt:stamp,createdByUid:uid});
            return finish({id:op});
        }
        if (action === "ALLOCATE_RECURRING_ADVANCE") {
            const advanceId = operationId(input.advanceId), chargeId = id(input.chargeId);
            const amount = int(input.amount, 1, 100_000_000_000), date = today();
            await requireEntryOpen(tx, root, date);
            const [advance, charge] = await Promise.all([
                tx.get(root.collection("vendorAdvances").doc(advanceId)),
                tx.get(root.collection("peopleCharges").doc(chargeId))
            ]);
            if (!advance.exists || advance.get("reversedOn") || advance.get("hotelRemoteId") !== hotel ||
                advance.get("propertyKey") !== property || !charge.exists || charge.get("kind") !== "FIXED") {
                return precondition("Advance or recurring bill unavailable");
            }
            const vendorId = operationId(advance.get("vendorId")), sourceId = operationId(charge.get("sourceId"));
            const contract = await tx.get(root.collection("peopleContracts").doc(sourceId));
            if (!contract.exists || contract.get("vendorId") !== vendorId) return precondition("Advance belongs to another vendor");
            if (String(charge.get("dueDate") ?? charge.get("date")) > date ||
                advance.get("date").toDate().toISOString().slice(0, 10) > date) return precondition("Future bill or advance");
            const total = int(advance.get("amountPaise"), 1, 100_000_000_000), used = int(advance.get("allocatedPaise"), 0, total);
            const billed = int(charge.get("amount"), 1, 100_000_000_000), paid = int(charge.get("paid"), 0, billed);
            if (amount > Math.min(total - used, billed - paid)) return precondition("Amount exceeds advance or bill balance");
            const history = arr(advance.get("recurringAllocations") ?? [], 1000, 0);
            if (history.length === 1000) return precondition("Too many allocations for this advance");
            tx.update(advance.ref, {allocatedPaise: used + amount, recurringAllocations: [...history, {id: op, chargeId, amount, date}]});
            tx.update(charge.ref, {paid: paid + amount, updatedAt: stamp, updatedByUid: uid});
            tx.create(root.collection("peoplePayments").doc(op), {
                sourceId, chargeId, name: charge.get("name"), party: "PAYEE", date, amount,
                vendorAdvanceId: advanceId, method: advance.get("method"), reference: "", createdAt: stamp, createdByUid: uid
            });
            return finish({id: op, amount, chargeId});
        }
        if(action==="ALLOCATE_VENDOR_ADVANCE"){
            const advanceId=operationId(input.advanceId),billId=id(input.billId),amount=int(input.amount,1,100_000_000_000);
            const [advance,bill]=await Promise.all([tx.get(root.collection("vendorAdvances").doc(advanceId)),tx.get(bills.doc(billId))]);
            if(!advance.exists||advance.get("reversedOn")||!bill.exists||bill.get("discarded")===true||advance.get("vendorId")!==bill.get("vendorId")||
                advance.get("hotelRemoteId")!==hotel||advance.get("propertyKey")!==property||
                bill.get("hotelRemoteId")!==hotel||bill.get("propertyKey")!==property)return precondition("Advance or bill unavailable");
            const date=today();await requireEntryOpen(tx,root,date);
            const total=int(advance.get("amountPaise"),1,100_000_000_000),used=int(advance.get("allocatedPaise"),0,total);
            const billAmount=int(bill.get("amountPaise"),1,100_000_000_000),paid=int(bill.get("paidPaise"),0,billAmount);
            if(amount>Math.min(total-used,billAmount-paid))return precondition("Amount exceeds advance or bill balance");
            if(bill.get("date").toDate().toISOString().slice(0,10)>date||advance.get("date").toDate().toISOString().slice(0,10)>date)return precondition("Future bill or advance");
            tx.update(advance.ref,{allocatedPaise:used+amount});
            tx.update(bill.ref,{paidPaise:paid+amount,lastPaymentId:op,revision:int(bill.get("revision"),1,Number.MAX_SAFE_INTEGER-1)+1,updatedAt:stamp,updatedByUid:uid});
            // Allocation is stored alongside bill settlements but is NOT a second cash payment.
            tx.create(root.collection("payments").doc(op),{...scope,billId,vendorId:bill.get("vendorId"),amountPaise:amount,date:timestamp(date),
                method:advance.get("method"),reference:"",advanceId,createdAt:stamp,createdByUid:uid});
            return finish({id:op});
        }
        if (action === "PAY_EXPENSE_BILL") {
            const billId = id(input.billId), date = businessDate(input.date), amount = int(input.amount, 1, 100_000_000_000);
            const method = str(input.method, 30), reference = str(input.reference, 240, 0);
            if (!["Bank transfer", "UPI", "Cash", "Card", "Other"].includes(method)) return invalid("Invalid payment method");
            await requireEntryOpen(tx, root, date);
            const bill = await tx.get(bills.doc(billId));
            if (!bill.exists || bill.get("discarded") === true || bill.get("hotelRemoteId") !== hotel ||
                bill.get("propertyKey") !== property) return precondition("Bill unavailable");
            const vendorId = operationId(bill.get("vendorId"));
            const vendor = await tx.get(root.collection("vendors").doc(vendorId));
            if (!vendor.exists || vendor.get("hotelRemoteId") !== hotel || vendor.get("propertyKey") !== property)
                return precondition("Vendor unavailable");
            const total = int(bill.get("amountPaise"), 1, 100_000_000_000), paid = int(bill.get("paidPaise"), 0, total);
            if (date < bill.get("date").toDate().toISOString().slice(0, 10) || amount > total - paid)
                return precondition("Payment exceeds outstanding or predates bill");
            const payments = root.collection("payments");
            if (reference) {
                const [history, advances, contracts] = await Promise.all([
                    tx.get(payments.where("vendorId", "==", vendorId).limit(5001)),
                    tx.get(root.collection("vendorAdvances").where("vendorId", "==", vendorId).limit(5001)),
                    linkedVendorContracts(tx, root, vendorId)
                ]);
                if (history.size > 5000 || advances.size > 5000) return precondition("Too many vendor payments");
                const recurring = await linkedPayments(tx, root, contracts);
                if ([...history.docs, ...advances.docs, ...recurring].some(row =>
                    row.get("method") === method && row.get("reference") === reference))
                    return precondition("Reference already recorded for this vendor and method");
            }
            tx.update(bill.ref, {paidPaise: paid + amount, lastPaymentId: op,
                revision: int(bill.get("revision"), 1, Number.MAX_SAFE_INTEGER - 1) + 1, updatedAt: stamp, updatedByUid: uid});
            tx.create(payments.doc(op), {...scope, billId, vendorId, amountPaise: amount, date: timestamp(date),
                method, reference, createdAt: stamp, createdByUid: uid});
            return finish({id: op, amount});
        }
        if (action === "PAY_VENDOR_ACCOUNT") {
            const vendorId = operationId(input.vendorId);
            const date = businessDate(input.date);
            const amount = int(input.amount, 1, 100_000_000_000);
            const method = str(input.method, 30), reference = str(input.reference, 240, 0);
            if (!["Bank transfer", "UPI", "Cash", "Other"].includes(method)) return invalid("Invalid payment method");
            await requireEntryOpen(tx, root, date);
            const reviewed = arr(input.allocations, 200).map(raw => {
                const allocation = obj(raw);
                return {billId: id(allocation.billId), amountPaise: int(allocation.amountPaise, 1, 100_000_000_000)};
            });
            return finish(await postVendorAccount(tx, root, scope, {vendorId, amount, date, method, reference, reviewed, op, uid, stamp}));
        }
        if(action==="PAY_VENDOR"){
            const vendorId=operationId(input.vendorId), date=businessDate(input.date), amount=int(input.amount,1,100_000_000_000);
            await requireEntryOpen(tx,root,date);
            const method=str(input.method,30), reference=str(input.reference,240,0);
            if(!["Bank transfer","UPI","Cash","Other"].includes(method))return invalid("Invalid payment method");
            const vendor=await tx.get(root.collection("vendors").doc(vendorId));
            if(!vendor.exists||vendor.get("hotelRemoteId")!==hotel||vendor.get("propertyKey")!==property)return precondition("Vendor unavailable");
            if(reference){
                const [priorAdvances,priorPayments,contracts]=await Promise.all([tx.get(root.collection("vendorAdvances").where("vendorId","==",vendorId)),tx.get(root.collection("payments").where("vendorId","==",vendorId)),linkedVendorContracts(tx,root,vendorId)]);
                const recurring = await linkedPayments(tx, root, contracts);
                if([...priorAdvances.docs,...priorPayments.docs,...recurring].some(d=>d.get("method")===method&&d.get("reference")===reference))return precondition("Reference already recorded for this vendor and method");
            }
            // Original FinancePayeeAllocationPolicy: oldest bill date, due date, then ID.
            // Supplier bills have the same bill date and due date in the original engine.
            const open=(await tx.get(bills.where("vendorId","==",vendorId))).docs
                .filter(d=>d.get("discarded")!==true&&d.get("date") instanceof Timestamp&&d.get("date").toDate().toISOString().slice(0,10)<=date)
                .sort((a,b)=>a.get("date").toMillis()-b.get("date").toMillis()||(a.id<b.id?-1:a.id>b.id?1:0));
            let remaining=amount;
            const plan:{billId:string;amountPaise:number}[]=[];
            for(const d of open){
                if(d.get("hotelRemoteId")!==hotel||d.get("propertyKey")!==property)return precondition("Bill scope mismatch");
                const total=int(d.get("amountPaise"),1,100_000_000_000),paid=int(d.get("paidPaise"),0,total);
                const applied=Math.min(total-paid,remaining);
                if(applied>0){plan.push({billId:d.id,amountPaise:applied});remaining-=applied;}
                if(!remaining)break;
            }
            if(remaining)return precondition("Payment exceeds outstanding dues on payment date");
            if(plan.length>200)return precondition("Too many invoices for one atomic payment");
            const reviewed=arr(input.allocations,200).map(raw=>{
                const a=obj(raw);return {billId:id(a.billId),amountPaise:int(a.amountPaise,1,100_000_000_000)};
            });
            if(JSON.stringify(reviewed)!==JSON.stringify(plan))return precondition("Outstanding bills changed. Refresh and review payment again.");
            const paymentDocs=root.collection("payments");
            for(const a of plan){
                const d=open.find(b=>b.id===a.billId)!;
                const paymentId=randomUUID();
                tx.update(d.ref,{paidPaise:d.get("paidPaise")+a.amountPaise,lastPaymentId:paymentId,
                    revision:int(d.get("revision"),1,Number.MAX_SAFE_INTEGER-1)+1,updatedAt:stamp,updatedByUid:uid});
                tx.create(paymentDocs.doc(paymentId),{...scope,billId:a.billId,vendorId,amountPaise:a.amountPaise,
                    date:timestamp(date),method,reference,groupId:op,groupAmount:amount,createdAt:stamp,createdByUid:uid});
            }
            return finish({paymentId:op,amount,allocations:plan});
        }
        if(action==="EDIT_MANUAL_BILL"||action==="DISCARD_MANUAL_BILL"){
            const billId=operationId(input.billId),ref=bills.doc(billId);
            const [bill,order,events]=await Promise.all([tx.get(ref),tx.get(orders.doc(billId)),tx.get(root.collection("payments").where("billId","==",billId).limit(1001))]);
            if(!bill.exists||order.exists||bill.get("discarded")===true||bill.get("revision")!==int(input.revision,1,999999999))return precondition("Manual bill unavailable or changed");
            if(events.size>1000)return precondition("Too much payment history");
            const oldDate=bill.get("date").toDate().toISOString().slice(0,10),reason=str(input.reason,240,3);
            await requireEntryOpen(tx,root,oldDate);
            const linked=historicalTracks(bill)&&bill.get("stockPending")!==true;
            const opening = int(bill.get("openingPaidPaise") ?? 0, 0, 100_000_000_000);
            const before={amount:bill.get("amountPaise"),date:oldDate,gst:bill.get("gstBill"),notes:bill.get("notes"),revision:bill.get("revision"),vendorId:bill.get("vendorId"),vendorName:bill.get("vendorName"),typeCode:bill.get("typeCode"),categoryCode:bill.get("categoryCode")??typeCategories[bill.get("typeCode")],department:bill.get("department")??"",stockPending:bill.get("stockPending")===true, openingPaidPaise: opening};
            if(action==="DISCARD_MANUAL_BILL"){
                if(linked||events.size||bill.get("paidPaise")!==0)return precondition("Payment or received stock history requires supervised correction");
                tx.update(ref,{discarded:true,stockPending:false,revision:before.revision+1,updatedAt:stamp,updatedByUid:uid});
                if(bill.get("stockPending")===true)syncControl(true);
                return finish({id:billId,before,discarded:true,reason});
            }
            const amount=int(input.amount,1,100_000_000_000),date=businessDate(input.date),gst=bool(input.gst),notes=str(input.notes,500,0);
            await requireEntryOpen(tx,root,date);
            if(linked||bill.get("paidPaise")!==opening||events.docs.some(p=>!p.get("reversedOn")))return precondition("Correct recorded payments or confirmed stock before editing this expense");
            const vendorId=input.vendorId===undefined?before.vendorId:input.vendorId==="no_payee"?"no_payee":operationId(input.vendorId);
            const typeCode=input.typeCode===undefined?before.typeCode:str(input.typeCode,12);
            const categoryCode=typeCategories[typeCode];
            const department=input.department===undefined?before.department:str(input.department,30);
            if(!categoryCode||input.department!==undefined&&!financialDepartments.includes(department))return invalid("Select a valid supplier, expense type and department");
            const capturedPaid = int(input.openingPaid === undefined ? opening : input.openingPaid, 0, amount);
            if (vendorId === "no_payee" && capturedPaid !== amount) return invalid("Random Purchase must be fully paid");
            let vendorName=before.vendorName;
            if (vendorId === "no_payee") vendorName = "Random Purchase";
            else if(vendorId!==before.vendorId||typeCode!==before.typeCode){
                const v=await tx.get(root.collection("vendors").doc(vendorId));
                if(!v.exists||v.get("archived")===true||!(v.get("typeCodes")||[]).includes(typeCode))return precondition("Vendor does not supply this expense type");
                vendorName=str(v.get("name"),120);
            }
            const stockPending=typeCode===before.typeCode?before.stockPending:tracks(typeCode,catalogRows);
            const stockGroups=typeCode===before.typeCode?(bill.get("stockGroups")??typeGroups[typeCode]??[]):groupsOf(typeCode,catalogRows);
            if(stockPending)openMonth(c,date.slice(0,7));
            tx.update(ref,{amountPaise:amount,paidPaise:capturedPaid,openingPaidPaise:capturedPaid,date:timestamp(date),gstBill:gst,notes,vendorId,vendorName,typeCode,categoryCode,department,stockPending,stockTracked:stockPending,stockGroups,revision:before.revision+1,updatedAt:stamp,updatedByUid:uid});
            if(before.stockPending||stockPending)syncControl(true);
            return finish({id:billId,before,after:{amount,date,gst,notes,vendorId,vendorName,typeCode,categoryCode,department,stockPending,openingPaidPaise:capturedPaid},reason});
        }
        if(action==="CREATE_STOCK_BILL" || action === "CREATE_MANUAL_EXPENSE"){
            const opening = action === "CREATE_MANUAL_EXPENSE";
            const a=obj(input.bill), type=str(a.typeCode,12),category=typeCategories[type],department=str(a.department,30);
            if(!category||a.categoryCode!==category||!financialDepartments.includes(department))return invalid("Invalid bill classification");
            const stockPending=tracks(type,catalogRows);
            if(a.stockPending!==undefined&&bool(a.stockPending)!==stockPending)return precondition("Catalog changed; refresh expense form");
            if(a.stockPending===undefined&&!stockPending)return invalid("Invalid stockable bill classification");
            const date=businessDate(a.date);if(stockPending)openMonth(c,date.slice(0,7));await requireEntryOpen(tx,root,date);
            const amount=int(a.amount,1,100_000_000_000),paid=int(a.paid,0,amount),gst=bool(a.gst),notes=str(a.notes,500,0);
            const vendorId=a.vendorId==="no_payee"?"no_payee":operationId(a.vendorId);
            let vendorName="Random Purchase";
            if(vendorId==="no_payee"){
                if(paid!==amount)return invalid("Random purchase must be fully paid");
            }else{
                const v=await tx.get(root.collection("vendors").doc(vendorId));
                if(!v.exists||v.get("archived")===true||!(v.get("typeCodes")||[]).includes(type))return precondition("Vendor does not supply this expense type");
                vendorName=str(v.get("name"),120);
                if(a.vendorName!==vendorName)return precondition("Vendor changed");
            }
            const method = opening ? "" : str(a.method,24), reference = opening ? "" : str(a.reference,240,0);
            if(!opening && !["Cash","UPI","Bank transfer","Card","Other"].includes(method))return invalid("Invalid payment method");
            tx.create(bills.doc(op),{...scope,vendorId,vendorName,categoryCode:category,typeCode:type,department,
                amountPaise:amount,paidPaise:paid,date:timestamp(date),gstBill:gst,notes,stockPending,stockTracked:stockPending,stockGroups:groupsOf(type,catalogRows),
                ...(opening ? {openingPaidPaise: paid} : {}), lastPaymentId:!opening&&paid>0?op:"",revision:1,createdAt:stamp,createdByUid:uid,updatedAt:stamp,updatedByUid:uid});
            if(!opening&&paid>0)tx.create(root.collection("payments").doc(op),{...scope,billId:op,vendorId,amountPaise:paid,
                date:timestamp(date),method,reference,createdAt:stamp,createdByUid:uid});
            if(stockPending)syncControl(true);return finish({id:op});
        }
        if(action==="PLACE" || action === "SAVE_ORDER_DRAFT"){
            const placed = action === "PLACE";
            const legacyId = input.draftId === undefined ? null : operationId(input.draftId);
            const ref = orders.doc(legacyId ?? op);
            const existing = legacyId ? await tx.get(ref) : null;
            if (existing && (!existing.exists || existing.get("status") !== "DRAFT" ||
                existing.get("hotelRemoteId") !== hotel || existing.get("propertyKey") !== property ||
                existing.get("revision") !== int(input.revision, 1, 999999999))) {
                return stale();
            }
            const vendorId=operationId(input.vendorId),type=str(input.typeCode,12),category=typeCategories[type];
            const department=str(input.department,30), date=businessDate(input.date);
            if(!/^HE[0-9]{4}$/.test(type)||!category||!groupsOf(type,catalogRows).length||!financialDepartments.includes(department))return invalid("Select valid expense type and department");
            const v=await tx.get(root.collection("vendors").doc(vendorId));
            if(!v.exists||v.get("hotelRemoteId")!==hotel||v.get("propertyKey")!==property||
                v.get("archived")===true||!(v.get("typeCodes")||[]).includes(type))return precondition("Vendor does not supply this expense type");
            const lines=physicalLines(input.lines,type,false,catalogRows).map(l=>({...l,received:0,unavailable:0}));
            if (placed) markUsed(lines);
            const serial = existing ? int(existing.get("serial"), 1, 999999999) : (c.serial = int(c.serial + 1, 1, 999999999));
            const status = placed ? "PENDING_DELIVERY" : "DRAFT";
            const revision = existing ? int(existing.get("revision"), 1, 999999999) + 1 : 1;
            const fields = {...scope, vendorId, vendorName: v.get("name"), categoryCode: category, typeCode: type,
                department, date, serial, status, lines, revision, invoiceAmount: null, updatedAt: stamp, updatedByUid: uid};
            if (existing) tx.update(ref, fields);
            else {
                tx.create(ref, {...fields, createdAt: stamp, createdByUid: uid});
                syncControl(false);
            }
            return finish({id: ref.id, serial, status, revision});
        }
        if(action==="ORDER_HISTORY"){
            const orderId=operationId(input.orderId),ref=orders.doc(orderId);
            if(!(await tx.get(ref)).exists)return precondition("Order not found");
            const history=await tx.get(ref.collection("deliveryUpdates").orderBy("revision","desc").limit(100));
            return {updates:history.docs.map(d=>({id:d.id,...d.data(),recordedAt:d.get("recordedAt")?.toMillis()??0}))};
        }
        if(action==="RECEIVE"||action==="INVOICE"){
            const orderId=operationId(input.orderId),ref=orders.doc(orderId),snap=await tx.get(ref);
            if(!snap.exists)return precondition("Order not found");
            const order=snap.data()!;
            if(order.revision!==int(input.revision,1,999999999))return stale();
            if(action==="RECEIVE"){
                if(!["PENDING_DELIVERY","SHORT_DELIVERY"].includes(order.status))return precondition("Order is no longer awaiting goods");
                const date=businessDate(input.date);
                if(date<order.date)return invalid("Receipt predates order");
                const delivery=receiveLines(order.lines,input.lines,order.status==="PENDING_DELIVERY");
                let status=delivery.status, invoiceAmount:null|number=null;
                const inv=input.invoice==null?null:invoiceFields(input.invoice,order,today());
                if(inv&&status==="PENDING_INVOICE"){
                    if(obj(input.invoice).verified!==true)return invalid("Confirm the amount was checked against the supplier invoice");
                    billForOrder(order,orderId,inv);status="DELIVERED";invoiceAmount=inv.amount;
                }
                if(inv&&status==="CANCELLED")return precondition("No goods received; review the supplier invoice separately");
                // An invoice entered during a short delivery is evidence only, never a payable.
                addReceipt(delivery.received,date,"ORDER",orderId);
                tx.create(ref.collection("deliveryUpdates").doc(op),{...scope,revision:order.revision+1,date,status,invoice:inv,invoiceVerified:inv!=null&&obj(input.invoice).verified===true,received:delivery.received,lines:delivery.lines,recordedAt:stamp,uid});
                tx.update(ref,{lines:delivery.lines,status,invoiceAmount,revision:order.revision+1,updatedAt:stamp,updatedByUid:uid});
                if(delivery.received.length)syncControl(true);
                return finish({id:orderId,status});
            }
            if(order.status!=="PENDING_INVOICE")return precondition("Order is not awaiting invoice");
            const inv=invoiceFields(input.invoice,order,today());
            if(obj(input.invoice).verified!==true)return invalid("Confirm the amount was checked against the supplier invoice");
            billForOrder(order,orderId,inv);
            tx.create(ref.collection("deliveryUpdates").doc(op),{...scope,revision:order.revision+1,date:inv.date,status:"DELIVERED",invoice:inv,invoiceVerified:true,received:[],lines:order.lines,recordedAt:stamp,uid});
            tx.update(ref,{status:"DELIVERED",invoiceAmount:inv.amount,revision:order.revision+1,updatedAt:stamp,updatedByUid:uid});
            return finish({id:orderId,status:"DELIVERED"});
        }
        if (action === "LINK_DELIVERED_ORDER") {
            const billId = operationId(input.billId);
            const orderId = operationId(input.orderId);
            if (billId === orderId) return invalid("Select a separate manual bill and purchase order");
            const [manual, order, generated, ownOrder, stock] = await Promise.all([
                tx.get(bills.doc(billId)),
                tx.get(orders.doc(orderId)),
                tx.get(bills.doc(orderId)),
                tx.get(orders.doc(billId)),
                tx.get(receipts.where("sourceId", "==", orderId).limit(1001))
            ]);
            const inProperty = (doc: {get(field: string): unknown}) =>
                doc.get("hotelRemoteId") === hotel && doc.get("propertyKey") === property;
            if (!manual.exists || !inProperty(manual) || ownOrder.exists ||
                manual.get("discarded") === true || manual.get("stockPending") !== true) {
                return precondition("Manual expense is unavailable or its stock is already confirmed");
            }
            if (!order.exists || !inProperty(order) || order.get("status") !== "DELIVERED" ||
                order.get("linkedManualBillId")) {
                return precondition("Delivered order is unavailable or already linked");
            }
            if (manual.get("revision") !== int(input.billRevision, 1, 999999999) ||
                order.get("revision") !== int(input.orderRevision, 1, 999999999)) return stale();
            const vendorId = operationId(manual.get("vendorId"));
            const amount = int(manual.get("amountPaise"), 1, 100_000_000_000);
            if (order.get("vendorId") !== vendorId || order.get("invoiceAmount") !== amount) {
                return precondition("The vendor and final invoice amount must match the manual expense");
            }
            if (stock.size > 1000 || !stock.docs.some(receipt => inProperty(receipt) &&
                receipt.get("source") === "ORDER" &&
                (receipt.get("lines") as Line[]).some(line => line.quantity > 0))) {
                return precondition("No received stock can be verified for this purchase order");
            }
            if (!generated.exists || !inProperty(generated) || generated.get("discarded") === true ||
                generated.get("vendorId") !== vendorId || generated.get("amountPaise") !== amount ||
                generated.get("stockPending") === true ||
                !String(generated.get("notes") ?? "").startsWith("Purchase Order · ")) {
                return precondition("The original purchase payable cannot be reconciled");
            }
            const [vendor, postedPayments, allocations] = await Promise.all([
                tx.get(root.collection("vendors").doc(vendorId)),
                tx.get(root.collection("payments").where("billId", "==", orderId).limit(1)),
                tx.get(root.collection("costCenterAssignments")
                    .where("sourceKey", "in", ["bill:vendor:" + billId, "bill:vendor:" + orderId]).limit(1))
            ]);
            if (!vendor.exists || !inProperty(vendor)) return precondition("Registered vendor unavailable");
            if (generated.get("paidPaise") !== 0 || !postedPayments.empty || !allocations.empty) {
                return precondition("The purchase payable has payment or allocation evidence and requires supervised reconciliation");
            }
            await requireEntryOpen(tx, root, manual.get("date").toDate().toISOString().slice(0, 10));
            await requireEntryOpen(tx, root, generated.get("date").toDate().toISOString().slice(0, 10));
            // Retain all three source documents. Finance continues to count the manual bill and
            // the physical PO receipts. The duplicate generated payable stays as audit evidence.
            tx.update(manual.ref, {
                stockPending: false, stockTracked: true, revision: manual.get("revision") + 1,
                updatedAt: stamp, updatedByUid: uid
            });
            tx.update(generated.ref, {
                discarded: true, replacedByManualBillId: billId,
                revision: int(generated.get("revision"), 1, 999999999) + 1, updatedAt: stamp, updatedByUid: uid
            });
            tx.update(order.ref, {
                linkedManualBillId: billId, revision: order.get("revision") + 1,
                updatedAt: stamp, updatedByUid: uid
            });
            syncControl(true);
            return finish({id: billId, orderId, excludedPayableId: orderId, amountPaise: amount});
        }
        if(action==="DIRECT_STOCK"){
            const billId=operationId(input.billId),ref=bills.doc(billId),snap=await tx.get(ref);
            if(!snap.exists||snap.get("stockPending")!==true)return precondition("Bill stock is already recorded or not required");
            const date=businessDate(input.date),lines=physicalLines(input.lines,snap.get("typeCode"),false,catalogRows,snap.get("stockGroups"));
            markUsed(lines);
            addReceipt(lines,date,"BILL",billId);
            tx.update(ref,{stockPending:false,revision:snap.get("revision")+1,updatedAt:stamp,updatedByUid:uid});
            syncControl(true);return finish({id:billId});
        }
        const m=month(input.month), expected=c.closedThrough?nextMonth(c.closedThrough):c.startMonth;
        if(action==="INITIAL"){
            if(c.startMonth||c.closedThrough)return precondition("Opening stock is already set");
            const overdue=await pending(today().slice(0,7));
            const first=minMonth(c.firstReceiptMonth,...overdue.map(d=>(d.get("date") as Timestamp).toDate().toISOString().slice(0,7)));
            if(first&&m>first)return precondition("Opening month cannot skip earlier stock activity: "+first);
            c.startMonth=m;c.opening=physicalLines(input.lines,undefined,true,catalogRows);markUsed(c.opening);
            syncControl(true);return finish({month:m});
        }
        if(action==="AMEND_OPENING"){
            if(c.startMonth!==m||c.closedThrough)return precondition("Opening cannot be changed after this or a later month was approved");
            await requireEntryOpen(tx,root,m+"-01");
            if(int(input.revision,0,999999999)!==c.revision)return stale();
            const reason=str(input.reason,240,5),before=c.opening,after=physicalLines(input.lines,undefined,true,catalogRows);markUsed(after);
            c.opening=after;syncControl(true);
            return finish({month:m,action,reason,before,after});
        }
        if(!["PREVIEW","SAVE_DRAFT","CLOSE","AMEND_CLOSING","VALUATION","SAVE_COST","SET_STOCK_OWNER"].includes(action))return invalid("Unknown Finance action");
        const existing=await tx.get(months.doc(m));
        const ownerSettings = root.collection("stockItemOwners");
        const ownerOverrides = async () => {
            const docs = await tx.get(ownerSettings.limit(3001));
            if (docs.size > 3000) return precondition("Too many stock department settings");
            return Object.fromEntries(docs.docs.map(row => [row.id, row.get("owner")]));
        };
        if(existing.exists){
            if(action==="VALUATION"||action==="SAVE_COST"){
                const rows=existing.get("rows") as StockRow[];
                const receiptDocs=await tx.get(receipts.where("month","==",m).limit(5001));
                if(receiptDocs.size>5000)return precondition("Too many receipts for valuation");
                const ids=receiptDocs.docs.map(d=>d.id).sort(),recorded=existing.get("receiptIds") as string[]|undefined;
                const fresh=stockRows(rows.filter(r=>r.opening>0).map(r=>({itemId:r.itemId,name:r.name,unit:r.unit,department:r.department,quantity:r.opening})),receiptDocs.docs.flatMap(d=>d.get("lines") as Line[]));
                const blocked=(recorded&&JSON.stringify(recorded)!==JSON.stringify(ids))||fresh.length!==rows.length||fresh.some(r=>!rows.some(b=>b.key===r.key&&b.opening===r.opening&&b.received===r.received));
                const fingerprint=createHash("sha256").update(JSON.stringify([m,existing.get("approvedAt")?.toMillis(),rows,ids])).digest("hex");
                const items=valuationLines(rows),costs=existing.ref.collection("costEvidence");
                const lock=await tx.get(root.collection("financeEntryLocks").doc(m.slice(0,4)+"_"+Number(m.slice(5,7))));
                if(action==="VALUATION"){
                    const stored=await tx.get(costs.limit(3001));
                    if(stored.size>3000)return precondition("Too many stock cost entries");
                    return {month:m,fingerprint,blocked:!!blocked,locked:lock.get("locked")===true,items:items.map(row=>({ ...row,evidence:stored.docs.find(d=>d.id===row.itemId)?.data()??null}))};
                }
                if(blocked)return precondition("Receipts changed after approval; reconcile stock first");
                if(lock.get("locked")===true)return precondition("Month provisionally locked");
                if(input.fingerprint!==fingerprint)return stale();
                const itemId=id(input.itemId),row=items.find(r=>r.itemId===itemId);
                if(!row)return invalid("Unknown stock item");
                const evidence=stockCostEvidence(row,input.evidence),reason=str(input.reason,240,8),ref=costs.doc(itemId),previous=await tx.get(ref);
                const after={...evidence,fingerprint,updatedByUid:uid};
                tx.set(ref,{...after,updatedAt:stamp});
                return finish({month:m,itemId,reason,before:previous.data()??null,after});
            }
            if(action==="AMEND_CLOSING"){
                if(c.closedThrough!==m)return precondition("Later months are approved; reconcile them before changing this closing");
                await requireEntryOpen(tx,root,m+"-01");
                if(int(input.revision,0,999999999)!==c.revision)return stale();
                const reason=str(input.reason,240,5),manager=str(input.manager,120),before=existing.get("rows") as StockRow[];
                const receiptDocs=await tx.get(receipts.where("month","==",m).limit(5001));
                if(receiptDocs.size>5000)return precondition("Too many receipts for correction");
                const receiptIds=receiptDocs.docs.map(d=>d.id).sort();
                const recorded=existing.get("receiptIds") as string[]|undefined;
                if(recorded&&JSON.stringify(recorded)!==JSON.stringify(receiptIds))return precondition("Receipts changed after approval");
                const fresh=stockRows(before.filter(r=>r.opening>0).map(r=>({itemId:r.itemId,name:r.name,unit:r.unit,department:r.department,quantity:r.opening})),receiptDocs.docs.flatMap(d=>d.get("lines") as Line[]));
                if(fresh.length!==before.length||fresh.some(r=>!before.some(b=>b.key===r.key&&b.opening===r.opening&&b.received===r.received)))return precondition("Receipts changed after approval");
                const after=completeCounts(before,input.counts,true);
                tx.update(existing.ref,{rows:after,receiptIds,approvedAt:stamp,approvedByUid:uid,approvedByName:manager,revision:c.revision});
                c.opening=after.filter(r=>r.closing!>0).map(r=>({itemId:r.itemId,name:r.name,unit:r.unit,department:r.department,quantity:r.closing!}));
                syncControl(true);
                return finish({month:m,action,reason,manager,before,after});
            }
            if(!read)return precondition("Month is already closed");
            return {month:m,rows:existing.get("rows"),closed:true,openingReady:true,expected,revision:c.revision,canCount:false,pending:0,firstMonth:c.startMonth,draftRevision:0,canAmendClosing:c.closedThrough===m,ownerOverrides:await ownerOverrides(),approvedByName:existing.get("approvedByName")??""};
        }
        const [receiptDocs,overdue,draft]=await Promise.all([tx.get(receipts.where("month","==",m).limit(5001)),pending(m),tx.get(drafts.doc(m))]);
        if(receiptDocs.size>5000)return precondition("Too many receipts for closing");
        const ready=expected===m;
        const opening=ready?c.opening:[];
        const rows=stockRows(opening,receiptDocs.docs.flatMap(d=>d.get("lines") as Line[]));
        if(rows.length>3000)return precondition("Too many stock lines for closing");
        const canCount=ready&&today()>=monthEnd(m);
        const draftRevision=draft.exists ? int(draft.get("draftRevision")??0,0,999999999) : 0;
        const firstMonth=c.startMonth||minMonth(c.firstReceiptMonth,...overdue.map(d=>(d.get("date") as Timestamp).toDate().toISOString().slice(0,7)));
        if(action==="VALUATION"||action==="SAVE_COST")return precondition("Approve physical stock first");
        if(read){
            const withDraft=ready&&draft.exists&&draft.get("revision")===c.revision?completeCounts(rows,draft.get("counts"),false):rows;
            return {month:m,rows:withDraft,closed:false,openingReady:ready,expected,revision:c.revision,canCount,pending:overdue.length,firstMonth,initialSet:!!c.startMonth,draftRevision,canAmendOpening:c.startMonth===m&&!c.closedThrough,ownerOverrides:await ownerOverrides()};
        }
        if (action === "SET_STOCK_OWNER") {
            const itemId = id(input.itemId), owner = str(input.owner, 24), expectedOwner = str(input.expectedOwner, 24, 0);
            if (!owners.some(option => option === owner) || !rows.some(row => row.itemId === itemId))
                return precondition("Choose an item and a stock department for this property");
            const setting = ownerSettings.doc(itemId), prior = await tx.get(setting);
            if ((prior.get("owner") ?? "") !== expectedOwner) return stale();
            tx.set(setting, {...scope, owner, updatedAt: stamp, updatedByUid: uid});
            return finish({month: m, itemId, owner, previous: expectedOwner});
        }
        if(!canCount)return precondition("Set opening stock or close previous months; count on month end or later");
        if(int(input.revision,0,999999999)!==c.revision||int(input.draftRevision,0,999999999)!==draftRevision)return stale();
        if(action==="AMEND_CLOSING")return precondition("Month has not been approved");
        const checked=completeCounts(rows,input.counts,action==="CLOSE");
        if(action==="SAVE_DRAFT"){
            tx.set(drafts.doc(m),{...scope,month:m,revision:c.revision,draftRevision:draftRevision+1,counts:checked.filter(r=>r.closing!==null).map(r=>({key:r.key,quantity:r.closing})),updatedAt:stamp,updatedByUid:uid});
            return finish({month:m});
        }
        if(overdue.length)return precondition("Complete stock pending expenses before closing");
        const approvedByName = input.manager === undefined ? "" : str(input.manager,120);
        tx.create(months.doc(m),{...scope,month:m,rows:checked,receiptIds:receiptDocs.docs.map(d=>d.id).sort(),approvedAt:stamp,approvedByUid:uid,approvedByName,revision:c.revision});
        c.closedThrough=m;c.opening=checked.filter(r=>r.closing!>0).map(r=>({itemId:r.itemId,name:r.name,unit:r.unit,department:r.department,quantity:r.closing!}));
        syncControl(true);tx.delete(drafts.doc(m));
        return finish({month:m});
    });
}
export const pmsFinancePurchaseServer=onCall({region:"asia-south1",invoker:"public",timeoutSeconds:60},async request=>{
    const project=getApp().options.projectId||process.env.GCLOUD_PROJECT||"";
    if(project!=="booking-register-staging"&&!(project==="demo-booking-register"&&process.env.FUNCTIONS_EMULATOR==="true"))return denied("Finance development is restricted to staging");
    if(!request.auth)return denied("Please sign in again");
    return executePmsFinance(getFirestore(),request.auth.uid,request.data);
});
