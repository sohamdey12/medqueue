import {useState,type FormEvent} from 'react'
import {Link,Navigate,useNavigate,useOutletContext} from 'react-router-dom'
import {useQuery} from '@tanstack/react-query'
import {useServices} from '../../app/providers'
import {Button,Feedback} from '../../shared/ui/Primitives'
import {ApiProblem} from '../../shared/api/client'
import type {AccountContext} from './IdentityPages'
import type {Registration} from '../../shared/api/contracts'

function message(error:unknown) {
  return error instanceof ApiProblem ? error.message : 'Connection interrupted. Please try again.'
}
function Demographics() {
  return <>
          <label>Home address<input name="address" autoComplete="street-address" required maxLength={240}/></label>
          <label>Date of birth<input type="date" name="birthDate" autoComplete="bday" required/></label>
          <label>Gender<select name="gender" required><option value="">Select an option</option>{['Woman','Man','Non-binary','Prefer not to say'].map(v=><option key={v}>{v}</option>)}</select></label>
  </>
}
function CodeInput() {
  return <label>Verification code<input name="code" inputMode="numeric" autoComplete="one-time-code" pattern="[0-9]{4,10}" required/></label>
}
export function VerificationForm({purpose}:{purpose:'register'|'recover'}) {
  const {self}=useOutletContext<AccountContext>()
  const {api}=useServices()
  const navigate=useNavigate()
  const [step,setStep]=useState<'details'|'channel'|'code'|'password'|'done'>('details')
  const [details,setDetails]=useState<Registration>()
  const [phone,setPhone]=useState('')
  const [channel,setChannel]=useState<'email'|'sms'>('email')
  const [busy,setBusy]=useState(false),[error,setError]=useState('')
  const register=purpose==='register'
  if (self) return <Navigate to="/profile" replace/>
  async function submit(e:FormEvent<HTMLFormElement>) {
    e.preventDefault()
    if (busy) return
    const data=new FormData(e.currentTarget), field=(k:string)=>String(data.get(k)??'')
    setError('');setBusy(true)
    try {
      if (step==='details' && register) {
        setDetails({email:field('email'),displayName:field('displayName'),password:field('password'),phone:field('phone'),
          address:field('address'),gender:field('gender'),birthDate:field('birthDate')})
        setStep('channel')
      } else if (step==='details' || step==='channel') {
        const to=register && details ? (channel==='email'?details.email:details.phone) : field('phone')
        await api.verify(purpose,register?channel:'sms',to)
        setPhone(to);setStep('code')
      } else if (step==='code') {
        await api.checkCode(field('code'))
        if (register && details) {
          await api.register(details)
          setDetails(undefined);navigate('/login',{replace:true,state:{verified:true}})
        } else setStep('password')
      } else if (step==='password') {
        await api.resetPassword(field('password'));setStep('done')
      }
    } catch (err) {setError(message(err))} finally {setBusy(false)}
  }
  if (step==='done') return <><h1>{register?'Account verified':'Password changed'}</h1>
    <p>Sign in with your email and password.</p><Button onClick={()=>navigate('/login',{replace:true})}>Sign in</Button></>
  return <><h1>{register?'Create a patient account':'Reset your password'}</h1>
    {error && <Feedback tone="error">{error}</Feedback>}
    <form key={step} className="account-form" onSubmit={submit}>
      {step==='details' && <>
        {register && <><label>Display name<input name="displayName" autoComplete="name" required maxLength={80}/></label>
          <label>Email<input name="email" type="email" autoComplete="email" required maxLength={254}/></label>
          <Demographics/></>}
        <label>Phone number with country code<input type="tel" name="phone" autoComplete="tel" placeholder="+91…" required pattern="[+][1-9][0-9]{7,14}"/></label>
        {register && <label>Password<input type="password" name="password" autoComplete="new-password" required minLength={12} maxLength={128}/></label>}
      </>}
      {step==='channel' && <label>Send verification code by<select value={channel} onChange={e=>setChannel(e.target.value==='sms'?'sms':'email')}>
        <option value="email">Email</option><option value="sms">Text message</option></select></label>}
      {step==='code' && <><p>{register?'Enter the code sent to '+phone:'If this number is registered for recovery, enter the code sent by SMS.'}</p><CodeInput/></>}
      {step==='password' && <label>New password<input type="password" name="password" autoComplete="new-password" required minLength={12} maxLength={128}/></label>}
      <Button disabled={busy}>{step==='code'?'Verify code':step==='password'?'Change password':step==='details' && register?'Register as a patient':'Send code'}</Button>
    </form>
    {step==='code' && <Button disabled={busy} variant="secondary" onClick={()=>{setError('');setStep(register?'channel':'details')}}>Request another code</Button>}
    <p><Link to="/login">Back to sign in</Link></p></>
}

function EnrollContact({saved}:{saved:()=>void}) {
  const {api}=useServices()
  const [busy,setBusy]=useState(false),[error,setError]=useState('')
  async function submit(e:FormEvent<HTMLFormElement>) {
    e.preventDefault()
    if (busy) return
    const data=new FormData(e.currentTarget)
    const field=(name:string)=>String(data.get(name)??'')
    setBusy(true);setError('')
    try {
      await api.enrollContact({address:field('address'),gender:field('gender'),birthDate:field('birthDate'),phone:field('phone'),password:field('password')})
      saved()
    } catch(err){setError(message(err))} finally {setBusy(false)}
  }
  return <form className="account-form" onSubmit={submit}><h2>Add your contact details</h2>
    <Demographics/><label>Phone number with country code<input name="phone" type="tel" autoComplete="tel" required pattern="[+][1-9][0-9]{7,14}"/></label>
    <label>Current password<input name="password" type="password" autoComplete="current-password" required maxLength={128}/></label>
    {error && <Feedback tone="error">{error}</Feedback>}<Button disabled={busy}>Save contact details</Button></form>
}

export function PatientContact() {
  const {api}=useServices()
  const [open,setOpen]=useState(false),[sent,setSent]=useState(false),[busy,setBusy]=useState(false),[error,setError]=useState('')
  const contact=useQuery({queryKey:['own-contact'],enabled:open,queryFn:({signal})=>api.contact({signal})})
  const d=contact.data
  async function verify(e:FormEvent<HTMLFormElement>) {
    e.preventDefault();if (!d || busy) return
    const data=new FormData(e.currentTarget)
    setBusy(true);setError('')
    try {
      if (sent) {await api.checkCode(String(data.get('code')));setSent(false);await contact.refetch()}
      else {await api.verify('phone','sms',d.phone);setSent(true)}
    } catch(err){setError(message(err))} finally {setBusy(false)}
  }
  return <section><Button variant="secondary" aria-expanded={open} onClick={()=>setOpen(!open)}>Patient details</Button>
    {open && (contact.isError?<><Feedback tone="error">Details unavailable.</Feedback><Button onClick={()=>void contact.refetch()}>Retry</Button></>
      :contact.isPending?<Feedback tone="loading">Loading details…</Feedback>:d?<><dl>
        <dt>Phone</dt><dd>{d.phone}</dd><dt>Home address</dt><dd>{d.address}</dd><dt>Date of birth</dt><dd>{d.birthDate}</dd><dt>Gender</dt><dd>{d.gender}</dd></dl>
        {d.phoneVerified?<p>Phone verified for password recovery.</p>:<form className="account-form" onSubmit={verify}>
          {sent && <CodeInput/>}{error && <Feedback tone="error">{error}</Feedback>}
          <Button disabled={busy}>{sent?'Verify code':'Verify recovery phone'}</Button></form>}</>:<EnrollContact saved={()=>void contact.refetch()}/>)}</section>
}
