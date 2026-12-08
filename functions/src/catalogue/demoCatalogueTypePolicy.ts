/** Approved Kotlin defaults mirrored for the demo server. Full cross-language parity gate pending. */
export const departments = ["Kitchen","F&B","Bar","Housekeeping","Rooms","Maintenance","Administration","Sales & Marketing","Services","Shared Operations"];
const groupsByType:Record<string,string[]> = {
  "HE0201": [
    "grocery",
    "vegetables",
    "dairy",
    "meat",
    "bakery",
    "beverages",
    "spices",
    "frozen"
  ],
  "HE0202": [
    "beverages"
  ],
  "HE0203": [
    "alcoholic"
  ],
  "HE0204": [
    "grocery",
    "bakery",
    "beverages",
    "frozen"
  ],
  "HE0301": [
    "kitchen"
  ],
  "HE0302": [
    "cleaning"
  ],
  "HE0303": [
    "disposables"
  ],
  "HE0304": [
    "kitchen"
  ],
  "HE0305": [
    "laundry",
    "linen"
  ],
  "HE0310": [
    "services"
  ],
  "HE0401": [
    "laundry",
    "linen"
  ],
  "HE0402": [
    "guest"
  ],
  "HE0403": [
    "cleaning",
    "housekeeping",
    "disposables"
  ],
  "HE0404": [
    "beverages",
    "dairy",
    "guest"
  ],
  "HE0405": [
    "linen"
  ],
  "HE0407": [
    "guest"
  ],
  "HE0411": [
    "decor",
    "garden"
  ],
  "HE0604": [
    "fuel"
  ],
  "HE0605": [
    "fuel"
  ],
  "HE0606": [
    "fuel",
    "garden"
  ],
  "HE0610": [
    "fuel",
    "garden"
  ],
  "HE0110": [
    "uniforms"
  ],
  "HE0702": [
    "hardware"
  ],
  "HE0703": [
    "plumbing"
  ],
  "HE0704": [
    "electrical"
  ],
  "HE0707": [
    "kitchen"
  ],
  "HE0708": [
    "pool"
  ],
  "HE0709": [
    "garden"
  ],
  "HE0712": [
    "hardware",
    "electrical",
    "plumbing"
  ],
  "HE0713": [
    "furniture"
  ],
  "HE0716": [
    "hardware"
  ],
  "HE1011": [
    "it"
  ],
  "HE1106": [
    "office"
  ],
  "HE1109": [
    "office"
  ],
  "HE1307": [
    "housekeeping"
  ],
  "HE1701": [
    "guest"
  ],
  "HE1703": [
    "disposables",
    "decor"
  ],
  "HE1708": [
    "beverages",
    "grocery"
  ]
};
const initiallyStockable = new Set(["HE0201","HE0202","HE0203","HE0204","HE0302","HE0303","HE0402","HE0403","HE0404","HE0405","HE0407","HE0604","HE0605","HE0606","HE0610","HE1708"]);

export function defaultType(code:string){
  const department = ["HE0201","HE0204"].includes(code) ? "Kitchen" :
    code==="HE0202" ? "F&B" : code==="HE0203" ? "Bar" :
    ["HE0402","HE0403","HE0404","HE0405","HE0401","HE0407"].includes(code) ? "Housekeeping" :
    code.startsWith("HE03") ? "F&B" : /^(HE04|HE05|HE08)/.test(code) ? "Rooms" :
    code.startsWith("HE07") ? "Maintenance" : code.startsWith("HE09") ? "Sales & Marketing" :
    code.startsWith("HE17") ? "Services" : /^(HE01|HE10|HE11|HE12|HE15|HE16)/.test(code) ?
    "Administration" : "Shared Operations";
  return {department,stockable:initiallyStockable.has(code),groupIds:[...(groupsByType[code]??[])].sort()};
}
export function fuelAllows(code:string,item:{id:string;categoryId:string}):boolean {
  if(!["HE0604","HE0605","HE0606","HE0610"].includes(code))return true;
  if(item.categoryId==="garden")return ["master_1126","master_1127"].includes(item.id)&&["HE0606","HE0610"].includes(code);
  if(item.categoryId==="fuel"){
    if(code==="HE0604")return !["fuel_diesel","fuel_coal"].includes(item.id);
    if(code==="HE0605")return !["fuel_lpg_refill","fuel_coal"].includes(item.id);
  }
  return true;
}
