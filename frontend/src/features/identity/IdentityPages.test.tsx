// @vitest-environment jsdom
import { afterEach, expect, it, vi } from 'vitest'
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { App } from '../../app/App'
import { AppProviders } from '../../app/providers'

const self = { id: '11111111-1111-4111-8111-111111111111', kind: 'PATIENT', email: 'person@example.test', displayName: 'Sample', memberships: [] }
const problem = (status: number, code: string) => Response.json({ status, code, detail: 'raw private diagnostic' },
  { status, headers: { 'Content-Type': 'application/problem+json', 'Retry-After': '60' } })
function open(path: string, handler: (path: string, options?: RequestInit) => Response) {
  vi.stubGlobal('fetch', vi.fn(async (url: string, options?: RequestInit) => url.endsWith('/csrf')
    ? Response.json({ headerName: 'X-CSRF-TOKEN', token: 'test-only' }) : handler(url, options)))
  render(<AppProviders><MemoryRouter initialEntries={[path]}><App /></MemoryRouter></AppProviders>)
}
const fill = (label: string, value: string) => fireEvent.change(screen.getByLabelText(label), { target: { value } })
afterEach(() => { cleanup(); vi.unstubAllGlobals() })

it('registers only patient fields and requires a separate login', async () => {
  let submitted: unknown
  open('/register', (path, options) => {
    if (path.endsWith('/me')) return problem(401, 'AUTH_REQUIRED')
    if (path.includes('/verification')) return new Response(null,{status:204})
    submitted = JSON.parse(String(options?.body))
    return Response.json({ id: self.id, displayName: 'Sample' }, { status: 201 })
  })
  await screen.findByRole('heading', { name: 'Create a patient account' })
  fill('Email', self.email); fill('Display name', 'Sample'); fill('Password', ' synthetic input ')
  fill('Home address','Synthetic address'); fill('Date of birth','1990-01-01'); fill('Gender','Prefer not to say'); fill('Phone number with country code','+919876543210')
  fireEvent.click(screen.getByRole('button', { name: 'Register as a patient' }))
  fireEvent.click(await screen.findByRole('button',{name:'Send code'}))
  await screen.findByLabelText('Verification code'); fill('Verification code','382701')
  fireEvent.click(screen.getByRole('button',{name:'Verify code'}))
  expect(await screen.findByText('Account verified. Sign in to continue.')).toBeTruthy()
  expect(submitted).toEqual({ email: self.email, displayName: 'Sample', password: ' synthetic input ',address:'Synthetic address',gender:'Prefer not to say',birthDate:'1990-01-01',phone:'+919876543210' })
  expect((screen.getByLabelText('Password') as HTMLInputElement).value).toBe('')
})
it('supports deep link, login, own-name edit and logout with current session reads', async () => {
  let active = false
  let profile = { ...self }
  open('/profile', (path, options) => {
    if (path.endsWith('/login')) { active = true; return Response.json(profile) }
    if (path.endsWith('/logout')) { active = false; return new Response(null, { status: 204 }) }
    if (!active) return problem(401, 'AUTH_REQUIRED')
    if (options?.method === 'PATCH') {
      expect(JSON.parse(String(options.body))).toEqual({ displayName: 'New sample' })
      profile = { ...profile, displayName: 'New sample' }
    }
    return Response.json(profile)
  })
  await screen.findByRole('heading', { name: 'Sign in' })
  fill('Email', self.email); fill('Password', 'synthetic')
  fireEvent.click(screen.getByRole('button', { name: 'Sign in' }))
  await screen.findByRole('heading', { name: 'Your profile' })
  fill('Display name', 'New sample')
  fireEvent.click(screen.getByRole('button', { name: 'Save display name' }))
  expect(await screen.findByDisplayValue('New sample')).toBeTruthy()
  fireEvent.click(screen.getByRole('button', { name: 'Sign out' }))
  await screen.findByRole('heading', { name: 'Sign in' })
  expect(screen.queryByText(self.email)).toBeNull()
})
it('renders bounded retry guidance and omits raw problem details', async () => {
  open('/login', path => path.endsWith('/me') ? problem(401, 'AUTH_REQUIRED') : problem(429, 'RATE_LIMITED'))
  await screen.findByLabelText('Email')
  fill('Email', self.email); fill('Password', 'synthetic')
  fireEvent.click(screen.getByRole('button', { name: 'Sign in' }))
  expect(await screen.findByText('Too many requests. Try again in 60 seconds.')).toBeTruthy()
  expect(screen.queryByText('raw private diagnostic')).toBeNull()
})
it('keeps private content hidden on a broken /me response and offers retry', async () => {
  let broken = true
  open('/profile', () => broken ? Response.json({}) : Response.json(self))
  expect(await screen.findByRole('heading', { name: 'Account unavailable' })).toBeTruthy()
  expect(screen.queryByLabelText('Display name')).toBeNull()
  broken = false
  fireEvent.click(screen.getByRole('button', { name: 'Check session again' }))
  expect(await screen.findByRole('heading', { name: 'Your profile' })).toBeTruthy()
})

it('keeps an authenticated visitor out of public registration', async () => {
  open('/register', () => Response.json(self))
  expect(await screen.findByRole('heading', { name: 'Your profile' })).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Register as a patient' })).toBeNull()
})
it('reconciles denied logout and keeps the server-confirmed session visible', async () => {
  let writes = 0
  open('/profile', path => {
    if (path.endsWith('/logout')) { writes++; return problem(403, 'CSRF_INVALID') }
    return Response.json(self)
  })
  fireEvent.click(await screen.findByRole('button', { name: 'Sign out' }))
  expect(await screen.findByText('Request verification expired. Try again explicitly.')).toBeTruthy()
  expect(screen.getByRole('heading', { name: 'Your profile' })).toBeTruthy()
  expect(writes).toBe(1)
})
