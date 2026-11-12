import {columns,labels,type Status,type Ticket} from './board'

export type Filters = {query:string;status:Status|'';priority:string;assignee:string;label:string}
export const emptyFilters:Filters = {query:'',status:'',priority:'',assignee:'',label:''}
type Member = {id:number;name:string;currentUser:boolean}

function normalized(value:string) {
  return value.normalize('NFD').replace(/[\u0300-\u036f]/g,'').toLocaleLowerCase('fr').trim()
}

export function matchesFilters(ticket:Ticket,filters:Filters,currentUserId?:number):boolean {
  const query=normalized(filters.query)
  const words=query.split(/\s+/).filter(Boolean)
  const text=normalized(ticket.issueKey+' '+ticket.title)
  if (!words.every(word=>text.includes(word))) return false
  if (filters.label && !ticket.labels?.includes(filters.label)) return false
  if (filters.status && ticket.status!==filters.status) return false
  if (filters.priority && ticket.priority!==filters.priority) return false
  if (filters.assignee==='me') return currentUserId!==undefined && ticket.assigneeId===currentUserId
  if (filters.assignee==='none') return ticket.assigneeId==null
  return !filters.assignee || ticket.assigneeId===Number(filters.assignee)
}

export function BoardFilters({value,onChange,members,visible,total,availableLabels}:{
  value:Filters;onChange:(filters:Filters)=>void;members:Member[];visible:number;total:number;availableLabels:string[]
}) {
  const current=members.find(m=>m.currentUser)
  const active=Object.values(value).some(Boolean)
  return <div className="board-filters" role="search" aria-label="Filtres du tableau">
    <label className="ticket-search">Rechercher un ticket<input type="search" value={value.query}
      placeholder="Clé ou titre du ticket" onChange={e=>onChange({...value,query:e.target.value})}/></label>
    <label>Responsable<select value={value.assignee} onChange={e=>onChange({...value,assignee:e.target.value})}>
      <option value="">Tous les responsables</option>
      {current && <option value="me">Mes tickets</option>}
      <option value="none">Non assignés</option>
      {members.map(m=><option key={m.id} value={m.id}>{m.name}</option>)}
    </select></label>
    <label>Étiquette<select value={value.label} onChange={e=>onChange({...value,label:e.target.value})}>
      <option value="">Toutes les étiquettes</option>
      {Array.from(new Set([...availableLabels,...(value.label?[value.label]:[])])).sort().map(label=><option key={label} value={label}>{label}</option>)}
    </select></label>
    <label>Statut<select value={value.status} onChange={e=>onChange({...value,status:e.target.value as Filters['status']})}>
      <option value="">Tous les statuts</option>
      {columns.map(status=><option key={status} value={status}>{labels[status]}</option>)}
    </select></label>
    <label>Priorité<select value={value.priority} onChange={e=>onChange({...value,priority:e.target.value})}>
      <option value="">Toutes les priorités</option>
      <option value="LOW">Basse</option><option value="MEDIUM">Normale</option>
      <option value="HIGH">Haute</option><option value="CRITICAL">Critique</option>
    </select></label>
    <button type="button" disabled={!active} onClick={()=>onChange({...emptyFilters})}>Effacer les filtres</button>
    <p role="status">{visible} / {total} tickets affichés</p>
  </div>
}
