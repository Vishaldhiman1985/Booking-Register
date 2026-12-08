import { test,expect } from "vitest";
import { lifecycleTransition } from "../src/recurring/demoRecurringLifecycle";
import { AgreementRecord,agreementProfile } from "../src/recurring/demoRecurringProfile";
const record:AgreementRecord={hotelId:"demo-hotel",propertyId:"demo-a",agreementId:"recurring_one",revision:1,status:"DRAFT",stopFrom:null,
  profile:agreementProfile({name:"Demo lease",vendorId:"vendor_one",typeCode:"HE0503",department:"Rooms",
    schedule:{startDate:"2027-01-01",firstDueDate:"2027-01-31",endDate:"2027-06-30",frequency:"MONTHLY",anchorDay:31,endOfMonth:false},
    initial:{effectiveDate:"2027-01-31",amountPaise:100,tax:{treatment:"UNKNOWN",amountBasis:"UNKNOWN",declaredRateBps:null,sacHsn:"",reviewNote:""},reference:""},
    variableReason:"",notes:""})};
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
