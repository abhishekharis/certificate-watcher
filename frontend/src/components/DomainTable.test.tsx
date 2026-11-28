import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import type { DomainView } from '../api/types'
import DomainTable from './DomainTable'

function domain(overrides: Partial<DomainView>): DomainView {
  return {
    id: 1,
    hostname: 'example.com',
    port: 443,
    status: 'OK',
    daysRemaining: 80,
    notAfter: '2027-01-30T00:00:00Z',
    issuer: 'CN=Test CA',
    checkedAt: '2026-11-10T06:00:00Z',
    errorMessage: null,
    ...overrides,
  }
}

describe('DomainTable', () => {
  it('renders one row per domain with hostname, days remaining and a status badge', () => {
    render(
      <DomainTable
        domains={[domain({ id: 1, hostname: 'a.example.com', daysRemaining: 80 }), domain({ id: 2, hostname: 'b.example.com', status: 'EXPIRING', daysRemaining: 5 })]}
        onDelete={() => {}}
      />,
    )

    const rowA = screen.getByRole('row', { name: /a\.example\.com/ })
    expect(within(rowA).getByText('80')).toBeInTheDocument()
    expect(within(rowA).getByText('OK')).toBeInTheDocument()
    const rowB = screen.getByRole('row', { name: /b\.example\.com/ })
    expect(within(rowB).getByText('5')).toBeInTheDocument()
    expect(within(rowB).getByText('Expiring soon')).toBeInTheDocument()
  })

  it('shows Checking… and no day count for a pending domain', () => {
    render(<DomainTable domains={[domain({ status: 'PENDING', daysRemaining: null, notAfter: null, issuer: null, checkedAt: null })]} onDelete={() => {}} />)

    const row = screen.getByRole('row', { name: /example\.com/ })
    expect(within(row).getByText('Checking…')).toBeInTheDocument()
    expect(within(row).queryByText(/^\d+$/)).not.toBeInTheDocument()
  })

  it('tells expiring and expired apart by text, not only by colour', () => {
    render(
      <DomainTable
        domains={[domain({ id: 1, hostname: 'soon.example.com', status: 'EXPIRING' }), domain({ id: 2, hostname: 'gone.example.com', status: 'EXPIRED', daysRemaining: -3 }), domain({ id: 3, hostname: 'down.example.com', status: 'UNREACHABLE', daysRemaining: null })]}
        onDelete={() => {}}
      />,
    )

    expect(screen.getByText('Expiring soon')).toBeInTheDocument()
    expect(screen.getByText('Expired')).toBeInTheDocument()
    expect(screen.getByText('Unreachable')).toBeInTheDocument()
  })

  it('explains why an unreachable domain is unreachable, and only then', () => {
    render(
      <DomainTable
        domains={[
          domain({ id: 1, hostname: 'down.example.com', status: 'UNREACHABLE', daysRemaining: null, errorMessage: 'Connection refused' }),
          domain({ id: 2, hostname: 'fine.example.com' }),
        ]}
        onDelete={() => {}}
      />,
    )

    const down = screen.getByRole('row', { name: /down\.example\.com/ })
    expect(within(down).getByText('Connection refused')).toBeInTheDocument()
    const fine = screen.getByRole('row', { name: /fine\.example\.com/ })
    expect(within(fine).queryByText('Connection refused')).not.toBeInTheDocument()
  })

  it('calls onDelete with the domain id', async () => {
    const onDelete = vi.fn()
    render(<DomainTable domains={[domain({ id: 7, hostname: 'del.example.com' })]} onDelete={onDelete} />)

    await userEvent.click(screen.getByRole('button', { name: /delete del\.example\.com/i }))

    expect(onDelete).toHaveBeenCalledWith(7)
  })
})
