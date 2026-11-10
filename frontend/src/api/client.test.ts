import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { apiClient, ApiError, setUnauthorizedHandler, tokenStore } from './client'

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
}

describe('apiClient', () => {
  const fetchMock = vi.fn()

  beforeEach(() => {
    vi.stubGlobal('fetch', fetchMock)
    tokenStore.clear()
  })

  afterEach(() => {
    fetchMock.mockReset()
    vi.unstubAllGlobals()
  })

  it('attaches the bearer token to requests', async () => {
    tokenStore.set('abc')
    fetchMock.mockResolvedValue(json({ items: [], page: 0, size: 20, total: 0 }))

    await apiClient.listDomains(0, 20)

    const [url, init] = fetchMock.mock.calls[0]
    expect(url).toBe('/api/domains?page=0&size=20')
    expect(init.headers.Authorization).toBe('Bearer abc')
  })

  it('clears the token and notifies on a 401', async () => {
    const onUnauthorized = vi.fn()
    setUnauthorizedHandler(onUnauthorized)
    tokenStore.set('expired')
    fetchMock.mockResolvedValue(json({ detail: 'nope' }, 401))

    await expect(apiClient.listDomains(0, 20)).rejects.toBeInstanceOf(ApiError)

    expect(tokenStore.get()).toBeNull()
    expect(onUnauthorized).toHaveBeenCalledOnce()
  })
})
