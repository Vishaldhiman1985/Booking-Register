"use strict";
const { readFileSync } = require("node:fs");
const { resolve } = require("node:path");
const { runInContext } = require("node:vm");
const assert = require("node:assert/strict");
const test = require("node:test");
const { JSDOM } = require("jsdom");
const root = resolve(__dirname, "../..");
const source = readFileSync(resolve(root,"admin/app.js"),"utf8");
const page = readFileSync(resolve(root,"admin/index.html"),"utf8");
const base = {hotelId:"test-account",hotelName:"Existing account title",ownerEmail:"owner@example.invalid",
  status:"ACTIVE",maxUsers:2,activeUsers:1,planId:"starter_199_monthly",accessUntilMillis:1700000000000};
const profile = {accountId:base.hotelId,organisationName:"Demo <img src=x>",ownerName:"Synthetic Owner",
  ownerMobile:"+1 202 555 0123",organisationPhone:"+1 202 555 0124",
  inventoryStatus:"ok",propertyCount:2,listedRooms:5,unassignedRooms:0,
  properties:[{name:"Pine Demo",listedRooms:3,disabledRooms:0},{name:"Hill Demo",listedRooms:2,disabledRooms:1}],
  whatsappDigits:"12025550123",whatsappSource:"Registered owner mobile"};
const waitFor = async condition => {
  for (let i=0;i<80;i++) {
    if(condition()) return;
    await new Promise(resolve=>setTimeout(resolve,5));
  }
  assert.fail("Timed out waiting for admin state");
};
async function setup(callDetails, options={}) {
  // Never load any CDN script or real Firebase config. Run real app.js with
  // only its Firebase adapter and dynamic import replaced by local test doubles.
  const module = await import("../../admin/customer-details.mjs");
  const dom = new JSDOM(page,{runScripts:"outside-only",url:"http://localhost/"});
  const auth = {currentUser:{uid:"synthetic-admin"}};
  const calls=[], opened=[], writes=[];
  let onAuth;
  const adapters = {
    initializeApp:()=>({}),getAuth:()=>auth,getFunctions:()=>({}),
    onAuthStateChanged:(_auth,cb)=>{onAuth=cb;},
    signOut:async()=>{auth.currentUser=null;onAuth(null);},
    signInWithEmailAndPassword:()=>{throw Error("No actual login in test")},
    loadDetailsModule:() => options.importFails ? Promise.reject(Error("Missing optional module")) : Promise.resolve(module),
    httpsCallable:(_fn,name)=>async args=>{
      calls.push(name);
      if(name==="listHotelAccounts") return {data:{hotels:[base]}};
      if(name==="listAdminCustomerDirectory") return callDetails(args);
      if(name==="setHotelSubscription" && options.allowSyntheticSave) {
        writes.push(args);
        return {data:{ok:true}};
      }
      throw Error("Unexpected existing write operation "+name);
    },
    open:(...args)=>{opened.push(args);}
  };
  const context=dom.getInternalVMContext();
  Object.assign(context,adapters);
  dom.window.open=adapters.open;
  const script=source.replace(/import\s+[\s\S]*?\s+from\s+"https:\/\/www\.gstatic\.com\/[^"]+";\s*/g,"")
    .replace('import("./customer-details.mjs")','loadDetailsModule()');
  assert.equal(script.includes("https://www.gstatic.com"),false);
  runInContext(script,context);
  onAuth(auth.currentUser);
  await waitFor(()=>dom.window.document.querySelector("#hotelList .hotel-card"));
  return {dom,auth,onAuth,calls,opened,writes,doc:dom.window.document};
}
test("existing card is usable before optional details and enrichment does not reset subscription edits", async()=>{
  let resolveDetails;
  const requested=new Promise(resolve=>{resolveDetails=resolve});
  const h=await setup(()=>requested);
  try {
    const card=h.doc.querySelector("#hotelList .hotel-card");
    assert.equal(card.querySelector(".hotel-name").textContent,base.hotelName);
    assert.equal(card.querySelector(".users").textContent,"1/2");
    assert.equal(card.querySelector(".plan-id").textContent,base.planId);
    assert.equal(card.querySelector(".save-button").disabled,false);
    card.querySelector(".max-users-input").value="8";
    card.querySelector(".access-days-input").value="90";
    resolveDetails({data:{customers:[profile],nextCursor:null}});
    await waitFor(()=>!card.querySelector(".customer-details-content").classList.contains("hidden"));
    assert.equal(h.doc.querySelector("#hotelList .hotel-card"),card);
    assert.equal(card.querySelector(".max-users-input").value,"8");
    assert.equal(card.querySelector(".access-days-input").value,"90");
    assert.match(card.querySelector(".customer-organisation").textContent,/Demo <img src=x>/);
    assert.equal(card.querySelector("img"),null);
    assert.equal(card.querySelector(".customer-property-summary").textContent,"2 properties · 5 listed rooms");
    assert.equal(card.querySelectorAll(".customer-property-list li").length,2);
    card.querySelector(".customer-whatsapp-button").click();
    assert.deepEqual(h.opened,[["https://wa.me/12025550123","_blank","noopener,noreferrer"]]);
    assert.deepEqual(h.calls,["listHotelAccounts","listAdminCustomerDirectory"]);
    h.doc.querySelector("#searchInput").value="Pine Demo";
    h.doc.querySelector("#searchInput").dispatchEvent(new h.dom.window.Event("input"));
    assert.equal(h.doc.querySelectorAll("#hotelList .hotel-card").length,1);
    // Logout removes cards and clears pending/read-only information.
    h.auth.currentUser=null;h.onAuth(null);
    assert.equal(h.doc.querySelectorAll("#hotelList .hotel-card").length,0);
    assert.equal(h.doc.querySelector("#dashboardView").classList.contains("hidden"),true);
  } finally {h.dom.window.close();}
});
test("reporting failure or missing module does not prevent viewing or using original admin cards",async()=>{
  for(const options of [{},{importFails:true}]){
    const h=await setup(async()=>{throw Error("unavailable")},options);
    try{
      await waitFor(()=>h.doc.querySelector("#hotelList .customer-details-status").textContent.includes("unavailable"));
      const card=h.doc.querySelector("#hotelList .hotel-card");
      assert.equal(card.querySelector(".hotel-name").textContent,base.hotelName);
      assert.equal(card.querySelector(".save-button").disabled,false);
      assert.equal(card.querySelector(".customer-whatsapp-button").disabled,true);
      assert.equal(h.doc.querySelector("#dashboardMessage").textContent,"");
    }finally{h.dom.window.close();}
  }
});
test("logout during enrichment invalidates the response rather than showing stale customer information",async()=>{
  let finish;
  const h=await setup(()=>new Promise(resolve=>{finish=resolve}));
  try{
    await waitFor(()=>!!finish);
    h.auth.currentUser=null;h.onAuth(null);
    finish({data:{customers:[profile],nextCursor:null}});
    await new Promise(resolve=>setTimeout(resolve,20));
    assert.equal(h.doc.querySelectorAll("#hotelList .hotel-card").length,0);
    assert.equal(h.doc.body.textContent.includes("Synthetic Owner"),false);
  }finally{h.dom.window.close();}
});
test("missing and invalid mobile values disable messaging; unknown totals are not shown as zero",async()=>{
  const h=await setup(async()=>({data:{customers:[{...profile,ownerMobile:null,organisationPhone:null,
    whatsappDigits:"javascript:alert(1)",inventoryStatus:"unavailable",listedRooms:null,propertyCount:null}],nextCursor:null}}));
  try{
    const card=h.doc.querySelector("#hotelList .hotel-card");
    await waitFor(()=>!card.querySelector(".customer-details-content").classList.contains("hidden"));
    assert.equal(card.querySelector(".customer-owner-mobile").textContent,"Registered owner mobile: Not provided");
    assert.match(card.querySelector(".customer-property-summary").textContent,/unavailable/);
    assert.equal(card.querySelector(".customer-whatsapp-button").disabled,true);
    card.querySelector(".customer-whatsapp-button").click();assert.equal(h.opened.length,0);
  }finally{h.dom.window.close();}
});
test("optional details pagination rejects invalid cursors, duplicate IDs and cancels stale requests",async()=>{
  const {loadCustomerDetails}=await import("../../admin/customer-details.mjs");
  const calls=[];
  const result=await loadCustomerDetails(async ({cursor})=>{
    calls.push(cursor);
    return {data:cursor===null?{customers:[profile],nextCursor:"next"}:{customers:[{...profile,accountId:"second"}],nextCursor:null}};
  },()=>true);
  assert.deepEqual(calls,[null,"next"]);assert.equal(result.size,2);
  await assert.rejects(loadCustomerDetails(async({cursor})=>({data:{customers:[profile],nextCursor:"repeat"}}),()=>true));
  assert.equal(await loadCustomerDetails(()=>{throw Error("must not call")},()=>false),null);
});

test("existing subscription Save still sends its original payload to the mocked existing endpoint", async()=>{
  const h=await setup(async()=>({data:{customers:[profile],nextCursor:null}}),{allowSyntheticSave:true});
  try{
    const card=h.doc.querySelector("#hotelList .hotel-card");
    await waitFor(()=>!card.querySelector(".customer-details-content").classList.contains("hidden"));
    card.querySelector(".status-select").value="TRIALING";
    card.querySelector(".max-users-input").value="4";
    card.querySelector(".access-days-input").value="7";
    const now=Date.now();
    card.querySelector(".save-button").click();
    await waitFor(()=>h.writes.length===1);
    const payload=h.writes[0];
    assert.equal(payload.hotelId,base.hotelId);
    assert.equal(payload.status,"TRIALING");
    assert.equal(payload.maxUsers,4);
    assert.equal(payload.planId,base.planId);
    assert.ok(payload.accessUntilMillis >= now + 7*86400000);
    assert.ok(payload.accessUntilMillis <= Date.now() + 7*86400000);
    assert.equal(h.calls.filter(name=>name==="setHotelSubscription").length,1);
  }finally{h.dom.window.close();}
});
