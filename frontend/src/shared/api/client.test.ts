import { describe, expect, it, vi } from 'vitest'
import { ApiClient } from './client'
import { CsrfState } from './csrf'
import { self } from './contracts'
const id = '11111111-1111-1111-1111-111111111111'
const identity = { id, displayName: 'Synthetic', email: 'test@example.test', kind: 'PATIENT', memberships: [] }
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: {'Content-Type':'application/json'} })
const token = () => json({headerName:'X-CSRF-TOKEN',token:'synthetic'})
const problem = (status: number, code: string) => new Response(JSON.stringify({status, code, detail:'private'}), {status, headers:{'Content-Type':'application/problem+json','Retry-After':'60'}})
describe('typed API client', () => {
  it('does not allocate CSRF sessions on reads', async () => { const f = vi.fn<typeof fetch>().mockResolvedValue(json(identity)); expect(await new ApiClient(f).me()).toEqual(identity); expect(f).toHaveBeenCalledTimes(1); expect(f.mock.calls[0][0]).toBe('/api/v1/me'); expect(f.mock.calls[0][1]).toMatchObject({credentials:'same-origin',mode:'same-origin',redirect:'error',cache:'no-store'}) })
  it('rejects malformed identity and inherited platform roles', () => { expect(() => self({...identity,kind:'UNKNOWN'})).toThrow(); expect(() => self({...identity,kind:'SUPER_ADMIN',memberships:[{hospitalId:id,role:'DOCTOR'}]})).toThrow() })
  it('rotates CSRF after login and sends empty logout body', async () => { const f=vi.fn<typeof fetch>().mockResolvedValueOnce(token()).mockResolvedValueOnce(json(identity)).mockResolvedValueOnce(token()).mockResolvedValueOnce(new Response(null,{status:204})); const api=new ApiClient(f); await api.login('test@example.test','synthetic'); await api.logout(); expect(f).toHaveBeenCalledTimes(4); expect(new Headers(f.mock.calls[1][1]?.headers).get('X-CSRF-TOKEN')).toBe('synthetic'); expect(f.mock.calls[3][1]?.body).toBeUndefined() })
  it('does not replay a failed CSRF mutation', async () => { const f=vi.fn<typeof fetch>().mockResolvedValueOnce(token()).mockResolvedValueOnce(problem(403,'CSRF_INVALID')); await expect(new ApiClient(f).updateProfile('New')).rejects.toMatchObject({status:403,code:'CSRF_INVALID'}); expect(f).toHaveBeenCalledTimes(2) })
  it('marks malformed successful mutation response as uncertain', async () => { const f=vi.fn<typeof fetch>().mockResolvedValueOnce(token()).mockResolvedValueOnce(json({unexpected:true})); await expect(new ApiClient(f).updateProfile('New')).rejects.toMatchObject({name:'InvalidResponse',mutationOutcomeUnknown:true}); expect(f).toHaveBeenCalledTimes(2) })
  it('does not disclose raw problem detail', async () => { const f=vi.fn<typeof fetch>().mockResolvedValue(problem(429,'RATE_LIMITED')); await expect(new ApiClient(f).me()).rejects.toMatchObject({status:429,retryAfter:'60',message:'Too many requests. Try again later.'}) })
  it('handles non-JSON proxy errors', async () => { const f=vi.fn<typeof fetch>().mockResolvedValue(new Response('<html>private</html>',{status:502})); await expect(new ApiClient(f).me()).rejects.toMatchObject({status:502,code:'HTTP_ERROR'}) })
  it('rejects path injection', () => { const f=vi.fn<typeof fetch>(); expect(() => new ApiClient(f).roster('../platform')).toThrow(); expect(f).not.toHaveBeenCalled() })
  it('does not retry uncertain transport outcomes', async () => { const f=vi.fn<typeof fetch>().mockResolvedValueOnce(token()).mockRejectedValueOnce(new Error('network')); await expect(new ApiClient(f).updateProfile('New')).rejects.toMatchObject({mutationOutcomeUnknown:true}); expect(f).toHaveBeenCalledTimes(2) })
  it('discards a delayed response from an obsolete session', async () => { let resolve!: (r:Response)=>void; const f=vi.fn<typeof fetch>().mockImplementation(()=>new Promise(r=>{resolve=r})); const api=new ApiClient(f); const pending=api.me(); api.clearSession(); resolve(json(identity)); await expect(pending).rejects.toMatchObject({name:'AbortError'}) })
  it('coalesces CSRF retrieval and rejects stale results', async () => { let resolve!: (r:Response)=>void; const f=vi.fn<typeof fetch>().mockImplementation(()=>new Promise(r=>{resolve=r})); const state=new CsrfState(f); const first=state.get(); expect(state.get()).toBe(first); state.clear(); resolve(token()); await expect(first).rejects.toMatchObject({name:'AbortError'}); expect(f).toHaveBeenCalledTimes(1) })
})

it('maps all directory and provisioning operations to accepted contracts', async () => {
  const hospital = {id,name:'Synthetic hospital',zoneId:'Asia/Kolkata',active:true}
  const grant = {hospitalId:id,userId:id,role:'DOCTOR',active:true}
  const staffRef = {staffUserId:id}
  const empty = () => new Response(null,{status:204})
  const cases: { method: string; path: string; body?: unknown; response: () => Response; invoke: (api:ApiClient)=>Promise<unknown> }[] = [
    {method:'POST',path:'/auth/register',body:{email:'test@example.test',displayName:'Synthetic',password:'synthetic',phone:'+919876543210',address:'Example',gender:'Unspecified',birthDate:'1990-01-01'},response:()=>json({id,displayName:'Synthetic'},201),invoke:api=>api.register({email:'test@example.test',displayName:'Synthetic',password:'synthetic',phone:'+919876543210',address:'Example',gender:'Unspecified',birthDate:'1990-01-01'})},
    {method:'PATCH',path:'/me',body:{displayName:'New'},response:()=>json({...identity,displayName:'New'}),invoke:api=>api.updateProfile('New')},
    {method:'GET',path:'/hospitals?page=0&size=20',response:()=>json({items:[hospital],page:0,size:20,total:1}),invoke:api=>api.hospitals()},
    {method:'GET',path:`/hospitals/${id}/staff?page=1&size=10&role=DOCTOR`,response:()=>json({items:[{userId:id,displayName:'Synthetic',role:'DOCTOR',active:true}],page:1,size:10,total:11}),invoke:api=>api.roster(id,1,10,'DOCTOR')},
    {method:'POST',path:'/platform/hospitals',body:{name:hospital.name,zoneId:hospital.zoneId},response:()=>json(hospital,201),invoke:api=>api.createHospital(hospital.name,hospital.zoneId)},
    {method:'PATCH',path:`/platform/hospitals/${id}`,body:{active:false},response:()=>json({...hospital,active:false}),invoke:api=>api.updateHospital(id,{active:false})},
    {method:'POST',path:`/platform/hospitals/${id}/admins`,body:staffRef,response:()=>json({...grant,role:'HOSPITAL_ADMIN'},201),invoke:api=>api.grantAdmin(id,staffRef)},
    {method:'DELETE',path:`/platform/hospitals/${id}/admins/${id}`,response:empty,invoke:api=>api.revokeAdmin(id,id)},
    {method:'POST',path:`/hospitals/${id}/staff`,body:{...staffRef,role:'DOCTOR'},response:()=>json(grant,201),invoke:api=>api.grantStaff(id,{...staffRef,role:'DOCTOR'})},
    {method:'DELETE',path:`/hospitals/${id}/staff/${id}/roles/DOCTOR`,response:empty,invoke:api=>api.revokeStaff(id,id,'DOCTOR')},
    {method:'PATCH',path:`/platform/accounts/${id}`,body:{active:false},response:()=>json({id,active:false}),invoke:api=>api.deactivateAccount(id)},
  ]
  for (const test of cases) {
    const f=vi.fn<typeof fetch>(); if(test.method!=='GET') f.mockResolvedValueOnce(token()); f.mockResolvedValueOnce(test.response())
    await test.invoke(new ApiClient(f)); const [url,options]=f.mock.calls.at(-1)!
    expect(url).toBe('/api/v1'+test.path); expect(options?.method).toBe(test.method)
    expect(options?.body).toBe(test.body===undefined?undefined:JSON.stringify(test.body))
  }
})
