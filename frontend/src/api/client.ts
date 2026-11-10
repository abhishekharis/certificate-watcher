import type { DomainView, LoginResponse, PageResponse } from './types'

const TOKEN_KEY = 'cw.token'

let memoryToken: string | null = null

/**
 * The token lives in memory; sessionStorage is a fallback so a page refresh doesn't log the user out.
 * (An httpOnly cookie would resist XSS better but needs CSRF handling: see the README for the trade-off.)
 */
export const tokenStore = {
  get(): string | null {
    if (memoryToken) return memoryToken
    try {
      memoryToken = sessionStorage.getItem(TOKEN_KEY)
    } catch {
      memoryToken = null
    }
    return memoryToken
  },
  set(token: string): void {
    memoryToken = token
    try {
      sessionStorage.setItem(TOKEN_KEY, token)
    } catch {
      /* storage unavailable: memory only */
    }
  },
  clear(): void {
    memoryToken = null
    try {
      sessionStorage.removeItem(TOKEN_KEY)
    } catch {
      /* ignore */
    }
  },
}

export class ApiError extends Error {
  readonly status: number

  constructor(status: number, message: string) {
    super(message)
    this.status = status
  }
}

let onUnauthorized: () => void = () => {}

export function setUnauthorizedHandler(handler: () => void): void {
  onUnauthorized = handler
}

async function request<T>(path: string, init: { method?: string; body?: unknown } = {}): Promise<T> {
  const headers: Record<string, string> = {}
  if (init.body !== undefined) headers['Content-Type'] = 'application/json'
  const token = tokenStore.get()
  if (token) headers.Authorization = `Bearer ${token}`

  const response = await fetch(path, {
    method: init.method ?? 'GET',
    headers,
    body: init.body === undefined ? undefined : JSON.stringify(init.body),
  })

  if (response.status === 401 && path !== '/api/auth/login') {
    tokenStore.clear()
    onUnauthorized()
    throw new ApiError(401, 'Session expired. Please sign in again.')
  }
  if (!response.ok) {
    let detail = `Request failed (${response.status})`
    try {
      const problem = (await response.json()) as { detail?: string }
      if (problem.detail) detail = problem.detail
    } catch {
      /* body was not JSON */
    }
    throw new ApiError(response.status, detail)
  }
  if (response.status === 204) return undefined as T
  return (await response.json()) as T
}

export const apiClient = {
  login: (email: string, password: string) =>
    request<LoginResponse>('/api/auth/login', { method: 'POST', body: { email, password } }),
  listDomains: (page: number, size: number) =>
    request<PageResponse<DomainView>>(`/api/domains?page=${page}&size=${size}`),
  addDomain: (hostname: string, port?: number) =>
    request<DomainView>('/api/domains', { method: 'POST', body: { hostname, port } }),
  deleteDomain: (id: number) => request<void>(`/api/domains/${id}`, { method: 'DELETE' }),
}
