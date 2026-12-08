import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { test, expect } from "vitest";
import { defaultType, fuelAllows } from "../src/catalogue/demoCatalogueTypePolicy";
import { active, eligible, reviewIds, stockOwner } from "../src/catalogue/demoCataloguePreference";
import { normalized } from "../src/catalogue/demoCatalogueCustom";

const root = resolve(__dirname, "../../app/src");
const asset = (name:string) => JSON.parse(readFileSync(resolve(root, "main/assets/catalogue", name), "utf8"));
const expense = asset("expense-master.json"), purchase = asset("purchase-master.json"), units = asset("purchase-unit-defaults.json");
type Item = {id:string;categoryId:string;name:string;unit:string;active:boolean};
type Category = {code:string;visible_in_small_hotel_preset:boolean;types:{code:string;enabled_by_default:boolean}[]};
const items:Item[] = purchase.items, categories:Category[] = expense.categories;
const rows = readFileSync(resolve(root, "test/resources/catalogue-policy-v1.tsv"), "utf8").trimEnd().split("\n").map(x=>x.split("\t"));
const fuel = ["HE0604","HE0605","HE0606","HE0610"];

test("all 175 type defaults and physical coverage match shared contract", ()=>{
  const actual = categories.flatMap(c=>c.types.map(t=>{
    const p=defaultType(t.code), enabled=active("DEFAULT",c.visible_in_small_hotel_preset)&&active("DEFAULT",t.enabled_by_default);
    return ["TYPE",t.code,p.department,String(p.stockable),p.groupIds.join(",")||"-","REVIEW_REQUIRED",String(enabled),
      String(enabled&&c.code!=="HC01"),String(p.stockable?items.filter(i=>p.groupIds.includes(i.categoryId)&&eligible(t.code,i)).length:0)];
  }));
  expect(actual).toHaveLength(175);expect(actual).toEqual(rows.filter(r=>r[0]==="TYPE"));
});

test("all 1318 item defaults, quarantines and fuel rules match shared contract", ()=>{
  const actual=items.map(i=>["ITEM",i.id,i.unit,units[i.id].purchase,stockOwner(i),String(reviewIds.has(i.id)),
    String(eligible("HE0201",i)),...fuel.map(c=>String(fuelAllows(c,i)))]);
  expect(actual).toHaveLength(1318);expect(actual).toEqual(rows.filter(r=>r[0]==="ITEM"));
});

test("representative Unicode normalization", ()=>{
  for(const [input,expected] of [["Demo--special GROUP","demo special group"],["  आलू / ALOO ","आलू aloo"],["Café  १२","café १२"],["---",""]])
    expect(normalized(input)).toBe(expected);
});
