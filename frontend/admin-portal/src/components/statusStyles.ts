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
    return "border border-[#D2E3CF] bg-[#EDF3EC] text-[#27512B]";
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
    return "border border-[#F5CFD1] bg-[#FDEBEC] text-[#8F2624]";
  }
  if (
    normalized === "PENDING" ||
    normalized === "PENDING_NETWORK" ||
    normalized === "STAGED" ||
    normalized === "DECOMMISSIONING" ||
    normalized === "PILOT" ||
    normalized === "DISABLED"
  ) {
    return "border border-[#EFE0B2] bg-[#FBF3DB] text-[#7A5100]";
  }
  if (normalized === "REGISTERED" || normalized === "RETRIED") {
    return "border border-[#C2E2F7] bg-[#E1F3FE] text-[#185882]";
  }
  return "border border-[#E3E2DD] bg-[#F2F1ED] text-[#37352F]";
}
