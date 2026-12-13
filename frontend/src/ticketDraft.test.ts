import {describe, expect, it} from 'vitest'
import {rebaseTicketDraft, type TicketDraft} from './ticketDraft'

const base: TicketDraft = {
  title: 'Vérifier la connexion',
  description: 'Contexte initial',
  assignee: '7',
  labels: 'backend, sécurité',
  dueDate: '2026-12-16',
  storyPoints: '3',
  priority: 'MEDIUM',
}

describe('rebaseTicketDraft', () => {
  it('carries independent changes from both editors, including cleared fields', () => {
    const result = rebaseTicketDraft(
      base,
      {...base, assignee: '', dueDate: '', storyPoints: '0'},
      {...base, title: 'Valider la connexion', priority: 'HIGH'},
    )

    expect(result).toEqual({
      draft: {...base, assignee: '', dueDate: '', storyPoints: '0', title: 'Valider la connexion', priority: 'HIGH'},
      conflicts: [],
    })
  })

  it('retains both values when both editors changed the same field differently', () => {
    const result = rebaseTicketDraft(
      base,
      {...base, description: 'Brouillon Alice'},
      {...base, description: 'Version Bob', priority: 'HIGH'},
    )

    expect(result.draft.description).toBe('Brouillon Alice')
    expect(result.draft.priority).toBe('HIGH')
    expect(result.conflicts).toEqual([{field: 'description', current: 'Version Bob'}])
  })

  it('treats equivalent label sets as the same change', () => {
    const latest = {...base, labels: 'api, backend'}
    const result = rebaseTicketDraft(base, {...base, labels: 'Backend, API, api'}, latest)

    expect(result).toEqual({draft: latest, conflicts: []})
  })
})
