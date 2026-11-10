import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react'
import { apiClient, setUnauthorizedHandler, tokenStore } from '../api/client'

interface AuthState {
  token: string | null
  login: (email: string, password: string) => Promise<void>
  logout: () => void
}

const AuthContext = createContext<AuthState | null>(null)

export function AuthProvider({ children }: { children: ReactNode }) {
  const [token, setToken] = useState<string | null>(() => tokenStore.get())

  const logout = useCallback(() => {
    tokenStore.clear()
    setToken(null)
  }, [])

  const login = useCallback(async (email: string, password: string) => {
    const response = await apiClient.login(email, password)
    tokenStore.set(response.token)
    setToken(response.token)
  }, [])

  // When any API call gets a 401, the client has already cleared the token: drop it from state too.
  useEffect(() => {
    setUnauthorizedHandler(() => setToken(null))
  }, [])

  const value = useMemo(() => ({ token, login, logout }), [token, login, logout])
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

export function useAuth(): AuthState {
  const context = useContext(AuthContext)
  if (!context) throw new Error('useAuth must be used inside AuthProvider')
  return context
}
