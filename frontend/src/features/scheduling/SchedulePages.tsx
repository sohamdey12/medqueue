import { useState, type FormEvent, type ReactNode } from 'react'
import { Link, Navigate, useOutletContext, useNavigate, useParams, useSearchParams } from 'react-router-dom'
import { useQuery } from '@tanstack/react-query'
import { useServices } from '../../app/providers'
import { Button, Feedback, Panel } from '../../shared/ui/Primitives'
import { uuidPattern, type ConsultationSession, type AvailableSlot, type Appointment, type QueueEntry } from '../../shared/api/contracts'
import type { AccountContext } from '../identity/IdentityPages'
import { ConsultationHours } from '../access/Discovery'
import { ApiProblem } from '../../shared/api/client'

const value = (f: FormData, k: string) => String(f.get(k) ?? '')
const today = () => { const d = new Date(); return `${d.getFullYear()}-${String(d.getMonth()+1).padStart(2,'0')}-${String(d.getDate()).padStart(2,'0')}` }
const datePattern = /^\d{4}-\d{2}-\d{2}$/
const localTime = (time: string, zone: string) => {
  try { return new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short', timeZone: zone }).format(new Date(time)) }
  catch { return time }
}
const idPattern = uuidPattern.source.replaceAll('a-f', 'a-fA-F').replace(/^\^|\$$/g, '')
function Pages({ page, total, change }: {page: number; total: number; change: (p: number)=>void}) {
  return <nav aria-label="Schedule results pages"><Button variant="secondary" disabled={page===0} onClick={()=>change(page-1)}>Previous</Button>{' '}Page {page+1}{' '}<Button variant="secondary" disabled={(page+1)*20>=total} onClick={()=>change(page+1)}>Next</Button></nav>
}
function Result({ pending, error, retry, children }: {pending: boolean; error: unknown; retry: ()=>void; children: ReactNode}) {
  const { identity } = useServices()
  if (error instanceof ApiProblem && error.status===401) return <><Feedback tone="error">Your session needs verification.</Feedback><Button onClick={identity.refresh}>Check session again</Button></>
  if (error) return <><Feedback tone="error">{error instanceof ApiProblem ? error.message : 'Schedule information unavailable.'}</Feedback><Button onClick={retry}>Retry</Button></>
  return pending ? <Feedback tone="loading">Loading schedule…</Feedback> : <>{children}</>
}
export function PublicSchedule() {
  const { hospitalId: h = '' } = useParams()
  if (!uuidPattern.test(h)) return <Panel><h1>Hospital unavailable</h1><Link to="/hospitals">Return to hospitals</Link></Panel>
  return <DoctorDirectory key={h} hospital={h}/>
}
function DoctorDirectory({ hospital: h }: {hospital: string}) {
  const { api } = useServices()
  const [dep, setDep] = useState(''), [page, setPage] = useState(0), [deptPage,setDeptPage] = useState(0)
  const departments=useQuery({queryKey:['departments',h,deptPage],queryFn:({signal})=>api.departments(h,deptPage,{signal})})
  const doctors=useQuery({queryKey:['doctors',h,page,dep],queryFn:({signal})=>api.doctors(h,page,dep||undefined,{signal})})
  return <Panel className="mq-public-enter"><Link to="/hospitals">← Hospital directory</Link><h1>Doctors and availability</h1><p>Choose a doctor and date to see available consultation times.</p>
    <Result pending={departments.isPending} error={departments.error} retry={()=>void departments.refetch()}>
      <label>Department <select value={dep} onChange={e=>{setDep(e.target.value);setPage(0)}}><option value="">All departments</option>{departments.data?.items.map(d=><option key={d.id} value={d.id}>{d.name}</option>)}</select></label>
      <Pages page={deptPage} total={departments.data?.total??0} change={n=>{setDeptPage(n);setDep('');setPage(0)}}/>
    </Result>
    <Result pending={doctors.isPending} error={doctors.error} retry={()=>void doctors.refetch()}>
      {!doctors.data?.items.length&&<p>No active doctor assignments found.</p>}
      <ul className="mq-record-grid">{doctors.data?.items.map(d=><li key={d.doctorId}><strong>{d.displayName}</strong><p>{d.qualifications}</p><p>{d.specialty} · {d.defaultMinutes} min</p><Link to={`/hospitals/${h}/doctors/${d.doctorId}`}>View available times</Link></li>)}</ul>
      <Pages page={page} total={doctors.data?.total??0} change={setPage}/>
    </Result>
  </Panel>
}
export function PublicSlots() {
  const { hospitalId: h = '', doctorId: d = '' }=useParams()
  if(!uuidPattern.test(h)||!uuidPattern.test(d)) return <Panel><h1>Doctor unavailable</h1><Link to="/hospitals">Return to hospitals</Link></Panel>
  return <Slots key={`${h}:${d}`} hospital={h} doctor={d}/>
}
function Slots({hospital:h,doctor:d}:{hospital:string;doctor:string}) {
  const { api }=useServices(); const [date,setDate]=useState(today), [page,setPage]=useState(0)
  const [hospitalPage,setHospitalPage]=useState(0)
  const affiliations=useQuery({queryKey:['doctor-hospitals',d,hospitalPage],queryFn:({signal})=>api.findDoctors('',hospitalPage,{signal},d)})
  const profile=useQuery({queryKey:['doctor-profile',h,d],queryFn:({signal})=>api.doctor(h,d,{signal})})
  const slots=useQuery({queryKey:['available-slots',h,d,date,page],enabled:datePattern.test(date),queryFn:({signal})=>api.slots(h,d,date,date,page,{signal})})
  return <Panel className="mq-public-enter"><Link to={`/hospitals/${h}/doctors`}>← Doctors</Link><h1>{profile.data?.displayName ?? 'Doctor profile'}</h1>
    <Result pending={profile.isPending} error={profile.error} retry={()=>void profile.refetch()}>
      <p>{profile.data?.qualifications}</p><p>{profile.data?.specialty} · {profile.data?.defaultMinutes} minute consultations</p>
    </Result><h2>Participating hospitals</h2>
    <Result pending={affiliations.isPending} error={affiliations.error} retry={()=>void affiliations.refetch()}>
      <ul className="mq-record-grid">{affiliations.data?.items.map(item=><li key={item.hospitalId}>
        <strong>{item.hospitalName}</strong><p>{item.departmentName}</p><ConsultationHours session={item.nextSession}/>
        {item.hospitalId!==h && <Link to={`/hospitals/${item.hospitalId}/doctors/${d}`}>View slots at this hospital</Link>}
      </li>)}</ul>
      {(affiliations.data?.total??0)>20 && <Pages page={hospitalPage} total={affiliations.data?.total??0} change={setHospitalPage}/>}
    </Result><h2>Available consultation times</h2><p>Dates use the hospital's local time zone. Availability can change.</p><label>Consultation date <input type="date" value={date} onChange={e=>{setDate(e.target.value);setPage(0)}}/></label>
    {datePattern.test(date)?<Result pending={slots.isPending} error={slots.error} retry={()=>void slots.refetch()}>
      {!slots.data?.items.length&&<p>No available slots for this date.</p>}
      <ul className="mq-record-grid">{slots.data?.items.map(s=><li key={`${s.sessionId}:${s.slotNo}`}><strong>{localTime(s.startsAt,s.zoneId)}</strong><p>Ends {localTime(s.endsAt,s.zoneId)}</p><small>{s.zoneId}</small></li>)}</ul>
      <Pages page={page} total={slots.data?.total??0} change={setPage}/>
      {Boolean(slots.data?.items.length)&&<p><Link className="mq-book-link" to={`/hospitals/${h}/doctors/${d}/book?date=${encodeURIComponent(date)}`}>Continue to book an appointment</Link></p>}
      <Button variant="secondary" onClick={()=>void slots.refetch()}>Refresh availability</Button>
    </Result>:<p>Choose a valid date.</p>}
  </Panel>
}
export function SchedulingWorkspace() {
  const { hospitalId: h = '' }=useParams(); const {self}=useOutletContext<AccountContext>()
  if(!self) return <Navigate to="/login" replace/>
  if(!uuidPattern.test(h)||self.kind!=='STAFF'||!self.memberships.some(m=>m.hospitalId===h)) return <><h1>Access unavailable</h1><Link to="/profile">Return to profile</Link></>
  const admin=self.memberships.some(m=>m.hospitalId===h&&m.role==='HOSPITAL_ADMIN')
  const doctor=self.memberships.some(m=>m.hospitalId===h&&m.role==='DOCTOR')
  return <StaffSchedule key={h} hospital={h} actor={self.id} admin={admin} doctor={doctor} receptionist={self.memberships.some(m=>m.hospitalId===h&&m.role==='RECEPTIONIST')}/>
}
function StaffSchedule({hospital:h,actor,admin,doctor,receptionist}:{hospital:string;actor:string;admin:boolean;doctor:boolean;receptionist:boolean}) {
  const {api,identity}=useServices(); const [date,setDate]=useState(today), [page,setPage]=useState(0)
  const sessions=useQuery({queryKey:['staff-sessions',h,date,page],enabled:datePattern.test(date),queryFn:({signal})=>api.sessions(h,date,page,{signal})})
  function submit(event:FormEvent<HTMLFormElement>,run:(data:FormData)=>void) { event.preventDefault(); run(new FormData(event.currentTarget)) }
  return <><Link to={`/h/${h}/workspace`}>← Hospital workspace</Link><h1>Consultation scheduling</h1>
    {admin&&<><form className="account-form" onSubmit={e=>submit(e,f=>void identity.administer(h,async()=>{const r=await api.createDepartment(h,value(f,'name'));return 'Department created. ID: '+r.id}))}>
      <h3>Create department</h3><label>Department name<input name="name" required maxLength={100}/></label><Button>Create department</Button></form>
      <DepartmentAssignments hospital={h}/></>}
    {(admin||doctor)&&<form className="account-form" onSubmit={e=>submit(e,f=>{const d=admin?value(f,'doctor'):actor;void identity.schedule(h,d,()=>api.publishSession(h,d,value(f,'start'),value(f,'end'),Number(value(f,'minutes'))),'Session published. Select its date to view it.')})}>
      <h3>Publish consultation session</h3>{admin&&<label>Assigned doctor ID<input name="doctor" required pattern={idPattern}/></label>}
      <p>Enter date and time with an explicit offset, e.g. 2027-01-15T09:00:00+05:30. Both times must fall on the same hospital-local date.</p>
      <label>Session start (ISO 8601)<input name="start" placeholder="YYYY-MM-DDTHH:mm:ss+05:30" required maxLength={35}/></label><label>Session end (ISO 8601)<input name="end" placeholder="YYYY-MM-DDTHH:mm:ss+05:30" required maxLength={35}/></label><label>Minutes per slot<input type="number" name="minutes" min={5} max={120} step={1} defaultValue={15} required/></label><label><input type="checkbox" required/>Confirm doctor, times and slot length.</label><Button>Publish session</Button></form>}
    {receptionist&&<DeskControls hospital={h}/>}
    <h2>Daily sessions</h2><label>Hospital-local date <input type="date" value={date} onChange={e=>{setDate(e.target.value);setPage(0)}}/></label>
    {datePattern.test(date)&&<Result pending={sessions.isPending} error={sessions.error} retry={()=>void sessions.refetch()}>
      {!sessions.data?.items.length&&<p>No sessions on this date.</p>}
      <ul className="mq-roster-list">{sessions.data?.items.map(s=><li key={s.id}><strong>{localTime(s.startsAt,s.zoneId)} — {localTime(s.endsAt,s.zoneId)}</strong><p>{s.queueState} · {s.slotMinutes} min per slot</p><small>Doctor ID: {s.doctorId}</small>{receptionist&&<p>Session ID: {s.id}</p>}
        {doctor&&s.doctorId===actor&&s.queueState==='OPEN'&&<DoctorQueue hospital={h} session={s}/>}
        {s.queueState==='OPEN'&&Date.parse(s.endsAt)<=Date.now()&&(admin||doctor&&s.doctorId===actor)&&<CloseSession hospital={h} session={s}/>}
        {s.queueState==='OPEN'&&Date.parse(s.startsAt)>Date.now()&&(admin||doctor&&s.doctorId===actor)&&<SessionControls hospital={h} session={s}/>}</li>)}</ul>
      <Pages page={page} total={sessions.data?.total??0} change={setPage}/>
    </Result>}
  </>
}
function CloseSession({hospital:h,session:s}:{hospital:string;session:ConsultationSession}) {
  const {api,identity}=useServices();const [confirm,setConfirm]=useState(false)
  return confirm?<div role="group" aria-label="Confirm session closure"><p>Close this ended session? All confirmed visits must first be resolved.</p><Button onClick={()=>void identity.schedule(h,s.doctorId,()=>api.retireSession(s.id),'Session closed.')}>Confirm session closure</Button><Button variant="secondary" onClick={()=>setConfirm(false)}>Cancel</Button></div>:<Button variant="secondary" onClick={()=>setConfirm(true)}>Close ended session</Button>
}
function DepartmentAssignments({hospital:h}:{hospital:string}) {
  const {api,identity}=useServices(); const [page,setPage]=useState(0)
  const deps=useQuery({queryKey:['schedule-departments',h,page],queryFn:({signal})=>api.departments(h,page,{signal})})
  return <><Result pending={deps.isPending} error={deps.error} retry={()=>void deps.refetch()}><h3>Departments</h3><ul>{deps.data?.items.map(d=><li key={d.id}>{d.name} — {d.id}</li>)}</ul><Pages page={page} total={deps.data?.total??0} change={setPage}/></Result>
    <form className="account-form" onSubmit={e=>{e.preventDefault();const f=new FormData(e.currentTarget);void identity.administer(h,async()=>{await api.assignDoctor(h,value(f,'doctor'),value(f,'department'),value(f,'specialty'),Number(value(f,'minutes')),value(f,'qualifications'));return 'Doctor assigned.'})}}>
      <h3>Assign existing doctor</h3><p>Grant the doctor role in the staff roster first, then use the staff account ID.</p><label>Doctor account ID<input name="doctor" required pattern={idPattern}/></label><label>Department ID<input name="department" required pattern={idPattern}/></label><label>Specialty<input name="specialty" maxLength={100} required/></label><label>Doctor qualifications<input name="qualifications" maxLength={100} placeholder="MBBS, MD"/></label><label>Default minutes<input type="number" name="minutes" min={5} max={120} defaultValue={15} required/></label><Button>Assign doctor</Button>
    </form><form className="account-form" onSubmit={e=>{
      e.preventDefault();const f=new FormData(e.currentTarget)
      void identity.administer(h,async()=>{await api.setQualifications(h,value(f,'doctor'),value(f,'qualifications'));return 'Qualifications updated.'})
    }}>
      <h3>Update doctor qualifications</h3><label>Assigned doctor account ID<input required pattern={idPattern} name="doctor"/></label>
      <label>Qualifications<input name="qualifications" required maxLength={100}/></label><Button>Update qualifications</Button>
    </form></>
}
function SessionControls({hospital:h,session:s}:{hospital:string;session:ConsultationSession}) {
  const {api,identity}=useServices(); const [confirm,setConfirm]=useState(false)
  const count=Math.round((Date.parse(s.endsAt)-Date.parse(s.startsAt))/(60000*s.slotMinutes))
  return <><form className="account-form" onSubmit={e=>{e.preventDefault();const f=new FormData(e.currentTarget);void identity.schedule(h,s.doctorId,()=>api.setSlotBlocked(s.id,Number(value(f,'slot')),value(f,'action')==='block'),'Slot availability updated.')}}>
    <label>Slot number (1–{count})<input name="slot" type="number" min={1} max={count} required/></label><label>Availability<select name="action"><option value="block">Block slot</option><option value="unblock">Unblock slot</option></select></label><Button variant="secondary">Update slot</Button></form>
    {confirm?<div role="group" aria-label="Confirm session retirement"><p>Retire this future session and remove all its slots from public availability?</p><Button variant="danger" onClick={()=>void identity.schedule(h,s.doctorId,()=>api.retireSession(s.id),'Session retired.')}>Confirm retirement</Button>{' '}<Button variant="secondary" onClick={()=>setConfirm(false)}>Cancel</Button></div>:<Button variant="secondary" onClick={()=>setConfirm(true)}>Retire future session</Button>}
  </>
}

export function BookAppointment() {
  const {hospitalId:h='',doctorId:d=''}=useParams(); const {self}=useOutletContext<AccountContext>()
  const [search]=useSearchParams()
  if (!uuidPattern.test(h)||!uuidPattern.test(d)) return <><h1>Appointment unavailable</h1><Link to="/hospitals">Return to hospitals</Link></>
  if (!self) return <><h1>Sign in to book</h1><p>Only a verified patient account can book a consultation.</p><Link to="/login">Sign in</Link>{' · '}<Link to="/register">Create a patient account</Link><p><Link to={`/hospitals/${h}/doctors/${d}`}>Return to available times</Link></p></>
  if (self.kind!=='PATIENT') return <><h1>Patient booking only</h1><Link to="/profile">Return to profile</Link></>
  const selectedDate=search.get('date')??''
  return <PatientSlots key={`${h}:${d}`} hospital={h} doctor={d} initialDate={datePattern.test(selectedDate)?selectedDate:today()}/>
}
function PatientSlots({hospital:h,doctor:d,initialDate}:{hospital:string;doctor:string;initialDate:string}) {
  const {api,identity}=useServices(); const [date,setDate]=useState(initialDate),[page,setPage]=useState(0),[selected,setSelected]=useState<AvailableSlot|null>(null)
  const slots=useQuery({queryKey:['patient-available-slots',h,d,date,page],enabled:datePattern.test(date),queryFn:({signal})=>api.slots(h,d,date,date,page,{signal})})
  const navigate = useNavigate()
  async function confirm(slot:AvailableSlot) {
    // No automatic mutation replay. A fresh key represents a new explicitly confirmed intent.
    const key=crypto.randomUUID()
    const confirmed = await identity.patientCommand(async () => {
      const result = await api.bookAppointment(slot.sessionId,slot.slotNo,key)
      return 'Appointment confirmed. Reference: ' + result.id
    })
    if (confirmed) navigate('/appointments', {replace:true})
  }
  return <><p><Link to={`/hospitals/${h}/doctors/${d}`}>← Doctor availability</Link>{' · '}<Link to="/appointments">My appointments</Link></p><h1>Book a consultation</h1><p>Choose a time and confirm. Availability is checked again by the server before booking.</p>
    <label>Consultation date<input type="date" value={date} onChange={e=>{setDate(e.target.value);setPage(0);setSelected(null)}}/></label>
    {datePattern.test(date)&&<Result pending={slots.isPending} error={slots.error} retry={()=>void slots.refetch()}>
      {!slots.data?.items.length&&<p>No available slots on this date.</p>}
      <ul className="mq-record-grid">{slots.data?.items.map(s=><li key={`${s.sessionId}:${s.slotNo}`}><strong>{localTime(s.startsAt,s.zoneId)}</strong><small>{s.zoneId}</small><p><Button variant="secondary" onClick={()=>setSelected(s)}>Select time</Button></p></li>)}</ul>
      <Pages page={page} total={slots.data?.total??0} change={n=>{setPage(n);setSelected(null)}}/>
      {selected&&<div className="mq-panel" role="group" aria-label="Confirm appointment"><h2>Confirm consultation</h2><p>{localTime(selected.startsAt,selected.zoneId)} · {selected.zoneId}</p><Button onClick={()=>confirm(selected)}>Confirm appointment</Button>{' '}<Button variant="secondary" onClick={()=>setSelected(null)}>Cancel selection</Button></div>}
    </Result>}
  </>
}
export function MyAppointments() {
  const {self}=useOutletContext<AccountContext>()
  if (!self) return <Navigate to="/login" replace/>
  if (self.kind!=='PATIENT') return <><h1>Access unavailable</h1><Link to="/profile">Return to profile</Link></>
  return <AppointmentList/>
}
function AppointmentList() {
  const {api}=useServices();const [view,setView]=useState<'upcoming'|'history'>('upcoming'),[page,setPage]=useState(0)
  const list=useQuery({queryKey:['own-appointments',view,page],queryFn:({signal})=>api.myAppointments(view,page,{signal})})
  return <><h1>My appointments</h1><p><Link to="/hospitals">Find a consultation</Link></p><label>Appointment view<select value={view} onChange={e=>{setView(e.target.value==='history'?'history':'upcoming');setPage(0)}}><option value="upcoming">Upcoming</option><option value="history">History</option></select></label>
    <Result pending={list.isPending} error={list.error} retry={()=>void list.refetch()}>{!list.data?.items.length&&<p>No {view} appointments.</p>}
      <ul className="mq-roster-list">{list.data?.items.map(a=><AppointmentCard key={a.id} appointment={a}/>)}</ul><Pages page={page} total={list.data?.total??0} change={setPage}/>
      <Button variant="secondary" onClick={()=>void list.refetch()}>Refresh appointments</Button></Result>
  </>
}
function AppointmentCard({appointment:a}:{appointment:Appointment}) {
  const {api,identity}=useServices();const [confirm,setConfirm]=useState(false)
  return <li><strong>{localTime(a.startsAt,a.zoneId)}</strong><p>{a.status} · {a.zoneId}</p><small>Confirmation reference: {a.id}</small><p><Link to={`/hospitals/${a.hospitalId}/doctors/${a.doctorId}`}>Doctor availability</Link></p>
    {a.status!=='CANCELLED'&&<PatientQueue appointment={a}/>}
    {a.status==='CONFIRMED'&&Date.parse(a.startsAt)>Date.now()&&<Reschedule appointment={a}/>}
    {a.status==='CONFIRMED'&&Date.parse(a.startsAt)>Date.now()&&(confirm?<div role="group" aria-label="Confirm appointment cancellation"><p>Cancel this appointment? Its time may be offered to another patient.</p><Button variant="danger" onClick={()=>void identity.patientCommand(async()=>{await api.cancelAppointment(a.id);return 'Appointment cancelled.'})}>Confirm cancellation</Button>{' '}<Button variant="secondary" onClick={()=>setConfirm(false)}>Keep appointment</Button></div>:<Button variant="secondary" onClick={()=>setConfirm(true)}>Cancel appointment</Button>)}
  </li>
}

function QueueSummary({entry:q}:{entry:QueueEntry}) {
  return <div role="status"><strong>Token {q.token} · {q.state}</strong>{q.state==='WAITING'&&<p>{q.ahead} ahead · approximately {q.estimatedMinutes} minutes (estimate, not a guarantee)</p>}</div>
}
function PatientQueue({appointment:a}:{appointment:Appointment}) {
  const {api,identity}=useServices();const [open,setOpen]=useState(false)
  const queue=useQuery({queryKey:['own-queue',a.id],queryFn:({signal})=>api.ownQueue(a.id,{signal}),enabled:open,refetchInterval:open?5000:false,refetchIntervalInBackground:false,retry:false})
  const status=queue.data?.appointmentStatus??a.status
  return <><Button variant="secondary" onClick={()=>setOpen(v=>!v)}>{open?'Hide queue status':'Track queue'}</Button>{open&&<Result pending={queue.isPending} error={queue.error} retry={()=>void queue.refetch()}>
    {queue.data?.entries.map(q=><QueueSummary key={q.appointmentId} entry={q}/>)}
    {!queue.data?.entries.length&&<><p>{status==='NO_SHOW'?'Appointment marked as no-show.':status==='COMPLETED'?'Consultation completed.':status==='CANCELLED'?'Appointment cancelled.':'Not checked in. Check-in opens 30 minutes before your appointment and closes at session end.'}</p>{status==='CONFIRMED'&&<Button onClick={()=>void identity.patientCommand(async()=>{const q=await api.checkIn(a.id);return 'Checked in. Queue token '+q.token})}>Check in</Button>}</>}
  </Result>}</>
}
function DoctorQueue({hospital:h,session:s}:{hospital:string;session:ConsultationSession}) {
  const {api,identity}=useServices();const [open,setOpen]=useState(false)
  const queue=useQuery({queryKey:['doctor-queue',s.id],queryFn:({signal})=>api.staffQueue(s.id,{signal}),enabled:open,refetchInterval:open?5000:false,refetchIntervalInBackground:false,retry:false})
  const [confirmation,setConfirmation]=useState<{id:string;action:'call'|'start'|'complete'|'no-show'|'absent'}|null>(null)
  return <><Button variant="secondary" onClick={()=>{setOpen(v=>!v);setConfirmation(null)}}>{open?'Hide consultation queue':'Manage consultation queue'}</Button>{open&&<Result pending={queue.isPending} error={queue.error} retry={()=>void queue.refetch()}>
    <h3>Consultation queue</h3>{!queue.data?.entries.length&&<p>No checked-in patients.</p>}
    <ul>{queue.data?.entries.map(q=><li key={q.appointmentId}><QueueSummary entry={q}/><small>Appointment reference: {q.appointmentId}</small><div>
      {q.state==='WAITING'&&q.ahead===0&&<Button onClick={()=>setConfirmation({id:q.appointmentId,action:'call'})}>Call next</Button>}
      {q.state==='CALLED'&&<><Button onClick={()=>setConfirmation({id:q.appointmentId,action:'start'})}>Start consultation</Button>{' '}<Button variant="secondary" onClick={()=>setConfirmation({id:q.appointmentId,action:'no-show'})}>Mark no-show</Button></>}
      {q.state==='CONSULTING'&&<Button onClick={()=>setConfirmation({id:q.appointmentId,action:'complete'})}>Complete consultation</Button>}
      {confirmation?.id===q.appointmentId&&confirmation.action!=='absent'&&<div role="group" aria-label="Confirm queue action"><p>Confirm {confirmation.action} for token {q.token}?</p><Button onClick={()=>void identity.schedule(h,s.doctorId,()=>{if(confirmation.action==='absent') throw new Error('Invalid queue action');return api.queueAdvance(s.id,q.appointmentId,confirmation.action)},'Queue updated.')}>Confirm queue action</Button>{' '}<Button variant="secondary" onClick={()=>setConfirmation(null)}>Cancel</Button></div>}
    </div></li>)}</ul>
    {!!queue.data?.uncheckedIn.length&&<><h3>Unresolved arrivals</h3><p>Session has ended. Confirm absence individually; no queue token will be issued.</p><ul>{queue.data.uncheckedIn.map(id=><li key={id}><small>Appointment reference: {id}</small>{confirmation?.id===id&&confirmation.action==='absent'?<div role="group" aria-label="Confirm missed appointment"><Button onClick={()=>void identity.schedule(h,s.doctorId,()=>api.markAbsent(s.id,id),'Missed appointment resolved.')}>Confirm missed appointment</Button><Button variant="secondary" onClick={()=>setConfirmation(null)}>Cancel</Button></div>:<Button onClick={()=>setConfirmation({id,action:'absent'})}>Resolve missed appointment</Button>}</li>)}</ul></>}
  </Result>}</>
}
function DeskControls({hospital:h}:{hospital:string}) {
  const {api,identity}=useServices()
  return <><form className="account-form" onSubmit={e=>{e.preventDefault();const f=new FormData(e.currentTarget);void identity.receptionistCommand(h,async()=>{const a=await api.deskBook(h,value(f,'patient'),value(f,'session'),Number(value(f,'slot')),crypto.randomUUID());return 'Appointment confirmed. Reference: '+a.id})}}>
    <h3>Receptionist booking</h3><p>Use the existing patient account reference and a published session reference from the daily sessions below.</p><label>Patient account ID<input name="patient" pattern={idPattern} required/></label><label>Consultation session ID<input name="session" pattern={idPattern} required/></label><label>Slot number<input name="slot" type="number" min={1} max={288} required/></label><label><input type="checkbox" required/>Confirm patient and appointment details.</label><Button>Book for patient</Button></form>
    <form className="account-form" onSubmit={e=>{e.preventDefault();const f=new FormData(e.currentTarget);void identity.receptionistCommand(h,async()=>{const q=await api.checkIn(value(f,'appointment'));return 'Checked in. Queue token '+q.token})}}><h3>Reception check-in</h3><label>Appointment reference<input name="appointment" pattern={idPattern} required/></label><label><input type="checkbox" required/>Confirm patient identity and arrival.</label><Button>Check in patient</Button></form></>
}
function Reschedule({appointment:a}:{appointment:Appointment}) {
  const {api,identity}=useServices();const [open,setOpen]=useState(false),[date,setDate]=useState(today),[page,setPage]=useState(0),[selected,setSelected]=useState<AvailableSlot|null>(null)
  const slots=useQuery({queryKey:['replacement-slots',a.id,date,page],enabled:open&&datePattern.test(date),queryFn:({signal})=>api.slots(a.hospitalId,a.doctorId,date,date,page,{signal})})
  return <><Button variant="secondary" onClick={()=>{setOpen(v=>!v);setSelected(null)}}>{open?'Close rescheduling':'Reschedule appointment'}</Button>{open&&<div><p>Choose a replacement time with the same doctor. Your old booking is retained if the replacement fails.</p><label>Replacement date<input type="date" value={date} onChange={e=>{setDate(e.target.value);setSelected(null);setPage(0)}}/></label>{datePattern.test(date)&&<Result pending={slots.isPending} error={slots.error} retry={()=>void slots.refetch()}>
    {!slots.data?.items.length&&<p>No available replacement times.</p>}{slots.data?.items.map(s=><p key={`${s.sessionId}:${s.slotNo}`}><Button variant="secondary" onClick={()=>setSelected(s)}>{localTime(s.startsAt,s.zoneId)}</Button></p>)}<Pages page={page} total={slots.data?.total??0} change={n=>{setPage(n);setSelected(null)}}/>
    {selected&&<div role="group" aria-label="Confirm rescheduling"><p>Replace appointment with {localTime(selected.startsAt,selected.zoneId)}?</p><Button onClick={()=>void identity.patientCommand(async()=>{const r=await api.rescheduleAppointment(a.id,selected.sessionId,selected.slotNo,crypto.randomUUID());return 'Appointment rescheduled. Reference: '+r.id})}>Confirm rescheduling</Button></div>}
  </Result>}</div>}</>
}
