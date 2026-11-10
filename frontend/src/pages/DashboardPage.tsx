import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { apiClient } from '../api/client'
import AddDomainForm from '../components/AddDomainForm'
import DomainTable from '../components/DomainTable'
import { useAuth } from '../auth/AuthContext'

const POLL_WHILE_PENDING_MS = 10_000

export default function DashboardPage() {
  const { logout } = useAuth()
  const queryClient = useQueryClient()

  const domains = useQuery({
    queryKey: ['domains'],
    queryFn: () => apiClient.listDomains(0, 100),
    // The first check runs a few seconds after a domain is added: keep polling until nothing is pending.
    refetchInterval: (query) =>
      query.state.data?.items.some((d) => d.status === 'PENDING') ? POLL_WHILE_PENDING_MS : false,
  })

  const add = useMutation({
    mutationFn: ({ hostname, port }: { hostname: string; port?: number }) => apiClient.addDomain(hostname, port),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['domains'] }),
  })

  const remove = useMutation({
    mutationFn: (id: number) => apiClient.deleteDomain(id),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['domains'] }),
  })

  return (
    <main>
      <header className="bar">
        <h1>Domains</h1>
        <button onClick={logout}>Sign out</button>
      </header>
      <AddDomainForm onSubmit={async (hostname, port) => { await add.mutateAsync({ hostname, port }) }} />
      {domains.isPending && <p>Loading…</p>}
      {domains.isError && <p role="alert" className="error">Could not load domains.</p>}
      {domains.data && <DomainTable domains={domains.data.items} onDelete={(id) => remove.mutate(id)} />}
    </main>
  )
}
