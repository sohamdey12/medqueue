// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'
import { focusManager } from '@tanstack/react-query'
import { MemoryRouter } from 'react-router-dom'
import { App } from '../../app/App'
import { AppProviders } from '../../app/providers'
import { PrivateDrafts } from './drafts'
import type { Self } from '../../shared/api/contracts'

const hospital = '11111111-1111-4111-8111-111111111111'
const other = '22222222-2222-4222-8222-222222222222'
const staff: Self = { id: '33333333-3333-4333-8333-333333333333', kind: 'STAFF', email: 'synthetic@example.test', displayName: 'Example', memberships: [{ hospitalId: hospital, role: 'HOSPITAL_ADMIN' }] }
const route = `/h/${hospital}/workspace`
function open(path: string, fetcher: (path: string) => Promise<Response>) {
  vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('visible')
  vi.stubGlobal('BroadcastChannel', undefined)
  const mock = vi.fn(fetcher)
  vi.stubGlobal('fetch', mock)
  render(<AppProviders><MemoryRouter initialEntries={[path]}><App /></MemoryRouter></AppProviders>)
  return mock
}
afterEach(() => { cleanup(); focusManager.setFocused(undefined); vi.unstubAllGlobals(); vi.restoreAllMocks() })
const rosterPage = (path: string) => Response.json({ page: Number(new URL(path, 'http://localhost').searchParams.get('page')), size: 20, total: 21, items: [] })

it('restores authorized roster filter and page only after a fresh focus verification', async () => {
  let resolve!: (r: Response) => void
  let pending: Promise<Response> | undefined
  const fetcher = open(route, async path => path.endsWith('/me') ? pending ?? Response.json(staff) : rosterPage(path))
  await screen.findByText('Grant hospital staff access')
  fireEvent.change(screen.getByLabelText('Filter by role'), { target: { value: 'DOCTOR' } })
  await screen.findByText('Grant hospital staff access')
  fireEvent.click(screen.getByRole('button', { name: 'Next' }))
  await screen.findByText('Grant hospital staff access')
  expect(screen.getByRole('navigation', { name: 'Results pages' }).textContent).toContain('Page 2')
  pending = new Promise<Response>(r => { resolve = r })
  const start = fetcher.mock.calls.length
  fireEvent.focus(window)
  expect(screen.queryByLabelText('Filter by role')).toBeNull()
  expect(screen.queryByRole('navigation', { name: 'Account workspace navigation' })).toBeNull()
  expect(fetcher.mock.calls.slice(start).map(([path]) => path)).toEqual(['/api/v1/me'])
  resolve(Response.json(staff))
  await screen.findByText('Grant hospital staff access')
  expect((screen.getByLabelText('Filter by role') as HTMLSelectElement).value).toBe('DOCTOR')
  expect(screen.getByRole('navigation', { name: 'Results pages' }).textContent).toContain('Page 2')
  expect(fetcher.mock.calls.slice(start).some(([path]) => path.includes('page=1') && path.includes('role=DOCTOR'))).toBe(true)
})

it('discards roster view preferences when verified authorization changes', async () => {
  let principal = staff
  open(route, async path => path.endsWith('/me') ? Response.json(principal) : rosterPage(path))
  await screen.findByText('Grant hospital staff access')
  fireEvent.change(screen.getByLabelText('Filter by role'), { target: { value: 'DOCTOR' } })
  await screen.findByText('Grant hospital staff access')
  principal = { ...staff, memberships: [{ hospitalId: hospital, role: 'DOCTOR' }] }
  fireEvent.focus(window)
  await screen.findByRole('heading', { name: 'Doctor' })
  expect(screen.queryByLabelText('Filter by role')).toBeNull()
  principal = staff
  fireEvent.focus(window)
  await screen.findByText('Grant hospital staff access')
  expect((screen.getByLabelText('Filter by role') as HTMLSelectElement).value).toBe('')
  expect(screen.getByRole('navigation', { name: 'Results pages' }).textContent).toContain('Page 1')
})

it('restricts roster view preferences to an authorized tenant and valid non-record values', () => {
  const vault = new PrivateDrafts()
  vault.reconcile(staff)
  vault.write(staff, `roster:${hospital}`, 'page', '1')
  vault.write(staff, `roster:${hospital}`, 'filter', 'DOCTOR')
  vault.write(staff, `roster:${hospital}`, 'email', 'synthetic@example.test')
  vault.write(staff, `roster:${other}`, 'page', '1')
  expect(vault.read(staff, `roster:${hospital}`, 'page')).toBe('1')
  expect(vault.read(staff, `roster:${hospital}`, 'filter')).toBe('DOCTOR')
  expect(vault.read(staff, `roster:${hospital}`, 'email')).toBeUndefined()
  expect(vault.read(staff, `roster:${other}`, 'page')).toBeUndefined()
  vault.write(staff, `roster:${hospital}`, 'page', '-1')
  vault.write(staff, `roster:${hospital}`, 'filter', 'not-a-role')
  expect(vault.read(staff, `roster:${hospital}`, 'page')).toBeUndefined()
  expect(vault.read(staff, `roster:${hospital}`, 'filter')).toBeUndefined()
})

it('avoids refetching a fresh public directory on focus and supports explicit refresh', async () => {
  let name = 'First hospital'
  const fetcher = open('/hospitals', async () => Response.json({ page: 0, size: 20, total: 1, items: [{ id: hospital, name, zoneId: 'UTC' }] }))
  await screen.findByText(name)
  name = 'Updated hospital'
  await act(async () => { focusManager.setFocused(false); focusManager.setFocused(true); await Promise.resolve() })
  expect(fetcher).toHaveBeenCalledTimes(1)
  expect(screen.getByText('First hospital')).toBeTruthy()
  await waitFor(() => expect((screen.getByRole('button', { name: 'Refresh directory' }) as HTMLButtonElement).disabled).toBe(false))
  fireEvent.click(screen.getByRole('button', { name: 'Refresh directory' }))
  await screen.findByText(name)
  expect(fetcher).toHaveBeenCalledTimes(2)
})
