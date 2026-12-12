import { useQuery } from '@tanstack/react-query'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import { useServices } from '../../app/providers'
import { Button, Panel, Feedback } from '../../shared/ui/Primitives'

export function DirectorySearch({target, initial = ''}: {target: '/hospitals' | '/doctors'; initial?: string}) {
  const navigate = useNavigate()
  const hospitals = target === '/hospitals'
  return <form role="search" className="directory-search" onSubmit={event => {
    event.preventDefault()
    const q = String(new FormData(event.currentTarget).get('q') ?? '').trim()
    navigate(target + (q ? '?' + new URLSearchParams({q}) : ''))
  }}>
    <label>{hospitals ? 'Hospital name' : 'Doctor name, specialty or department'}
      <input key={initial} name="q" type="search" maxLength={100} defaultValue={initial} placeholder={hospitals ? 'Enter hospital name' : 'Search doctors'} />
    </label><Button>{hospitals ? 'Find Hospitals' : 'Find Doctors'}</Button>
  </form>
}

export function ConsultationHours({session}: {session: {startsAt:string; endsAt:string; zoneId:string} | null}) {
  if (!session) return <p>Consultation hours have yet to be published.</p>
  const format = (instant: string, options: Intl.DateTimeFormatOptions) =>
    new Intl.DateTimeFormat(undefined, {...options,timeZone:session.zoneId}).format(new Date(instant))
  return <p>Next session · {format(session.startsAt,{weekday:'short',month:'short',day:'numeric'})}
    {' · '}{format(session.startsAt,{timeStyle:'short'})} – {format(session.endsAt,{timeStyle:'short'})} (hospital local time)</p>
}

export function Doctors() {
  const {api} = useServices()
  const [params, setParams] = useSearchParams()
  const search = params.get('q') ?? ''
  const rawPage = Number(params.get('page'))
  const page = Number.isSafeInteger(rawPage) && rawPage >= 0 ? rawPage : 0
  const select = (next: number) => setParams({q:search, page:String(next)})
  const result = useQuery({queryKey:['doctor-directory',search,page], queryFn:({signal})=>api.findDoctors(search,page,{signal})})
  return <Panel className="mq-public-enter"><h1>Find Doctors</h1>
    <DirectorySearch target="/doctors" initial={search}/>
    {result.isPending ? <Feedback tone="loading">Loading doctors…</Feedback> : result.isError
      ? <><Feedback tone="error">Doctor directory unavailable.</Feedback><Button onClick={()=>void result.refetch()}>Retry</Button></>
      : <>{!result.data.total && <p>No matching doctors. Try another name or specialty.</p>}
        <ul className="mq-record-grid">{result.data.items.map(d=><li key={d.hospitalId+d.doctorId}>
          <h2>{d.displayName}</h2><p>{d.qualifications}</p><p>{d.specialty} · {d.departmentName}</p><p>{d.hospitalName}</p><ConsultationHours session={d.nextSession}/>
          <Link to={`/hospitals/${d.hospitalId}/doctors/${d.doctorId}`}>View available times</Link>
        </li>)}</ul>
        {(page>0 || result.data.total>20) && <nav aria-label="Doctor results pages">
          <Button disabled={!page} onClick={()=>select(page-1)}>Previous</Button> Page {page+1}{' '}
          <Button disabled={(page+1)*20>=result.data.total} onClick={()=>select(page+1)}>Next</Button></nav>}
      </>}
  </Panel>
}
