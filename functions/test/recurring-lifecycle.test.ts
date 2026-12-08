import { test,expect } from "vitest";
import { lifecycleTransition } from "../src/recurring/demoRecurringLifecycle";
import { AgreementRecord,agreementProfile,agreementSnapshotHash } from "../src/recurring/demoRecurringProfile";
const base={hotelId:"demo-hotel",propertyId:"demo-a",agreementId:"recurring_one",revision:1,status:"DRAFT" as const,stopFrom:null,predecessorId:null,successorId:null,
  profile:agreementProfile({name:"Demo lease",vendorId:"vendor_one",typeCode:"HE0503",department:"Rooms",
    schedule:{startDate:"2027-01-01",firstDueDate:"2027-01-31",endDate:"2027-06-30",frequency:"MONTHLY",anchorDay:31,endOfMonth:false},
    initial:{effectiveDate:"2027-01-31",amountPaise:100,tax:{treatment:"UNKNOWN",amountBasis:"UNKNOWN",declaredRateBps:null,sacHsn:"",reviewNote:""},reference:""},
    variableReason:"",notes:""})};
const record:AgreementRecord={...base,terms:[base.profile.initial]};
test("lifecycle date boundaries preserve historical configuration and require explicit closure",()=>{
  const active=lifecycleTransition(record,"ACTIVATE","2027-01-01",null);
  expect(active.status).toBe("ACTIVE");expect(active.revision).toBe(2);
  expect(()=>lifecycleTransition(active,"SCHEDULE_STOP","2027-02-28","2027-02-28")).toThrow();
  expect(()=>lifecycleTransition(active,"SCHEDULE_STOP","2027-02-01","2027-03-30")).toThrow();
  const stopping=lifecycleTransition(active,"SCHEDULE_STOP","2027-02-01","2027-03-31");
  expect(()=>lifecycleTransition(stopping,"FINALIZE_CLOSE","2027-03-30",null)).toThrow();
  expect(lifecycleTransition(stopping,"FINALIZE_CLOSE","2027-03-31",null)).toMatchObject({status:"CLOSED",stopFrom:"2027-03-31",profile:record.profile});
  expect(()=>lifecycleTransition(active,"FINALIZE_CLOSE","2027-06-30",null)).toThrow();
  expect(lifecycleTransition(active,"FINALIZE_CLOSE","2027-07-01",null).status).toBe("CLOSED");
  expect(()=>lifecycleTransition(active,"CANCEL","2027-01-31",null)).toThrow();
  expect(()=>lifecycleTransition(record,"ACTIVATE","2027-07-01",null)).toThrow();
  expect(lifecycleTransition(record,"CANCEL","2027-08-01",null).status).toBe("CANCELLED");
});

test("terms revisions cannot cross stop, rewrite past or overlap pending terms",()=>{
  const active=lifecycleTransition(record,"ACTIVATE","2027-01-01",null);
  const amended={...record.profile.initial,effectiveDate:"2027-03-31",amountPaise:200};
  const revised=lifecycleTransition(active,"REVISE_TERMS","2027-02-01",null,amended,"Rent amendment");
  expect(revised.terms.map(t=>t.amountPaise)).toEqual([100,200]);
  expect(active.terms).toHaveLength(1);
  expect(()=>lifecycleTransition(revised,"SCHEDULE_STOP","2027-02-01","2027-03-31")).toThrow();
  expect(()=>lifecycleTransition(revised,"REVISE_TERMS","2027-02-01",null,{...amended,effectiveDate:"2027-04-30"},"Rent amendment")).toThrow();
  expect(()=>lifecycleTransition(revised,"CANCEL_REVISION","2027-03-31",null,undefined,"Cancel amendment")).toThrow();
  const cancelled=lifecycleTransition(revised,"CANCEL_REVISION","2027-02-01",null,undefined,"Cancel amendment");
  expect(cancelled.terms).toEqual(active.terms);
  expect(revised.terms).toHaveLength(2);
  expect(()=>lifecycleTransition(active,"REVISE_TERMS","2027-02-01",null,{...amended,effectiveDate:"2027-01-31"},"Rent amendment")).toThrow();
});

test("linked active predecessor cannot be cancelled even before first due",()=>{
  const active=lifecycleTransition(record,"ACTIVATE","2027-01-01",null);
  expect(()=>lifecycleTransition({...active,successorId:"recurring_two",stopFrom:"2027-03-31"},"CANCEL","2027-01-02",null)).toThrow();
});

test("validated agreement snapshot hash ignores insertion order but preserves all fields",()=>{
  const {terms,stopFrom,...rest}=record;
  const first={...rest,terms,stopFrom},second={...rest,stopFrom,terms};
  expect(JSON.stringify(first)).not.toBe(JSON.stringify(second));
  expect(agreementSnapshotHash(first)).toBe(agreementSnapshotHash(second));
  expect(agreementSnapshotHash(first)).not.toBe(agreementSnapshotHash({...second,successorId:"recurring_two"}));
  expect(agreementSnapshotHash(first)).not.toBe(agreementSnapshotHash({...second,revision:2}));
  expect(agreementSnapshotHash(first)).not.toBe(agreementSnapshotHash({...second,terms:[{...terms[0],amountPaise:200}]}));
});
