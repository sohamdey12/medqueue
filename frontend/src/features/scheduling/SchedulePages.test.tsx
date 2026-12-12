// @vitest-environment jsdom
import { afterEach, expect, it, vi } from 'vitest'
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { App } from '../../app/App'
import { AppProviders } from '../../app/providers'
import { ApiClient } from '../../shared/api/client'
import { appointment, availableSlot, InvalidResponse, queueEntry, queueView } from '../../shared/api/contracts'
const h='11111111-1111-4111-8111-111111111111', d='22222222-2222-4222-8222-222222222222', a='33333333-3333-4333-8333-333333333333', s='44444444-4444-4444-8444-444444444444'
const slot={sessionId:s,slotNo:1,startsAt:'2030-01-02T09:00:00+05:30',endsAt:'2030-01-02T09:15:00+05:30',zoneId:'Asia/Kolkata'}
const visit={id:a,sessionId:s,slotNo:1,hospitalId:h,doctorId:d,startsAt:slot.startsAt,zoneId:slot.zoneId,status:'CONFIRMED',createdAt:'2030-01-01T00:00:00Z',previousId:null}
const page=(items:unknown[])=>Response.json({items,total:items.length,page:0,size:20})
afterEach(()=>{cleanup();vi.unstubAllGlobals()})
it('validates slot and appointment DTOs without accepting impossible ranges or statuses',()=>{
  expect(availableSlot(slot).slotNo).toBe(1);expect(appointment(visit).id).toBe(a)
  expect(()=>availableSlot({...slot,endsAt:slot.startsAt})).toThrow(InvalidResponse)
  expect(()=>availableSlot({...slot,slotNo:0})).toThrow(InvalidResponse)
  expect(()=>appointment({...visit,status:'UNKNOWN'})).toThrow(InvalidResponse)
})
it('sends an explicit idempotency key and CSRF token for patient booking',async()=>{
  const fetcher=vi.fn(async (url: RequestInfo | URL,_options?:RequestInit)=>String(url).endsWith('/csrf')?Response.json({headerName:'X-CSRF-TOKEN',token:'synthetic'}):Response.json(visit,{status:201}))
  const api=new ApiClient(fetcher);expect((await api.bookAppointment(s,1,a)).id).toBe(a)
  const [url,options]=fetcher.mock.calls[1];expect(url).toBe('/api/v1/appointments');expect(new Headers(options?.headers).get('Idempotency-Key')).toBe(a);expect(new Headers(options?.headers).get('X-CSRF-TOKEN')).toBe('synthetic');expect(JSON.parse(String(options?.body))).toEqual({sessionId:s,slotNo:1})
})
it('shows real public availability and an explicit booking link without resolving private identity',async()=>{
  const fetcher=vi.fn(async (url:string)=>url.includes('/slots?')?page([slot]):url.includes('/doctors?')?page([]):Response.json({doctorId:d,hospitalId:h,departmentId:a,displayName:'Dr Sample',specialty:'Medicine',defaultMinutes:15}))
  vi.stubGlobal('fetch',fetcher);render(<AppProviders><MemoryRouter initialEntries={[`/hospitals/${h}/doctors/${d}`]}><App/></MemoryRouter></AppProviders>)
  expect(await screen.findByRole('heading',{name:'Dr Sample'})).toBeTruthy()
  expect(await screen.findByRole('link',{name:'Continue to book an appointment'})).toBeTruthy();expect(fetcher.mock.calls.some(([url])=>url.endsWith('/me'))).toBe(false)
})
it('denies non-patient appointment screens before requesting private appointment data',async()=>{
  const fetcher=vi.fn(async (url:string)=>url.endsWith('/me')?Response.json({id:a,email:'synthetic@example.test',displayName:'Staff',kind:'STAFF',memberships:[]}):page([]))
  vi.stubGlobal('fetch',fetcher);render(<AppProviders><MemoryRouter initialEntries={['/appointments']}><App/></MemoryRouter></AppProviders>)
  expect(await screen.findByRole('heading',{name:'Access unavailable'})).toBeTruthy();expect(fetcher.mock.calls.some(([url])=>url.includes('/appointments'))).toBe(false)
})
it('shows patient appointments from scoped API and requires explicit cancellation confirmation',async()=>{
  const future={...visit,startsAt:'2099-01-02T09:00:00+05:30'}
  const fetcher=vi.fn(async (url:string)=>url.endsWith('/me')?Response.json({id:a,email:'synthetic@example.test',displayName:'Patient',kind:'PATIENT',memberships:[]}):page([future]))
  vi.stubGlobal('fetch',fetcher);render(<AppProviders><MemoryRouter initialEntries={['/appointments']}><App/></MemoryRouter></AppProviders>)
  fireEvent.click(await screen.findByRole('button',{name:'Cancel appointment'}));expect(screen.getByRole('button',{name:'Confirm cancellation'})).toBeTruthy();expect(fetcher.mock.calls.some(([url])=>url.endsWith('/cancel'))).toBe(false)
})

it('decodes terminal appointments and validates queue status and bounded token',()=>{
  expect(appointment({...visit,status:'COMPLETED'}).status).toBe('COMPLETED')
  const q={appointmentId:a,token:1,state:'WAITING',ahead:2,estimatedMinutes:30}
  expect(queueEntry(q).ahead).toBe(2);expect(()=>queueEntry({...q,token:0})).toThrow(InvalidResponse);expect(()=>queueEntry({...q,state:'UNKNOWN'})).toThrow(InvalidResponse)
})
it('uses a fresh CSRF-protected idempotent replacement request',async()=>{
  const fetcher=vi.fn(async (url:RequestInfo|URL,_options?:RequestInit)=>String(url).endsWith('/csrf')?Response.json({headerName:'X-CSRF-TOKEN',token:'synthetic'}):Response.json(visit,{status:201}))
  const api=new ApiClient(fetcher);await api.rescheduleAppointment(a,s,2,d)
  const [url,options]=fetcher.mock.calls[1];expect(url).toBe(`/api/v1/appointments/${a}/reschedule`);expect(new Headers(options?.headers).get('Idempotency-Key')).toBe(d);expect(JSON.parse(String(options?.body))).toEqual({sessionId:s,slotNo:2})
})

it('validates missed-appointment status and staff-only unresolved references',()=>{
  expect(queueView({sessionId:s,entries:[],uncheckedIn:[],appointmentStatus:'NO_SHOW'}).appointmentStatus).toBe('NO_SHOW')
  expect(queueView({sessionId:s,entries:[],uncheckedIn:[a],appointmentStatus:null}).uncheckedIn).toEqual([a])
  expect(()=>queueView({sessionId:s,entries:[],uncheckedIn:['invalid'],appointmentStatus:null})).toThrow(InvalidResponse)
})
