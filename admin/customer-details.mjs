// Independent read-only companion to the existing admin card.
// It does not modify the original account data or subscription controls.
export async function loadCustomerDetails(call, stillCurrent) {
  const profiles = new Map();
  let cursor = null;
  const seenCursors = new Set();
  do {
    if (!stillCurrent()) return null;
    const result = await call({ cursor });
    if (!stillCurrent()) return null;
    const page = result?.data;
    if (!Array.isArray(page?.customers) || page.customers.length > 20) {
      throw Error("Invalid customer directory response");
    }
    for (const profile of page.customers) {
      if (typeof profile?.accountId !== "string" || !profile.accountId || profiles.has(profile.accountId)) {
        throw Error("Invalid customer directory record");
      }
      profiles.set(profile.accountId, profile);
    }
    const next = page.nextCursor;
    if (next !== null && (typeof next !== "string" || !next || seenCursors.has(next) || !page.customers.length)) {
      throw Error("Invalid customer directory cursor");
    }
    if (next !== null) seenCursors.add(next);
    cursor = next;
    if (profiles.size > 2000) throw Error("Customer directory size limit");
  } while (cursor !== null);
  return profiles;
}

export function customerSearchFields(profile) {
  if (!profile) return [];
  return [profile.organisationName, profile.ownerName, profile.ownerEmail,
    profile.ownerMobile, profile.organisationPhone,
    ...(Array.isArray(profile.properties) ? profile.properties.map(property => property?.name) : [])]
    .filter(value => typeof value === "string");
}

function safeText(value) {
  return typeof value === "string" && value.trim() ? value : "Not provided";
}

export function paintCustomerDetails(card, profile, state) {
  const status = card.querySelector(".customer-details-status");
  const content = card.querySelector(".customer-details-content");
  if (!status || !content) return;
  const text = (selector, value) => { content.querySelector(selector).textContent = value; };
  const propertyList = content.querySelector(".customer-property-list");
  const button = content.querySelector(".customer-whatsapp-button");
  // Drop stale details and handlers before any loading/error/identity transition.
  for (const selector of [".customer-organisation", ".customer-owner", ".customer-owner-mobile",
    ".customer-organisation-phone", ".customer-property-summary", ".customer-room-note", ".customer-whatsapp-note"]) {
    text(selector, "");
  }
  propertyList.replaceChildren();
  button.disabled = true;
  button.onclick = null;
  const ready = state === "ready" && !!profile;
  content.classList.toggle("hidden", !ready);
  status.classList.toggle("hidden", ready);
  if (!ready) {
    status.textContent = state === "loading" ? "Additional information loading..." : "Additional information unavailable.";
    return;
  }
  text(".customer-organisation", "Organisation: " + safeText(profile.organisationName));
  text(".customer-owner", "Registered owner: " + safeText(profile.ownerName));
  text(".customer-owner-mobile", "Registered owner mobile: " + safeText(profile.ownerMobile));
  text(".customer-organisation-phone", "Organisation contact: " + safeText(profile.organisationPhone));
  const countsAvailable = profile.inventoryStatus === "ok" &&
    Number.isSafeInteger(profile.propertyCount) && Number.isSafeInteger(profile.listedRooms) &&
    profile.propertyCount >= 0 && profile.listedRooms >= 0;
  if (countsAvailable) {
    text(".customer-property-summary", profile.propertyCount + " properties · " + profile.listedRooms + " listed rooms");
    const add = (name, count, disabled = 0) => {
      const item = card.ownerDocument.createElement("li");
      item.textContent = safeText(name) + " — " + count + (count === 1 ? " room" : " rooms") +
        (disabled ? " (" + disabled + " disabled)" : "");
      propertyList.append(item);
    };
    for (const property of Array.isArray(profile.properties) ? profile.properties : []) {
      if (Number.isSafeInteger(property?.listedRooms) && property.listedRooms >= 0) {
        const disabled = Number.isSafeInteger(property.disabledRooms) && property.disabledRooms > 0 ? property.disabledRooms : 0;
        add(property.name, property.listedRooms, disabled);
      }
    }
    if (Number.isSafeInteger(profile.unassignedRooms) && profile.unassignedRooms > 0) add("Legacy / unassigned", profile.unassignedRooms);
    text(".customer-room-note", "Listed rooms exclude retired and deleted rooms.");
  } else {
    text(".customer-property-summary", "Property and room totals unavailable.");
  }
  const digits = profile.whatsappDigits;
  if (typeof digits === "string" && /^[1-9]\d{7,14}$/.test(digits)) {
    const target = "https://wa.me/" + digits;
    text(".customer-whatsapp-note", "WhatsApp contact: " + safeText(profile.whatsappSource) +
      ". Opens a chat; you send the message manually.");
    button.disabled = false;
    button.onclick = () => card.ownerDocument.defaultView.open(target, "_blank", "noopener,noreferrer");
  } else {
    text(".customer-whatsapp-note", "WhatsApp unavailable: no usable number recorded.");
  }
}
