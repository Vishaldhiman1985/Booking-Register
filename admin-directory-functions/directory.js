"use strict";

const PAGE_SIZE = 20;
const MAX_PROPERTIES = 500;
const MAX_ROOMS = 2500;
const STAGING = "booking-register-staging";
const DEMO = "demo-booking-register-admin-directory";

function text(value) {
  return typeof value === "string" ? value.trim().slice(0, 512) : "";
}
function deleted(value) {
  return value === true || value === 1 ||
    (typeof value === "string" && ["true", "1"].includes(value.trim().toLowerCase()));
}

// Only an explicit platform admin claim grants access. Do not trust client inputs,
// account roles, or unverified email addresses. Read live Auth record to check revocation.
function authorizedAdmin(user) {
  return !!user && user.disabled !== true &&
    user.customClaims?.platformAdmin === true;
}
function validCursor(value) {
  return value === undefined || value === null ||
    (typeof value === "string" && value.length > 0 &&
      Buffer.byteLength(value, "utf8") <= 1500 &&
      !value.includes("/") && value !== "." && value !== ".." &&
      !/^__.*__$/.test(value));
}
function assertSafeRuntime(project, emulator, firestoreHost, authHost) {
  const local = (host) => /^((localhost|127\.0\.0\.1):\d+|\[::1\]:\d+)$/.test(host || "");
  if (emulator === true) {
    if (project !== DEMO || !local(firestoreHost) || !local(authHost)) {
      throw new Error("Only the isolated demo project and local emulators may run this directory.");
    }
  } else if (project !== STAGING || firestoreHost || authHost) {
    throw new Error("Directory is restricted to staging pending a separately approved production release.");
  }
}

// Explicit international numbers or ten-digit Indian mobiles only. Never guess a
// country code for other local formats. Do not infer that a number uses WhatsApp.
function whatsappDigits(value) {
  const raw = text(value);
  if (!raw || !/^\+?[0-9() .-]+$/.test(raw)) return null;
  const digits = raw.replace(/[^0-9]/g, "");
  if (raw.startsWith("+")) return /^[1-9]\d{7,14}$/.test(digits) ? digits : null;
  if (/^[6-9]\d{9}$/.test(digits)) return "91" + digits;
  if (/^91[6-9]\d{9}$/.test(digits)) return digits;
  return null;
}
function contact(ownerPhone, organisationPhone) {
  const owner = text(ownerPhone);
  const org = text(organisationPhone);
  return {
    ownerMobile: owner || null,
    organisationPhone: org || null,
    whatsappDigits: whatsappDigits(owner || org),
    whatsappSource: owner ? "Registered owner mobile" : org ? "Organisation contact" : null,
  };
}
function inAccount(record, hotelId) {
  return !record.hotelRemoteId || record.hotelRemoteId === hotelId;
}
function listedRoom(room) {
  return !deleted(room.isDeleted) &&
    text(room.lifecycleStatus).toUpperCase() !== "RETIRED" &&
    !!text(room.roomName);
}

function inventory(hotelId, properties, rooms, exceeded = false) {
  if (exceeded) {
    return { propertyCount: null, listedRooms: null, disabledRooms: null,
      unassignedRooms: null, properties: [], inventoryStatus: "limit-reached" };
  }
  const known = new Map();
  let inconsistent = false;
  for (const property of properties) {
    if (!inAccount(property, hotelId)) { inconsistent = true; continue; }
    if (deleted(property.isDeleted)) continue;
    if (!text(property.propertyName)) inconsistent = true;
    known.set(property.id, { name: text(property.propertyName) || null, listedRooms: 0, disabledRooms: 0 });
  }
  let listedRooms = 0, disabledRooms = 0, unassignedRooms = 0;
  for (const room of rooms) {
    if (!inAccount(room, hotelId)) { inconsistent = true; continue; }
    if (!deleted(room.isDeleted) && text(room.lifecycleStatus).toUpperCase() !== "RETIRED" && !text(room.roomName)) {
      inconsistent = true;
    }
    if (!listedRoom(room)) continue;
    const disabled = text(room.lifecycleStatus).toUpperCase() === "DISABLED";
    listedRooms++;
    if (disabled) disabledRooms++;
    const property = known.get(text(room.propertyRemoteId));
    if (!property) { unassignedRooms++; continue; }
    property.listedRooms++;
    if (disabled) property.disabledRooms++;
  }
  return {
    // Do not publish absolute totals for inconsistent data.
    propertyCount: inconsistent ? null : known.size,
    listedRooms: inconsistent ? null : listedRooms,
    disabledRooms: inconsistent ? null : disabledRooms,
    unassignedRooms: inconsistent ? null : unassignedRooms,
    properties: inconsistent ? [] : [...known.values()].sort((a,b) => (a.name || "").localeCompare(b.name || "")),
    inventoryStatus: inconsistent ? "inconsistent" : "ok",
  };
}
function customer({ hotelId, account, hotel, member, owner, properties, rooms, exceeded, inventoryAvailable }) {
  const dataAvailable = inventoryAvailable && Boolean(hotel) && !deleted(hotel.isDeleted);
  const summary = dataAvailable
    ? inventory(hotelId, properties, rooms, exceeded)
    : { propertyCount: null, listedRooms: null, disabledRooms: null, unassignedRooms: null,
      properties: [], inventoryStatus: "unavailable" };

  // HotelEntity.hotelName is explicitly labelled Organization Name in the Android UI.
  // "Booking Register" is the empty-form placeholder, not reliable customer data.
  const name = text(hotel?.hotelName) || text(account.hotelName);
  const orgName = name && name.toLowerCase() !== "booking register" ? name : null;
  const ownerMobile = text(owner?.phoneNumber) || null;
  return {
    accountId: hotelId,
    organisationName: orgName,
    ownerName: text(owner?.displayName) || text(member?.displayName) || null,
    ownerEmail: text(account.ownerEmail) || text(owner?.email) || null,
    status: text(account.status) || "UNKNOWN",
    ...contact(ownerMobile, hotel?.phone),
    ...summary,
  };
}

module.exports = { PAGE_SIZE, MAX_PROPERTIES, MAX_ROOMS, STAGING, DEMO,
  authorizedAdmin, validCursor, assertSafeRuntime, whatsappDigits, contact, inventory, customer };
