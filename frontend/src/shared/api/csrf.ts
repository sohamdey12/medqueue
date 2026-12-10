import { InvalidResponse, record, text } from './contracts'
import { readProblem, TransportFailure } from './problems'
type Token = { headerName: string; token: string }
export type Fetcher = typeof fetch
// In-memory per-client state. Generation prevents obsolete requests restoring stale tokens.
export class CsrfState {
  private generation = 0
  private value?: Token
  private pending?: Promise<Token>
  constructor(private readonly fetcher: Fetcher) {}
  clear() { this.generation++; this.value = undefined; this.pending = undefined }
  get(): Promise<Token> {
    if (this.value) return Promise.resolve(this.value)
    if (this.pending) return this.pending
    const generation = this.generation
    const task = this.load().then(value => {
      if (generation !== this.generation) throw new DOMException('Obsolete session', 'AbortError')
      this.value = value; return value
    }).finally(() => { if (generation === this.generation) this.pending = undefined })
    this.pending = task
    return task
  }
  private async load(): Promise<Token> {
    let response: Response
    try { response = await this.fetcher('/api/v1/auth/csrf', { credentials: 'same-origin', mode: 'same-origin', redirect: 'error', cache: 'no-store', signal: AbortSignal.timeout(8000), headers: { Accept: 'application/json' } }) }
    catch { throw new TransportFailure(false) }
    if (!response.ok) throw await readProblem(response)
    if (response.status !== 200 || response.headers.get('content-type')?.split(';')[0].trim().toLowerCase() !== 'application/json') throw new InvalidResponse()
    let value: unknown
    try { value = await response.json() } catch { throw new InvalidResponse() }
    const o = record(value); const headerName = text(o.headerName); const token = text(o.token)
    if (!/^X-(?:CSRF|XSRF)-TOKEN$/i.test(headerName) || !token || /[\r\n]/.test(token)) throw new InvalidResponse()
    return { headerName, token }
  }
}
