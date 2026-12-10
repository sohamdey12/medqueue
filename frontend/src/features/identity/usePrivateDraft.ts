import type { ChangeEvent } from 'react'
import { useServices } from '../../app/providers'
import type { DraftField, DraftKey } from './drafts'

// A handler from a discarded React tree cannot alter the next identity's drafts.
export function usePrivateDraft(key: DraftKey) {
  const { identity } = useServices()
  const generation = identity.scope.current().generation
  const read = (name: DraftField, fallback = '') => identity.readDraft(generation, key, name) ?? fallback
  const write = (name: DraftField, value: string) => identity.writeDraft(generation, key, name, value)
  const forget = (...names: DraftField[]) => identity.forgetDraft(generation, key, names)
  return { read, write, forget, field: (name: DraftField, fallback = '') => ({
    name, defaultValue: read(name, fallback),
    onChange: (event: ChangeEvent<HTMLInputElement | HTMLSelectElement>) => write(name, event.currentTarget.value),
  }) }
}
