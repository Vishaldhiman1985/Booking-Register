import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { test,expect } from "vitest";
import { taxDeclaration,reviseTerms,cancelPendingTerms } from "../src/recurring/recurringTerms";
const first="2027-01-31",s={startDate:first,firstDueDate:first,endDate:null,frequency:"MONTHLY",anchorDay:31,endOfMonth:false};
const tax={treatment:"UNKNOWN",amountBasis:"UNKNOWN",declaredRateBps:null,sacHsn:"",reviewNote:""};
const original=[{effectiveDate:first,amountPaise:100,tax,reference:"Demo lease"}];
const revised={effectiveDate:"2027-03-31",amountPaise:200,tax,reference:"Demo amendment"};
test("shared tax declaration matrix",()=>{
  const rows=readFileSync(resolve(__dirname,"../../app/src/test/resources/recurring-tax-v1.tsv"),"utf8").trimEnd().split("\n");
  expect(rows).toHaveLength(16);
  for(const row of rows){
    const [treatment,amountBasis,rate,sacHsn,valid]=row.split("\t");
    const f=()=>taxDeclaration({treatment,amountBasis,declaredRateBps:rate==="-"?null:Number(rate),sacHsn,reviewNote:""});
    if(valid==="true")expect(f().treatment).toBe(treatment);else expect(f).toThrow();
  }
  expect(()=>taxDeclaration({...tax,calculatedTaxPaise:0})).toThrow();
  expect(()=>taxDeclaration({...tax,declaredRateBps:0.1})).toThrow();
});
test("future revision boundary pending revision and immutable projection",()=>{
  const today="2027-02-01";
  const result=reviseTerms(s,original,revised,today,"Rent amendment");
  expect(result.map(t=>t.amountPaise)).toEqual([100,200]);
  expect(cancelPendingTerms(s,result,today,"Cancel amendment")).toEqual(original);
  expect(original).toHaveLength(1);expect(result).toHaveLength(2);
  expect(()=>reviseTerms(s,result,{...revised,effectiveDate:"2027-04-30"},today,"Next revision")).toThrow();
  expect(()=>reviseTerms(s,original,revised,today,"Rent amendment",revised.effectiveDate)).toThrow();
  expect(()=>reviseTerms(s,original,{...revised,effectiveDate:"2027-03-30"},today,"Rent amendment")).toThrow();
  expect(()=>reviseTerms(s,original,revised,revised.effectiveDate,"Rent amendment")).toThrow();
  expect(()=>cancelPendingTerms(s,result,revised.effectiveDate,"Cancel amendment")).toThrow();
  expect(()=>cancelPendingTerms(s,original,today,"Cancel amendment")).toThrow();
  expect(()=>reviseTerms(s,original,revised,today,"x")).toThrow();
  expect(reviseTerms(s,result,{...revised,effectiveDate:"2027-04-30"},revised.effectiveDate,"Next revision")).toHaveLength(3);
});
