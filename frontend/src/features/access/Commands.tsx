import { useState, type FormEvent } from 'react'
import { Button } from '../../shared/ui/Primitives'
import { useServices } from '../../app/providers'
import { usePrivateDraft } from '../identity/usePrivateDraft'
import type { DraftField } from '../identity/drafts'
import { uuidPattern, type StaffReference, type SubordinateRole } from '../../shared/api/contracts'

const idPattern = uuidPattern.source.replaceAll('a-f', 'a-fA-F').replace(/^\^|\$$/g, '')
const field = (data: FormData, name: string) => String(data.get(name) ?? '')
function IdField({ label, name, draft }: { label: string; name: DraftField; draft: ReturnType<typeof usePrivateDraft> }) {
  return <label>{label}<input {...draft.field(name)} required pattern={idPattern} maxLength={36} /></label>
}

export function ConfirmCommand({ hospital, label, action }: { hospital: string; label: string; action: () => Promise<unknown> }) {
  const [confirm, setConfirm] = useState(false)
  const { identity } = useServices()
  return confirm ? <div role="group" aria-label="Confirm change"><p>{label}?</p>
    <Button variant="danger" onClick={() => void identity.administer(hospital, async () => { await action(); return 'Change saved.' })}>Confirm change</Button>
    {' '}<Button variant="secondary" onClick={() => setConfirm(false)}>Cancel</Button></div>
    : <Button variant="secondary" onClick={() => setConfirm(true)}>{label}</Button>
}

export function GrantForm({ hospital }: { hospital?: string }) {
  const draft = usePrivateDraft(`grant:${hospital ?? 'platform'}`)
  const [existing, setExisting] = useState(() => draft.read('source') !== 'new')
  const { api, identity } = useServices()
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const data = new FormData(event.currentTarget)
    const ref: StaffReference = existing ? { staffUserId: field(data, 'userId') } : {
      displayName: field(data, 'displayName'), email: field(data, 'email'), initialPassword: field(data, 'password'),
    }
    const target = hospital ?? field(data, 'hospital')
    const role = field(data, 'role') as SubordinateRole
    event.currentTarget.reset()
    void identity.administer(hospital, async () => {
      const grant = hospital ? await api.grantStaff(target, { ...ref, role }) : await api.grantAdmin(target, ref)
      return 'Grant saved. Staff ID: ' + grant.userId
    })
  }
  return <form onSubmit={submit} className="account-form"><h3>{hospital ? 'Grant hospital staff access' : 'Grant hospital administrator access'}</h3>
    {!hospital && <IdField name="hospital" label="Hospital ID" draft={draft} />}
    {hospital && <label>Staff role<select {...draft.field('role', 'DOCTOR')}><option value="DOCTOR">Doctor</option>
      <option value="RECEPTIONIST">Receptionist</option><option value="CLINICAL_STAFF">Clinical staff</option></select></label>}
    <label>Account source<select value={existing ? 'existing' : 'new'} onChange={e => {
    draft.forget('userId', 'displayName', 'email')
    draft.write('source', e.target.value)
    setExisting(e.target.value === 'existing')
  }}>
      <option value="existing">Existing staff account</option><option value="new">New staff account</option></select></label>
    {existing ? <IdField name="userId" label="Staff account ID" draft={draft} /> : <>
      <label>Staff display name<input required maxLength={80} {...draft.field('displayName')} /></label>
      <label>Staff email<input type="email" required maxLength={254} {...draft.field('email')} /></label>
      <label>Initial password<input type="password" required minLength={12} maxLength={128} name="password" autoComplete="new-password" /></label></>}
    <label><input type="checkbox" required /> I confirm this hospital and grant.</label><Button>Grant access</Button></form>
}

const operations = {
  create: 'Create hospital', rename: 'Rename hospital', location:'Update hospital location', activate: 'Activate hospital', retire: 'Deactivate hospital',
  revoke: 'Revoke hospital administrator', deactivate: 'Deactivate account',
}
type Operation = keyof typeof operations
export function PlatformForms() {
  const draft = usePrivateDraft('platform')
  const [operation, choose] = useState<Operation>(() => {
    const saved = draft.read('operation')
    return Object.prototype.hasOwnProperty.call(operations, saved) ? saved as Operation : 'create'
  })
  const { api, identity } = useServices()
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const data = new FormData(event.currentTarget)
    const hospital = field(data, 'hospital'), account = field(data, 'account')
    void identity.administer(undefined, async () => {
      switch (operation) {
        case 'create': return 'Hospital created. Hospital ID: ' + (await api.createHospital(field(data, 'name'), field(data, 'zone'), field(data, 'location'))).id
        case 'location': await api.setLocation(hospital,field(data,'location')); break
        case 'rename': await api.updateHospital(hospital, { name: field(data, 'name') }); break
        case 'activate': case 'retire': await api.updateHospital(hospital, { active: operation === 'activate' }); break
        case 'revoke': await api.revokeAdmin(hospital, account); break
        case 'deactivate': await api.deactivateAccount(account); break
      }
      return 'Change saved.'
    })
  }
  return <><h2>Manage facilities and accounts</h2><label>Operation <select value={operation} onChange={e => {
    draft.forget()
    draft.write('operation', e.target.value)
    choose(e.target.value as Operation)
  }}>
    {Object.entries(operations).map(([value, name]) => <option key={value} value={value}>{name}</option>)}</select></label>
    <form onSubmit={submit} key={operation} className="account-form">
      {operation !== 'create' && operation !== 'deactivate' && <IdField name="hospital" label="Hospital ID" draft={draft} />}
      {(operation === 'create' || operation === 'rename') && <label>Hospital name<input {...draft.field('name')} maxLength={120} required /></label>}
      {(operation === 'create' || operation === 'location') && <label>Hospital location<input name="location" placeholder="Street, locality and city" maxLength={160}/></label>}
      {operation === 'create' && <label>IANA time zone<input {...draft.field('zone')} required placeholder="Asia/Kolkata" /></label>}
      {(operation === 'revoke' || operation === 'deactivate') && <IdField name="account" label="Account ID" draft={draft} />}
      <label><input type="checkbox" required /> I confirm the selected operation and target.</label><Button variant={operation === 'retire' || operation === 'revoke' || operation === 'deactivate' ? 'danger' : 'primary'}>{operations[operation]}</Button>
    </form><GrantForm /></>
}
