import { useAuth } from '../auth/AuthContext'

export default function DashboardPage() {
  const { logout } = useAuth()
  return (
    <main>
      <header className="bar">
        <h1>Domains</h1>
        <button onClick={logout}>Sign out</button>
      </header>
    </main>
  )
}
