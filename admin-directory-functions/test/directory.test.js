"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const { authorizedAdmin, validCursor, assertSafeRuntime, whatsappDigits, customer, inventory, contact, STAGING, DEMO } = require("../directory");

const property = (id, name, extra = {}) => ({ id, propertyName: name, hotelRemoteId: "A", ...extra });
const room = (propertyRemoteId, extra = {}) => ({ propertyRemoteId, roomName: "101", hotelRemoteId: "A", ...extra });

test("only an active explicitly claimed platform administrator is authorised", () => {
  assert.equal(authorizedAdmin(null), false);
  assert.equal(authorizedAdmin({ customClaims: { role: "OWNER" } }), false);
  assert.equal(authorizedAdmin({ customClaims: { platformAdmin: "true" } }), false);
  assert.equal(authorizedAdmin({ disabled: true, customClaims: { platformAdmin: true } }), false);
  assert.equal(authorizedAdmin({ disabled: false, customClaims: { platformAdmin: true } }), true);
});
test("runtime blocks production, remote emulators, mixed and unknown environments", () => {
  assert.doesNotThrow(() => assertSafeRuntime(STAGING, false));
  assert.doesNotThrow(() => assertSafeRuntime(DEMO, true, "127.0.0.1:8180", "127.0.0.1:9199"));
  assert.throws(() => assertSafeRuntime("booking-register-aadd3", false));
  assert.throws(() => assertSafeRuntime(STAGING, true, "127.0.0.1:8180", "127.0.0.1:9199"));
  assert.throws(() => assertSafeRuntime(DEMO, false));
  assert.throws(() => assertSafeRuntime(DEMO, true, "example.org:8180", "127.0.0.1:9199"));
  assert.throws(() => assertSafeRuntime(STAGING, false, "localhost:8180"));
  assert.throws(() => assertSafeRuntime(undefined, false));
});
test("page cursors are bounded document identifiers", () => {
  for (const item of [null, undefined, "hotel_synthetic"]) assert.equal(validCursor(item), true);
  for (const item of ["", "../x", ".", "..", "__x__", "a".repeat(1501), 5, {}]) assert.equal(validCursor(item), false);
});
test("explicit international or Indian mobile formats only; never accept injected URLs", () => {
  for (const [input, expected] of [
    ["+1 (202) 555-0123","12025550123"], ["98765 43210","919876543210"],
    ["+91 98765 43210","919876543210"], ["919876543210","919876543210"],
    ["1234",null], ["+91 98765 43210 ext 1",null], ["javascript:alert(1)",null],
    ["+91/98765/43210",null], ["",null], [null,null], [9999999999,null],
    ["+0123456789",null], ["1234567890",null]
  ]) assert.equal(whatsappDigits(input), expected, String(input));
});
test("contact distinguishes registered owner number from organisation contact", () => {
  assert.deepEqual(contact("+1 202 555 0123", "9876543210"), {
    ownerMobile:"+1 202 555 0123",organisationPhone:"9876543210",whatsappDigits:"12025550123",whatsappSource:"Registered owner mobile",
  });
  assert.equal(contact(null, "9876543210").whatsappSource, "Organisation contact");
  assert.equal(contact(null, "not usable").whatsappDigits, null);
  assert.equal(contact(null, null).whatsappSource, null);
});
test("room counts reconcile for multi-property, disabled, deleted, retired and legacy inventory", () => {
  const result = inventory("A", [property("p1","Alpha"), property("p2","Beta"), property("old","Deleted",{ isDeleted:true })], [
    room("p1"), room("p1",{lifecycleStatus:"DISABLED"}), room("p2"),
    room("p2",{lifecycleStatus:"RETIRED"}), room("p2",{isDeleted:true}),
    room(null), room("old"), room("absent")
  ]);
  assert.equal(result.inventoryStatus,"ok");
  assert.equal(result.propertyCount,2);
  assert.equal(result.listedRooms,6);
  assert.equal(result.disabledRooms,1);
  assert.equal(result.unassignedRooms,3);
  assert.deepEqual(result.properties, [
    {name:"Alpha",listedRooms:2,disabledRooms:1}, {name:"Beta",listedRooms:1,disabledRooms:0}
  ]);
  assert.equal(result.properties.reduce((sum,p) => sum + p.listedRooms, result.unassignedRooms), result.listedRooms);
});
test("known empty inventory is zero, all-unassigned legacy is not invented as a property", () => {
  assert.equal(inventory("A", [], []).listedRooms,0);
  const legacy = inventory("A",[],[room(null)]);
  assert.equal(legacy.propertyCount,0);
  assert.equal(legacy.listedRooms,1);
  assert.equal(legacy.unassignedRooms,1);
});
test("cross-account data, incomplete or truncated inventory cannot produce misleading totals", () => {
  for (const result of [
    inventory("A",[property("p1","Alpha",{hotelRemoteId:"B"})],[]),
    inventory("A",[],[room(null,{hotelRemoteId:"B"})]),
    inventory("A",[],[room(null,{roomName:""})]),
    inventory("A",[],[],true)
  ]) {
    assert.notEqual(result.inventoryStatus,"ok");
    assert.equal(result.listedRooms,null);
    assert.equal(result.propertyCount,null);
    assert.deepEqual(result.properties,[]);
  }
});
test("customer projection does not leak account fields, property details or Auth sensitive data", () => {
  const result = customer({
    hotelId:"A",account:{ownerEmail:"owner@example.invalid",status:"ACTIVE",secret:"not-returned"},
    hotel:{hotelName:"Synthetic Group",phone:"9876543210",gstNumber:"not-returned"},
    member:{displayName:"Member"},owner:{displayName:"Synthetic Owner",phoneNumber:"+12025550123",passwordHash:"not-returned"},
    properties:[property("p1","Alpha",{address:"not-returned"})],rooms:[room("p1")],inventoryAvailable:true,
  });
  assert.equal(result.organisationName,"Synthetic Group");
  assert.equal(result.ownerName,"Synthetic Owner");
  assert.equal(result.ownerEmail,"owner@example.invalid");
  assert.equal(result.listedRooms,1);
  assert.equal(JSON.stringify(result).includes("not-returned"),false);
});
test("missing or deleted hotel and placeholder organisation are not represented as zero or fake names", () => {
  const base = {hotelId:"A",account:{},member:null,owner:null,properties:[],rooms:[],inventoryAvailable:true};
  assert.equal(customer({...base,hotel:null}).listedRooms,null);
  assert.equal(customer({...base,hotel:{hotelName:"Booking Register"}}).organisationName,null);
  assert.equal(customer({...base,hotel:{isDeleted:true}}).inventoryStatus,"unavailable");
  assert.equal(customer({...base,hotel:{}}).ownerMobile,null);
});
