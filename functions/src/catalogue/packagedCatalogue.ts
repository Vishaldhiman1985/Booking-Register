import { readFileSync } from "node:fs";
import { resolve } from "node:path";
/** Compiled functions and repository tests consume the same generated deployment assets. */
export function readCatalogueAsset(name:"expense-master.json"|"purchase-master.json"|"purchase-unit-defaults.json"):string{
  return readFileSync(resolve(__dirname,"../../lib/catalogue-seed",name),"utf8");
}
