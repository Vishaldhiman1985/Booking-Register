import {DocumentReference, QueryDocumentSnapshot, Timestamp, Transaction} from "firebase-admin/firestore";
import {HttpsError} from "firebase-functions/v2/https";

const recurringKey = (id: string) => "recurring_" + id;
const dateOf = (value: Timestamp) => value.toDate().toISOString().slice(0, 10);
const atMidnight = (day: string) => Timestamp.fromDate(new Date(day + "T00:00:00Z"));

function requireState(condition: unknown, message: string): asserts condition {
    if (!condition) throw new HttpsError("failed-precondition", message);
}

function paise(value: unknown): number {
    requireState(typeof value === "number" && Number.isSafeInteger(value) && value >= 0, "Payment amounts do not reconcile");
    return value;
}

type VendorScope = {hotelRemoteId: string; propertyKey: string};
type Allocation = {billId: string; amountPaise: number};
type Bill = {
    document: QueryDocumentSnapshot; key: string; date: string; due: string; paid: number;
    amount: number; contractId?: string;
};

async function bounded(tx: Transaction, query: FirebaseFirestore.Query, limit = 1000) {
    const rows = await tx.get(query.limit(limit + 1));
    requireState(rows.size <= limit, "Too many vendor records to settle together");
    return rows.docs;
}

// Resolve historical contract liabilities by the verified contract linkage, never by display name.
export async function linkedVendorContracts(tx: Transaction, root: DocumentReference, vendorId: string) {
    return bounded(tx, root.collection("peopleContracts").where("vendorId", "==", vendorId), 100);
}

export async function linkedPayments(
    tx: Transaction, root: DocumentReference, contracts: QueryDocumentSnapshot[]
) {
    const docs: QueryDocumentSnapshot[] = [];
    for (let at = 0; at < contracts.length; at += 25) {
        const ids = contracts.slice(at, at + 25).map(contract => contract.id);
        docs.push(...await bounded(tx, root.collection("peoplePayments").where("sourceId", "in", ids), 5000));
    }
    return docs.filter(payment => payment.get("party") === "PAYEE");
}

type Command = {
    vendorId: string; amount: number; date: string; method: string; reference: string;
    reviewed: Allocation[]; op: string; uid: string; stamp: FirebaseFirestore.FieldValue;
};

export async function postVendorAccount(
    tx: Transaction, root: DocumentReference, scope: VendorScope, command: Command
) {
    const {vendorId, amount, date, method, reference, reviewed, op, uid, stamp} = command;
    const bills = root.collection("bills");
    const payments = root.collection("payments");
    const peoplePayments = root.collection("peoplePayments");
    const [vendor, direct, contracts] = await Promise.all([
        tx.get(root.collection("vendors").doc(vendorId)),
        bounded(tx, bills.where("vendorId", "==", vendorId)),
        linkedVendorContracts(tx, root, vendorId)
    ]);
    requireState(vendor.exists && scope.hotelRemoteId === vendor.get("hotelRemoteId") &&
        scope.propertyKey === vendor.get("propertyKey"), "Vendor unavailable");

    if (reference) {
        const [cash, advances, contractCash] = await Promise.all([
            bounded(tx, payments.where("vendorId", "==", vendorId), 5000),
            bounded(tx, root.collection("vendorAdvances").where("vendorId", "==", vendorId), 5000),
            linkedPayments(tx, root, contracts)
        ]);
        requireState(![...cash, ...advances, ...contractCash].some(record =>
            record.get("method") === method && String(record.get("reference") ?? "").trim() === reference),
        "Reference already recorded for this vendor and method");
    }

    const open: Bill[] = direct.filter(row => row.get("discarded") !== true).map(document => {
        requireState(document.get("hotelRemoteId") === scope.hotelRemoteId &&
            document.get("propertyKey") === scope.propertyKey, "Bill property does not match the vendor");
        const billDate = dateOf(document.get("date"));
        const paid = paise(document.get("paidPaise"));
        const billAmount = paise(document.get("amountPaise"));
        return {document, key: document.id, date: billDate, due: billDate, amount: billAmount, paid};
    });
    for (let at = 0; at < contracts.length; at += 25) {
        const ids = contracts.slice(at, at + 25).map(contract => contract.id);
        const rows = await bounded(tx, root.collection("peopleCharges").where("sourceId", "in", ids));
        open.push(...rows.filter(document => document.get("kind") === "FIXED").map(document => ({
            document, key: recurringKey(document.id), date: String(document.get("date")),
            due: String(document.get("dueDate") ?? document.get("date")),
            amount: paise(document.get("amount")), paid: paise(document.get("paid")),
            contractId: String(document.get("sourceId"))
        })));
    }
    requireState(open.every(bill => bill.paid <= bill.amount), "An outstanding bill does not reconcile");
    const ordered = open.filter(bill => bill.date <= date).sort((a, b) =>
        a.date.localeCompare(b.date) || a.due.localeCompare(b.due) || (a.key < b.key ? -1 : a.key === b.key ? 0 : 1));
    let remaining = amount;
    const planned: {bill: Bill; applied: number}[] = [];
    for (const bill of ordered) {
        const applied = Math.min(bill.amount - bill.paid, remaining);
        if (applied > 0) {
            planned.push({bill, applied});
            remaining -= applied;
        }
        if (remaining === 0) break;
    }
    requireState(remaining === 0 && planned.length > 0 && planned.length <= 200,
        "Payment exceeds current outstanding dues or applies to too many bills");
    const allocations = planned.map(({bill, applied}) => ({billId: bill.key, amountPaise: applied}));
    requireState(JSON.stringify(allocations) === JSON.stringify(reviewed),
        "Outstanding bills changed. Refresh and review payment again.");

    const groupTotals = new Map<string, number>();
    for (const {bill, applied} of planned) {
        const key = bill.contractId ?? "";
        groupTotals.set(key, (groupTotals.get(key) ?? 0) + applied);
    }
    const cash = {method, reference, vendorBatchId: op, vendorBatchAmount: amount, createdAt: stamp, createdByUid: uid};
    const edited = {updatedAt: stamp, updatedByUid: uid};
    for (const {bill, applied} of planned) {
        const groupAmount = groupTotals.get(bill.contractId ?? "")!;
        if (bill.contractId) {
            tx.update(bill.document.ref, {paid: bill.paid + applied, ...edited});
            tx.create(peoplePayments.doc(op + "_" + bill.document.id), {
                ...cash, chargeId: bill.document.id, sourceId: bill.contractId, name: bill.document.get("name"),
                party: "PAYEE", amount: applied, date, groupId: op + "_" + bill.contractId, groupAmount
            });
        } else {
            const payment = payments.doc();
            tx.update(bill.document.ref, {paidPaise: bill.paid + applied, lastPaymentId: payment.id,
                revision: paise(bill.document.get("revision")) + 1, ...edited});
            tx.create(payment, {...scope, ...cash, billId: bill.document.id, vendorId, amountPaise: applied,
                date: atMidnight(date), groupId: op, groupAmount});
        }
    }
    return {paymentId: op, vendorId, amount, allocations, kind: "vendor-account"};
}

export async function reverseVendorAccount(
    tx: Transaction, root: DocumentReference, vendorId: string, batchId: string,
    expected: number, day: string, reason: string, uid: string, stamp: FirebaseFirestore.FieldValue
) {
    const payments = root.collection("payments");
    const [direct, recurring, directHistory] = await Promise.all([
        bounded(tx, payments.where("vendorBatchId", "==", batchId), 200),
        bounded(tx, root.collection("peoplePayments").where("vendorBatchId", "==", batchId), 200),
        bounded(tx, payments.where("vendorId", "==", vendorId), 5000)
    ]);
    const rows = [...direct, ...recurring];
    requireState(rows.length > 0 && rows.length <= 200 && rows.every(record =>
        !record.get("reversedOn") && record.get("vendorBatchAmount") === expected) &&
        direct.every(record => record.get("vendorId") === vendorId && !record.get("advanceId")) &&
        recurring.every(record => record.get("party") === "PAYEE"), "The vendor payment is unavailable or already reversed");
    requireState(direct.reduce((sum, row) => sum + paise(row.get("amountPaise")), 0) +
        recurring.reduce((sum, row) => sum + paise(row.get("amount")), 0) === expected, "The vendor payment does not reconcile");
    const [directBills, fixedBills] = await Promise.all([
        Promise.all(direct.map(row => tx.get(root.collection("bills").doc(row.get("billId"))))),
        Promise.all(recurring.map(row => tx.get(root.collection("peopleCharges").doc(row.get("chargeId")))))
    ]);
    const edited = {updatedAt: stamp, updatedByUid: uid};
    directBills.forEach((bill, index) => {
        const payment = direct[index];
        requireState(bill.exists && bill.get("vendorId") === vendorId, "Bill unavailable");
        const paid = paise(bill.get("paidPaise")) - paise(payment.get("amountPaise"));
        const opening = paise(bill.get("openingPaidPaise") ?? 0);
        const last = directHistory.filter(row => row.get("billId") === bill.id && row.id !== payment.id && !row.get("reversedOn"))
            .sort((a, b) => b.get("date").toMillis() - a.get("date").toMillis() || b.id.localeCompare(a.id))[0];
        requireState(paid >= opening && (paid > opening) === !!last, "Bill payment history does not reconcile");
        tx.update(bill.ref, {paidPaise: paid, lastPaymentId: last?.id ?? "",
            revision: paise(bill.get("revision")) + 1, ...edited});
    });
    fixedBills.forEach((bill, index) => {
        const payment = recurring[index];
        requireState(bill.exists && bill.get("kind") === "FIXED" && bill.get("sourceId") === payment.get("sourceId"), "Recurring bill unavailable");
        const paid = paise(bill.get("paid")) - paise(payment.get("amount"));
        requireState(paid >= paise(bill.get("allocated") ?? 0), "Recurring payment history does not reconcile");
        tx.update(bill.ref, {paid, ...edited});
    });
    direct.forEach(payment => tx.update(payment.ref, {reversedOn: atMidnight(day), reversalReason: reason, reversedByUid: uid}));
    recurring.forEach(payment => tx.update(payment.ref, {reversedOn: day, reversalReason: reason, reversedByUid: uid, ...edited}));
    return {id: batchId, amount: expected};
}
