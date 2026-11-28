const adminVerificationWindowMs = 60 * 60 * 1_000

export function adminVerificationRemaining(verifiedAt: string | undefined, now = Date.now()): number {
  if (!verifiedAt) return 0
  const timestamp = Date.parse(verifiedAt)
  if (!Number.isFinite(timestamp)) return 0
  return Math.max(0, timestamp + adminVerificationWindowMs - now)
}
