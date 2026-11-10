export type DomainStatus = 'PENDING' | 'OK' | 'EXPIRING' | 'EXPIRED' | 'UNREACHABLE'

/** Mirrors the backend DomainView record. */
export interface DomainView {
  id: number
  hostname: string
  port: number
  status: DomainStatus
  daysRemaining: number | null
  notAfter: string | null
  issuer: string | null
  checkedAt: string | null
}

export interface PageResponse<T> {
  items: T[]
  page: number
  size: number
  total: number
}

export interface LoginResponse {
  token: string
  expiresAt: string
}
