import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { tokenStore } from '../api/client'
import App from '../App'
import { AuthProvider } from './AuthContext'

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
}

function renderAt(path: string) {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={[path]}>
        <AuthProvider>
          <App />
        </AuthProvider>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

describe('authentication', () => {
  const fetchMock = vi.fn()

  beforeEach(() => {
    vi.stubGlobal('fetch', fetchMock)
    tokenStore.clear()
  })

  afterEach(() => {
    fetchMock.mockReset()
    vi.unstubAllGlobals()
  })

  it('logs in with valid credentials, keeps the token and shows the dashboard', async () => {
    fetchMock.mockImplementation(async (url: string) =>
      url.includes('/auth/login')
        ? json({ token: 't1', expiresAt: '2030-01-01T00:00:00Z' })
        : json({ items: [], page: 0, size: 20, total: 0 }),
    )
    renderAt('/login')

    await userEvent.type(screen.getByLabelText(/email/i), 'admin@example.com')
    await userEvent.type(screen.getByLabelText(/password/i), 'secret')
    await userEvent.click(screen.getByRole('button', { name: /sign in/i }))

    expect(await screen.findByRole('heading', { name: /domains/i })).toBeInTheDocument()
    expect(tokenStore.get()).toBe('t1')
    expect(sessionStorage.getItem('cw.token')).toBe('t1')
  })

  it('shows an error and stays on the login page for invalid credentials', async () => {
    fetchMock.mockResolvedValue(json({ detail: 'Invalid email or password' }, 401))
    renderAt('/login')

    await userEvent.type(screen.getByLabelText(/email/i), 'admin@example.com')
    await userEvent.type(screen.getByLabelText(/password/i), 'wrong')
    await userEvent.click(screen.getByRole('button', { name: /sign in/i }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Invalid email or password')
    expect(screen.getByRole('button', { name: /sign in/i })).toBeInTheDocument()
    expect(tokenStore.get()).toBeNull()
  })

  it('redirects an unauthenticated visit to the login page', async () => {
    renderAt('/')

    expect(await screen.findByRole('heading', { name: /sign in/i })).toBeInTheDocument()
  })
})
