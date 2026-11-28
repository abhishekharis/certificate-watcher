import type { DomainView } from '../api/types'
import StatusBadge from './StatusBadge'

interface Props {
  domains: DomainView[]
  onDelete: (id: number) => void
}

function formatDate(value: string | null): string {
  return value ? new Date(value).toLocaleDateString() : '—'
}

export default function DomainTable({ domains, onDelete }: Props) {
  if (domains.length === 0) {
    return <p>No domains yet. Add one above to start monitoring its certificate.</p>
  }
  return (
    <table>
      <thead>
        <tr>
          <th>Domain</th>
          <th>Status</th>
          <th>Days left</th>
          <th>Expires</th>
          <th>Issuer</th>
          <th>Last checked</th>
          <th><span className="visually-hidden">Actions</span></th>
        </tr>
      </thead>
      <tbody>
        {domains.map((d) => (
          <tr key={d.id}>
            <td>{d.port === 443 ? d.hostname : `${d.hostname}:${d.port}`}</td>
            <td>
              <StatusBadge status={d.status} />
              {d.status === 'UNREACHABLE' && d.errorMessage && <div className="reason" title={d.errorMessage}>{d.errorMessage}</div>}
            </td>
            <td>{d.daysRemaining ?? '—'}</td>
            <td>{formatDate(d.notAfter)}</td>
            <td>{d.issuer ?? '—'}</td>
            <td>{formatDate(d.checkedAt)}</td>
            <td>
              <button onClick={() => onDelete(d.id)} aria-label={`Delete ${d.hostname}`}>Delete</button>
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}
