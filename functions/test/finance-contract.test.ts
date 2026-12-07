import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { describe, expect, test } from "vitest";
import { balanced, businessDate, command, date, eventKey, fingerprint, id, managementPeriods, paise } from "../src/finance/financeContract";
const rows = readFileSync(resolve(__dirname,"../../app/src/test/resources/finance-step2e.tsv"),"utf8")
  .split(/\r?\n/).filter(s => s.length && !s.startsWith("#")).map(s => s.split("\t"));
describe("finance shared contract", () => {
  test.each(rows)("%s %s", (kind, value, expected) => {
    if (kind === "period") expect(Object.values(managementPeriods(value)).join("|")).toBe(expected);
    else if (kind === "instant") expect(businessDate(Number(value))).toBe(expected);
    else {
      const action = () => kind === "paise" ? paise(Number(value)) : kind === "id" ? id(value) : date(value);
      if (expected === "OK") expect(action).not.toThrow();
      else expect(action).toThrow();
    }
  });
  test("checked positive balanced totals and strict fields", () => {
    const lines = [{accountId:"a",side:"DEBIT",paise:100},{accountId:"b",side:"CREDIT",paise:100}];
    expect(balanced(lines)).toHaveLength(2);
    expect(() => balanced([{...lines[0],paise:101},lines[1]])).toThrow();
    expect(() => balanced([{...lines[0],paise:0},{...lines[1],paise:0}])).toThrow();
    expect(() => balanced([...lines.map(x=>({...x,paise:Number.MAX_SAFE_INTEGER})),...lines])).toThrow();
    expect(() => balanced([{...lines[0],side:"BAD"},lines[1]])).toThrow();
  });
  test("canonical identity ignores revision and retry id; replay fingerprint does not", () => {
    const c = command({hotelId:"h",propertyId:"p",operationId:"op",kind:"POST",sourceId:"s",
      sourceRevision:1,eventDate:"2030-04-01",postingDate:"2030-04-01",recognitionDate:"2030-04-01"});
    const changed = command({...c,sourceRevision:2,operationId:"new"});
    expect(eventKey(c)).toBe(eventKey(changed));
    expect(fingerprint(c,"u")).not.toBe(fingerprint(changed,"u"));
    expect(fingerprint(c,"u")).not.toBe(fingerprint(c,"v"));
    expect(() => command({...c,lines:[]})).toThrow();
    expect(() => command({...c,sourceRevision:1.5})).toThrow();
    expect(() => command({...c,kind:"OTHER"})).toThrow();
  });
});
