// Build artifact only: Android catalogue assets remain the single editable source.
const {mkdirSync,copyFileSync}=require("node:fs");
const {resolve}=require("node:path");
const source=resolve(__dirname,"../../app/src/main/assets/catalogue");
const target=resolve(__dirname,"../lib/catalogue-seed");
mkdirSync(target,{recursive:true});
for(const name of ["expense-master.json","purchase-master.json","purchase-unit-defaults.json"]){
  copyFileSync(resolve(source,name),resolve(target,name));
}
