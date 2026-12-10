// @vitest-environment jsdom
import { afterEach, expect, it, vi } from 'vitest'
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { App } from './App'
afterEach(()=>{cleanup();vi.unstubAllGlobals()})
it('renders accessible public shell',()=>{render(<MemoryRouter><App /></MemoryRouter>); expect(screen.getByRole('navigation',{name:'Main navigation'})).toBeTruthy(); expect(screen.getByRole('heading',{name:'MedQueue'})).toBeTruthy()})
it('does not expose unimplemented private routes',()=>{render(<MemoryRouter initialEntries={['/platform/accounts']}><App /></MemoryRouter>); expect(screen.getByRole('heading',{name:'Page not found'})).toBeTruthy()})
it('retains real readiness check',async()=>{const f=vi.fn().mockResolvedValue(new Response(JSON.stringify({status:'UP'}),{headers:{'Content-Type':'application/json'}}));vi.stubGlobal('fetch',f);render(<MemoryRouter initialEntries={['/system-status']}><App /></MemoryRouter>);expect(await screen.findByText('The application and database are ready.')).toBeTruthy();expect(f).toHaveBeenCalledWith('/status',expect.anything())})

it('navigates from home to readiness and handles service failure',async()=>{vi.stubGlobal('fetch',vi.fn().mockRejectedValue(new Error('network')));render(<MemoryRouter><App /></MemoryRouter>);fireEvent.click(screen.getByRole('link',{name:'View system status'}));expect(await screen.findByText('The service is unavailable. Check again after the stack starts.')).toBeTruthy();expect(screen.getByRole('button',{name:'Check connection'})).toBeTruthy()})
