import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { test,expect } from "vitest";
import { forecast,schedule } from "../src/recurring/recurringSchedule";
const key={hotelId:"demo-org",propertyId:"demo-a",agreementId:"recurring_one"};
const nullable=(s:string)=>s==="-"?null:s;
const fixture=readFileSync(resolve(__dirname,"../../app/src/test/resources/recurring-schedule-v1.tsv"),"utf8").trimEnd().split("\n");
test("shared schedule and amount parity on bounded pages",()=>{
  expect(fixture).toHaveLength(14);
  for(const line of fixture){
    const r=line.split("\t"),s={frequency:r[1],startDate:r[2],firstDueDate:r[3],endDate:nullable(r[4]),
      anchorDay:r[5]==="-"?null:Number(r[5]),endOfMonth:r[6]==="true"};
    const terms=[{effectiveDate:s.firstDueDate,amountPaise:Number(r[10])}];
    if(r[11]!=="-"){const [effectiveDate,a]=r[11].split(":");terms.push({effectiveDate,amountPaise:Number(a)});}
    const expected=r[12]==="-"?[]:r[12].split(",");
    let cursor:number|null=null;
    const rows:string[]=[],ids:string[]=[];
    do{
      const p=forecast(key,s,terms,r[7],r[8],1,cursor,nullable(r[9]));
      rows.push(...p.rows.map(x=>x.slot+":"+x.dueDate+":"+x.amountPaise));
      ids.push(...p.rows.map(x=>{expect(x.key).toBe("demo-org:demo-a:recurring_one:"+x.slot);return x.key;}));
      cursor=p.nextAfterSlot;expect(rows.length).toBeLessThanOrEqual(54);
    }while(cursor!==null);
    expect(rows,r[0]).toEqual(expected);expect(new Set(ids).size).toBe(rows.length);
  }
});
test("strict schedule exact amount terms window and cursor validation",()=>{
  const first="2027-01-31",s={startDate:first,firstDueDate:first,endDate:null,frequency:"MONTHLY",anchorDay:31,endOfMonth:false};
  const t=[{effectiveDate:first,amountPaise:100}];
  for(const p of [{anchorDay:30},{frequency:"WEEKLY"},{endDate:"2027-01-30"},{firstDueDate:"2027-02-29"},{frequency:"toString"}])
    expect(()=>schedule({...s,...p})).toThrow();
  for(const amountPaise of [0,-1,1.5,9007199254740992,"100"])
    expect(()=>forecast(key,s,[{effectiveDate:first,amountPaise}],first,first)).toThrow();
  expect(()=>forecast(key,s,t,"2027-01-01","2028-01-02")).toThrow();
  expect(()=>forecast(key,s,[...t,...t],first,first)).toThrow();
  expect(()=>forecast(key,s,[...t,{effectiveDate:"2027-02-01",amountPaise:200}],first,first)).toThrow();
  expect(()=>forecast(key,s,t,first,first,100,null,"2027-02-01")).toThrow();
  expect(()=>forecast(key,s,t,first,first,101)).toThrow();
  expect(()=>forecast(key,s,t,first,first,100,-1)).toThrow();
  expect(forecast(key,s,[{effectiveDate:first,amountPaise:200}],first,first).rows[0].key)
    .toBe(forecast(key,s,t,first,first).rows[0].key);
});
