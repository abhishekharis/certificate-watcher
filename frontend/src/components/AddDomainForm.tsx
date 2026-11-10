import { useState, type FormEvent } from 'react'

interface Props {
  onSubmit: (hostname: string, port?: number) => Promise<void>
}

export default function AddDomainForm({ onSubmit }: Props) {
  const [hostname, setHostname] = useState('')
  const [port, setPort] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)

  async function handleSubmit(event: FormEvent) {
    event.preventDefault()
    const trimmed = hostname.trim()
    if (!trimmed) {
      setError('Hostname is required')
      return
    }
    setBusy(true)
    setError(null)
    try {
      await onSubmit(trimmed, port ? Number(port) : undefined)
      setHostname('')
      setPort('')
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Could not add the domain')
    } finally {
      setBusy(false)
    }
  }

  return (
    <form onSubmit={handleSubmit} className="add-form" noValidate>
      <label>
        Hostname
        <input value={hostname} onChange={(e) => setHostname(e.target.value)} placeholder="example.com" />
      </label>
      <label>
        Port (optional)
        <input type="number" value={port} onChange={(e) => setPort(e.target.value)} placeholder="443" />
      </label>
      <button type="submit" disabled={busy}>Add domain</button>
      {error && <p role="alert" className="error">{error}</p>}
    </form>
  )
}
