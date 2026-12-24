export function statusPillClass(status: string): string {
  const normalized = status.toUpperCase();
  if (
    normalized === "ACTIVE" ||
    normalized === "PUBLISHED" ||
    normalized === "PASSED" ||
    normalized === "ACKED" ||
    normalized === "EXECUTED" ||
    normalized === "APPROVED" ||
    normalized === "SUCCESS" ||
    normalized === "PROCESSED"
  ) {
    return "border border-emerald-500/30 bg-emerald-500/15 text-emerald-300";
  }
  if (
    normalized === "FAILED" ||
    normalized === "DLQ" ||
    normalized === "REJECTED" ||
    normalized === "DENIED" ||
    normalized === "DELETED" ||
    normalized === "DELETING" ||
    normalized === "DETACHED" ||
    normalized === "DECOMMISSIONED"
  ) {
    return "border border-rose-500/30 bg-rose-500/15 text-rose-300";
  }
  if (
    normalized === "PENDING" ||
    normalized === "PENDING_NETWORK" ||
    normalized === "STAGED" ||
    normalized === "DECOMMISSIONING" ||
    normalized === "PILOT" ||
    normalized === "DISABLED"
  ) {
    return "border border-amber-500/30 bg-amber-500/15 text-amber-300";
  }
  if (normalized === "REGISTERED" || normalized === "RETRIED") {
    return "border border-sky-500/30 bg-sky-500/15 text-sky-300";
  }
  return "border border-[#2d4061] bg-[#192438] text-[#dbe4f3]";
}
