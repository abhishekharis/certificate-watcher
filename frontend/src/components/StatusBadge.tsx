import type { DomainStatus } from '../api/types'

const LABELS: Record<DomainStatus, string> = {
  PENDING: 'Checking…',
  OK: 'OK',
  EXPIRING: 'Expiring soon',
  EXPIRED: 'Expired',
  UNREACHABLE: 'Unreachable',
}

/** Status is conveyed by text as well as colour, so it is readable without relying on colour vision. */
export default function StatusBadge({ status }: { status: DomainStatus }) {
  return <span className={`badge badge-${status.toLowerCase()}`}>{LABELS[status]}</span>
}
