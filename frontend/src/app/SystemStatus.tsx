import { useEffect, useState } from 'react'
import { Button, Feedback, Panel } from '../shared/ui/Primitives'

type Connection = 'checking' | 'ready' | 'unavailable'

export function SystemStatus() {
  const [connection, setConnection] = useState<Connection>('checking')
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    const controller = new AbortController()
    async function check() {
      try {
        const response = await fetch('/status', {
          signal: AbortSignal.any([controller.signal, AbortSignal.timeout(8000)]),
          cache: 'no-store',
          credentials: 'same-origin',
          mode: 'same-origin',
          redirect: 'error',
        })
        const health = response.ok ? await response.json() : null
        if (!controller.signal.aborted) setConnection(health?.status === 'UP' ? 'ready' : 'unavailable')
      } catch {
        if (!controller.signal.aborted) setConnection('unavailable')
      }
    }
    void check()
    return () => controller.abort()
  }, [attempt])

  const message = {
    checking: 'Checking the connection…',
    ready: 'The application and database are ready.',
    unavailable: 'The service is unavailable. Check again after the stack starts.',
  }
  return (
    <div>
      <Panel className="mq-public-enter" aria-labelledby="heading">
        <h1 id="heading">System status</h1>
        <Feedback tone={connection === 'checking' ? 'loading' : connection === 'ready' ? 'success' : 'info'}>{message[connection]}</Feedback>
        <Button disabled={connection === 'checking'} onClick={() => {
          setConnection('checking')
          setAttempt(value => value + 1)
        }}>Check connection</Button>
      </Panel>
    </div>
  )
}
