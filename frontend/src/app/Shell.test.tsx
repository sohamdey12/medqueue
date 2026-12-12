// @vitest-environment jsdom
import { afterEach, expect, it, vi } from 'vitest'
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import type { FormEvent } from 'react'
import { MemoryRouter } from 'react-router-dom'
import { App } from './App'
import { AppProviders } from './providers'
import { WorkspaceFrame } from './Shell'
import { Button, Feedback, Panel } from '../shared/ui/Primitives'
import type { Self } from '../shared/api/contracts'

const self: Self = { id: '11111111-1111-4111-8111-111111111111', kind: 'SUPER_ADMIN', email: 'synthetic@example.test', displayName: 'Sample', memberships: [] }
afterEach(() => { cleanup(); vi.unstubAllGlobals() })

it('keeps all public navigation reachable and marks the active route', () => {
  render(<MemoryRouter><App /></MemoryRouter>)
  const nav = within(screen.getByRole('navigation', { name: 'Main navigation' }))
  expect(nav.getAllByRole('link')).toHaveLength(5)
  expect(nav.getByRole('link', { name: 'Home' }).getAttribute('aria-current')).toBe('page')
  expect(screen.getByRole('link', { name: 'Skip to content' }).getAttribute('href')).toBe('#content')
  expect(screen.queryByRole('navigation', { name: 'Account workspace navigation' })).toBeNull()
})
it('preserves native submit semantics for the shared button', () => {
  const submit = vi.fn((event: FormEvent) => event.preventDefault())
  render(<form onSubmit={submit}><Button>Save</Button></form>)
  fireEvent.click(screen.getByRole('button', { name: 'Save' }))
  expect(submit).toHaveBeenCalledTimes(1)
})
it('keeps disabled shared buttons noninteractive', () => {
  const click = vi.fn()
  render(<Button disabled onClick={click}>Save</Button>)
  expect((screen.getByRole('button', { name: 'Save' }) as HTMLButtonElement).disabled).toBe(true)
  fireEvent.click(screen.getByRole('button', { name: 'Save' }))
  expect(click).not.toHaveBeenCalled()
})
it('preserves feedback status and alert semantics with decorative icons', () => {
  const { rerender } = render(<Feedback tone="loading">Checking</Feedback>)
  expect(screen.getByRole('status').textContent).toBe('Checking')
  rerender(<Feedback tone="error">Unavailable</Feedback>)
  expect(screen.getByRole('alert').textContent).toBe('Unavailable')
  expect(screen.queryByRole('status')).toBeNull()
  expect(screen.queryByRole('img')).toBeNull()
})
it('preserves the semantic named panel region', () => {
  render(<Panel aria-labelledby="sample-heading"><h2 id="sample-heading">Sample</h2></Panel>)
  expect(within(screen.getByRole('region', { name: 'Sample' })).getByRole('heading', { name: 'Sample' })).toBeTruthy()
})
it('removes platform navigation when the supplied verified account changes', () => {
  const view = (account: Self) => <MemoryRouter initialEntries={['/platform']}><WorkspaceFrame self={account}><h1>Sample</h1></WorkspaceFrame></MemoryRouter>
  const { rerender } = render(view(self))
  expect(screen.getByRole('link', { name: 'Facility administration' })).toBeTruthy()
  rerender(view({ ...self, kind: 'PATIENT' }))
  expect(screen.queryByRole('link', { name: 'Facility administration' })).toBeNull()
  expect(screen.queryByText('Platform administrator', { exact: true })).toBeNull()
})
it('hides the verified workspace rail throughout an authoritative focus recheck', async () => {
  let next: ((response: Response) => void) | undefined
  const fetcher = vi.fn(async () => new Promise<Response>(resolve => { next = resolve }))
  vi.stubGlobal('fetch', fetcher)
  render(<AppProviders><MemoryRouter initialEntries={['/platform']}><App /></MemoryRouter></AppProviders>)
  expect(screen.queryByRole('navigation', { name: 'Account workspace navigation' })).toBeNull()
  expect(next).toBeDefined()
  next!(Response.json(self))
  await screen.findByRole('link', { name: 'Facility administration' })
  fireEvent(window, new Event('focus'))
  expect(fetcher).toHaveBeenCalledTimes(2)
  expect(screen.queryByRole('navigation', { name: 'Account workspace navigation' })).toBeNull()
  expect(screen.queryByRole('heading', { name: 'Platform administration' })).toBeNull()
  next!(Response.json({ ...self, kind: 'PATIENT' }))
  await screen.findByRole('heading', { name: 'Access unavailable' })
  expect(screen.queryByRole('link', { name: 'Facility administration' })).toBeNull()
})

it('offers appointments only in a verified patient workspace', () => {
  const view = (account: Self) => <MemoryRouter initialEntries={['/appointments']}><WorkspaceFrame self={account}><h1>Sample</h1></WorkspaceFrame></MemoryRouter>
  const { rerender } = render(view({ ...self, kind: 'PATIENT' }))
  expect(screen.getByRole('link', { name: 'Appointments' }).getAttribute('aria-current')).toBe('page')
  rerender(view(self))
  expect(screen.queryByRole('link', { name: 'Appointments' })).toBeNull()
})
