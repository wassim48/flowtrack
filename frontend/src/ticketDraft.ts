import type {Ticket} from './board'

export const ticketFieldLabels = {
  title: 'Titre',
  description: 'Description',
  assignee: 'Responsable',
  labels: 'Étiquettes',
  dueDate: 'Échéance',
  storyPoints: 'Points d’effort',
  priority: 'Priorité',
}

export type TicketField = keyof typeof ticketFieldLabels
export type TicketDraft = Record<TicketField, string>
export type FieldConflict = {field: TicketField; current: string}

const fields = Object.keys(ticketFieldLabels) as TicketField[]

export function getTicketDraft(ticket: Ticket): TicketDraft {
  return {
    title: ticket.title,
    description: (ticket.description ?? '').replace(/\r\n?/g, '\n'),
    assignee: String(ticket.assigneeId ?? ''),
    labels: ticket.labels?.join(', ') ?? '',
    dueDate: ticket.dueDate ?? '',
    storyPoints: String(ticket.storyPoints ?? ''),
    priority: ticket.priority,
  }
}

export function splitTicketLabels(value: string) {
  return value.split(',').map(label => label.trim()).filter(Boolean)
}

function comparable(field: TicketField, value: string) {
  if (field === 'labels') {
    return JSON.stringify([...new Set(splitTicketLabels(value.toLowerCase()))].sort())
  }
  if (field === 'storyPoints' && value !== '') return String(Number(value))
  return field === 'title' ? value.trim() : value
}

export function rebaseTicketDraft(base: TicketDraft, draft: TicketDraft, latest: TicketDraft) {
  const merged = {...latest}
  const conflicts: FieldConflict[] = []

  for (const field of fields) {
    const previous = comparable(field, base[field])
    const mine = comparable(field, draft[field])
    const current = comparable(field, latest[field])
    if (mine === previous || mine === current) continue

    merged[field] = draft[field]
    if (current !== previous) conflicts.push({field, current: latest[field]})
  }

  return {draft: merged, conflicts}
}
