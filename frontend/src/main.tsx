import { createRoot } from 'react-dom/client'
import { useEffect, useState } from 'react'
import './style.css'

type Connection = 'checking' | 'ready' | 'unavailable'

function SystemStatus() {
  const [connection, setConnection] = useState<Connection>('checking')
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    const controller = new AbortController()
    async function check() {
      try {
        const response = await fetch('/status', {
          signal: AbortSignal.any([controller.signal, AbortSignal.timeout(8000)]),
          cache: 'no-store',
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
    <main>
      <header>MedQueue</header>
      <section aria-labelledby="heading">
        <h1 id="heading">System status</h1>
        <p role="status">{message[connection]}</p>
        <button disabled={connection === 'checking'} onClick={() => {
          setConnection('checking')
          setAttempt(value => value + 1)
        }}>Check connection</button>
      </section>
    </main>
  )
}

createRoot(document.getElementById('root')!).render(<SystemStatus />)
