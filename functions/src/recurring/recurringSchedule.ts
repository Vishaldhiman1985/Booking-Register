/** Pure recurring schedule forecast; no posting, tax calculations or writes. */
import { check,date,id,object,exactKeys,positive } from "../finance/financeContract";
export type Frequency="WEEKLY"|"MONTHLY"|"QUARTERLY"|"HALF_YEARLY"|"YEARLY";
const months:Record<Frequency,number>={WEEKLY:0,MONTHLY:1,QUARTERLY:3,HALF_YEARLY:6,YEARLY:12};
const DAY=86400000, MAX_SLOT=500000;
export type Schedule={startDate:string;firstDueDate:string;endDate:string|null;frequency:Frequency;anchorDay:number|null;endOfMonth:boolean};
export type AmountTerm={effectiveDate:string;amountPaise:number};
export type RecurringKey={hotelId:string;propertyId:string;agreementId:string};
export type Occurrence={key:string;slot:number;dueDate:string;amountPaise:number};
const ms=(d:string)=>Date.parse(d+"T00:00:00.000Z");
const parts=(d:string)=>[Number(d.slice(0,4)),Number(d.slice(5,7)),Number(d.slice(8,10))];
function lastDay(y:number,m:number){return new Date(Date.UTC(y,m,0)).getUTCDate();}
export function recurringKey(raw:unknown):RecurringKey{
  const v=object(raw);exactKeys(v,["hotelId","propertyId","agreementId"]);
  const agreementId=id(v.agreementId);
  check(/^recurring_[a-z0-9][a-z0-9_-]{0,79}$/.test(agreementId),"INVALID_AGREEMENT");
  return {hotelId:id(v.hotelId),propertyId:id(v.propertyId),agreementId};
}
export function schedule(raw:unknown):Schedule{
  const v=object(raw);exactKeys(v,["startDate","firstDueDate","endDate","frequency","anchorDay","endOfMonth"]);
  const startDate=date(v.startDate),firstDueDate=date(v.firstDueDate),endDate=v.endDate===null?null:date(v.endDate);
  check(typeof v.frequency==="string" && Object.prototype.hasOwnProperty.call(months,v.frequency),"INVALID_FREQUENCY");
  const frequency=v.frequency as Frequency;
  check(firstDueDate>=startDate && (endDate===null||endDate>=firstDueDate) && typeof v.endOfMonth==="boolean","INVALID_SCHEDULE");
  if(frequency==="WEEKLY")check(v.anchorDay===null&&!v.endOfMonth,"INVALID_ANCHOR");
  else{
    check(typeof v.anchorDay==="number"&&Number.isSafeInteger(v.anchorDay)&&v.anchorDay>=1&&v.anchorDay<=31&&(!v.endOfMonth||v.anchorDay===31),"INVALID_ANCHOR");
    const [y,m,d]=parts(firstDueDate);
    check(d===Math.min(v.anchorDay,lastDay(y,m)),"INVALID_FIRST_DUE");
  }
  return {startDate,firstDueDate,endDate,frequency,anchorDay:v.anchorDay as number|null,endOfMonth:v.endOfMonth};
}
function slotDate(s:Schedule,slot:number):string|null{
  check(Number.isSafeInteger(slot)&&slot>=0,"INVALID_SLOT");
  if(slot>MAX_SLOT)return null;
  let time:number;
  if(s.frequency==="WEEKLY")time=ms(s.firstDueDate)+slot*7*DAY;
  else{
    const [y,m]=parts(s.firstDueDate),index=y*12+m-1+slot*months[s.frequency];
    const year=Math.floor(index/12),month=index%12+1;
    if(year>9998)return null;
    time=Date.UTC(year,month-1,Math.min(s.anchorDay!,lastDay(year,month)));
  }
  const d=new Date(time);
  if(d.getUTCFullYear()>9998)return null;
  const value=d.toISOString().slice(0,10);
  return s.endDate!==null&&value>s.endDate?null:value;
}
function seek(s:Schedule,from:string):number{
  if(from<=s.firstDueDate)return 0;
  const [y,m]=parts(from),[sy,sm]=parts(s.firstDueDate);
  const approx=s.frequency==="WEEKLY"?Math.floor((ms(from)-ms(s.firstDueDate))/(7*DAY)):Math.floor(((y-sy)*12+m-sm)/months[s.frequency]);
  const candidate=slotDate(s,approx);
  return candidate!==null&&candidate<from?approx+1:approx;
}
export function boundary(s:Schedule,d:string):boolean{return slotDate(s,seek(s,d))===d;}
export function forecast(rawKey:unknown,rawSchedule:unknown,rawTerms:unknown,rawFrom:unknown,rawThrough:unknown,
  limit=100,afterSlot:number|null=null,rawCutoff:unknown=null):{rows:Occurrence[];nextAfterSlot:number|null}{
  const key=recurringKey(rawKey),s=schedule(rawSchedule),from=date(rawFrom),through=date(rawThrough);
  check(ms(through)-ms(from)>=0&&ms(through)-ms(from)<=365*DAY&&Number.isSafeInteger(limit)&&limit>=1&&limit<=100,"INVALID_WINDOW");
  check(afterSlot===null||Number.isSafeInteger(afterSlot)&&afterSlot>=0&&afterSlot<=MAX_SLOT,"INVALID_CURSOR");
  check(Array.isArray(rawTerms)&&rawTerms.length>=1&&rawTerms.length<=1000,"INVALID_TERMS");
  const terms:AmountTerm[]=rawTerms.map(raw=>{
    const v=object(raw);exactKeys(v,["effectiveDate","amountPaise"]);
    const effectiveDate=date(v.effectiveDate);
    check(boundary(s,effectiveDate),"INVALID_TERM_BOUNDARY");
    return {effectiveDate,amountPaise:positive(v.amountPaise)};
  });
  check(terms[0].effectiveDate===s.firstDueDate&&terms.every((t,i)=>i===0||terms[i-1].effectiveDate<t.effectiveDate),"INVALID_TERMS");
  const cutoff=rawCutoff===null?null:date(rawCutoff);
  check(cutoff===null||boundary(s,cutoff),"INVALID_CUTOFF");
  let slot=Math.max(seek(s,from),(afterSlot??-1)+1);
  const rows:Occurrence[]=[];
  while(rows.length<=limit){
    const day=slotDate(s,slot);
    if(day===null||day>through||cutoff!==null&&day>=cutoff)break;
    let i=terms.length-1;while(terms[i].effectiveDate>day)i--;
    rows.push({key:key.hotelId+":"+key.propertyId+":"+key.agreementId+":"+slot,slot,dueDate:day,amountPaise:terms[i].amountPaise});
    slot++;
  }
  return {rows:rows.slice(0,limit),nextAfterSlot:rows.length>limit?rows[limit-1].slot:null};
}
