import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { ApiError } from '../api/client'
import AddDomainForm from './AddDomainForm'

describe('AddDomainForm', () => {
  it('submits the hostname with no port when none is entered', async () => {
    const onSubmit = vi.fn().mockResolvedValue(undefined)
    render(<AddDomainForm onSubmit={onSubmit} />)

    await userEvent.type(screen.getByLabelText(/hostname/i), 'example.com')
    await userEvent.click(screen.getByRole('button', { name: /add domain/i }))

    expect(onSubmit).toHaveBeenCalledWith('example.com', undefined)
  })

  it('does not submit an empty hostname and says why', async () => {
    const onSubmit = vi.fn()
    render(<AddDomainForm onSubmit={onSubmit} />)

    await userEvent.click(screen.getByRole('button', { name: /add domain/i }))

    expect(onSubmit).not.toHaveBeenCalled()
    expect(await screen.findByRole('alert')).toHaveTextContent(/hostname is required/i)
  })

  it("shows the server's problem detail when the submit is rejected", async () => {
    const onSubmit = vi.fn().mockRejectedValue(new ApiError(422, 'Port 22 is not allowed'))
    render(<AddDomainForm onSubmit={onSubmit} />)

    await userEvent.type(screen.getByLabelText(/hostname/i), 'example.com')
    await userEvent.click(screen.getByRole('button', { name: /add domain/i }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Port 22 is not allowed')
  })
})
