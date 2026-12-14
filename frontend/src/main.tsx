import {useEffect, useId, useState, useRef, type ChangeEvent} from 'react'
import {createRoot} from 'react-dom/client'
import {api, auth, ApiError} from './api'
import {columns, labels, transition, type Board, type Ticket, type Status} from './board'
import {Comments} from './Comments'
import {Inbox} from './Inbox'
import {Activity} from './Activity'
import {watchBoard} from './watchBoard'
import {BoardFilters,matchesFilters,emptyFilters,type Filters} from './BoardFilters'
import {Sprints} from './Sprints'
import {Reports} from './Reports'
import {Members} from './Members'
import {getTicketDraft, rebaseTicketDraft, splitTicketLabels, ticketFieldLabels, type FieldConflict, type TicketDraft, type TicketField} from './ticketDraft'
import './style.css'

type Project = {id:number; name:string; projectKey:string}
const message = (e:unknown) => e instanceof Error ? e.message : 'Connexion impossible.'
const priorities:Record<string,string> = {LOW:'Basse',MEDIUM:'Normale',HIGH:'Haute',CRITICAL:'Critique'}
const types:Record<string,string> = {TASK:'Tâche',BUG:'Anomalie',STORY:'Récit utilisateur'}
type Member = {id:number; name:string; role:string; currentUser:boolean}
function ProjectBoard({project,onLostAccess,notificationTicket,setNotificationTicket}:{
  project:Project
  onLostAccess:(id:number)=>void
  notificationTicket:Ticket|null
  setNotificationTicket:(ticket:Ticket|null)=>void
}) {
  const [view,setView]=useState<'board'|'sprints'|'reports'>('board')
  const [filters,setFilters]=useState<Filters>({...emptyFilters})
  const [members,setMembers]=useState<Member[]>([])
  const writable=members.some(m=>m.currentUser && m.role!=='VIEWER')
  const [editing,setEditing] = useState<Ticket|null>(null)
  const dragRef=useRef<Ticket|null>(null)
  const [moving,setMoving]=useState(false)
  const [dragging,setDragging]=useState<Ticket|null>(null)
  function endDrag(){dragRef.current=null;setDragging(null)}
  function dropIn(status:Status){
    const ticket=dragRef.current
    endDrag()
    if(!ticket || !writable || moving || error)return
    const next=transition(ticket)
    if(next?.newStatus===status)void move(ticket)
    else if(next && ticket.status!==status)setFeedback('Déplacement autorisé vers « '+labels[next.newStatus]+' ».')
  }
  const [history,setHistory]=useState<Ticket|null>(null)
  const [board,setBoard] = useState<Board|null>(null)
  const [error,setError] = useState('')
  const [busy,setBusy] = useState(false)
  const [feedback,setFeedback] = useState('')
  const [revision,reload] = useState(0)
  const boardRequest=useRef<AbortController|null>(null)
  useEffect(()=>{
    if (!notificationTicket || !board) return
    setView('board')
    setHistory(null)
    setEditing(notificationTicket)
    setNotificationTicket(null)
  },[notificationTicket,board,setNotificationTicket])
  useEffect(()=>watchBoard(project.id,()=>reload(n=>n+1)),[project.id])
  useEffect(() => {
    const controller = new AbortController()
    boardRequest.current=controller
    setError(''); setBusy(true)
    Promise.all([api<Board>('/projects/'+project.id+'/board',{signal:controller.signal}),api<Member[]>('/projects/'+project.id+'/members',{signal:controller.signal})])
      .then(([data,team]) => {if (!controller.signal.aborted) {setBoard(data);setMembers(team)}})
      .catch(e => {
        if(controller.signal.aborted)return
        if(e instanceof ApiError && e.status===403){setBoard(null);setMembers([]);setEditing(null);setHistory(null);onLostAccess(project.id)}
        else setError(message(e))
      })
      .finally(() => {if (!controller.signal.aborted) setBusy(false)})
    return () => controller.abort()
  },[project.id,revision])
  async function move(ticket:Ticket) {
    const body = transition(ticket)
    if (!body || moving || !writable) return
    setMoving(true); setBusy(true); setError('')
    try {
      await api('/projects/'+project.id+'/issues/'+ticket.issueNumber+'/status',{method:'PATCH',body:JSON.stringify(body)})
      setFeedback(ticket.issueKey+' déplacé vers « '+labels[body.newStatus]+' ».'); reload(r=>r+1)
    } catch(e) {
      setError(e instanceof ApiError && e.status===409 ? 'Ce ticket a été modifié depuis son affichage. Rechargez le tableau avant de le déplacer.' : message(e))
      setBusy(false)
    } finally {setMoving(false)}
  }
  const currentUserId=members.find(m=>m.currentUser)?.id
  const visibleBoard=board && Object.fromEntries(columns.map(status=>[
    status,board[status].filter(ticket=>matchesFilters(ticket,filters,currentUserId))
  ])) as Board|null
  const visibleCount=visibleBoard ? columns.reduce((n,status)=>n+visibleBoard[status].length,0) : 0
  const totalCount=board ? columns.reduce((n,status)=>n+board[status].length,0) : 0
  const filtering=Object.values(filters).some(Boolean)
  return <main><header><div><small>{project.projectKey} / Tableau Kanban</small><h1>{project.name}</h1></div><button onClick={()=>reload(r=>r+1)} disabled={busy}>↻ Actualiser</button></header>
    {error && <p className="notice" role="alert">{error}</p>}
    {!board && !error && <p role="status">Chargement du tableau…</p>}
    <p className="feedback" role="status">{feedback}</p>
    <div className="project-views" role="group" aria-label="Vue du projet">
      <button aria-pressed={view==='board'} onClick={()=>setView('board')}>Tableau</button>
      <button aria-pressed={view==='sprints'} onClick={()=>setView('sprints')}>Sprints</button>
      <button aria-pressed={view==='reports'} onClick={()=>setView('reports')}>Rapports</button>
    </div>
    {view==='sprints' && <Sprints projectId={project.id} admin={members.some(m=>m.currentUser && m.role==='PROJECT_ADMIN')} revision={revision}/>}
    {view==='reports' && <Reports projectId={project.id} revision={revision}/>}
    <div hidden={view!=='board'}>
    {board && <Members projectKey={project.projectKey} projectId={project.id} members={members} changed={()=>reload(n=>n+1)}/>}
    {board && writable && <NewTicket members={members} projectId={project.id} onCreated={key=>{setFeedback(key+' ajouté dans « À faire ».');reload(r=>r+1)}}/>}
    {board && <BoardFilters value={filters} onChange={setFilters} members={members} visible={visibleCount} total={totalCount} availableLabels={Array.from(new Set(columns.flatMap(status=>board[status].flatMap(ticket=>ticket.labels || [])))).sort()}/>}
    {board && visibleCount===0 && totalCount>0 && <p role="status">Aucun ticket ne correspond aux filtres. Modifiez-les ou cliquez sur « Effacer les filtres ».</p>}
    {board && writable && <p id="drag-help" className="drag-help">Glissez une carte vers la colonne suivante ou utilisez son bouton de déplacement.</p>}
    {board && visibleBoard && <div className="board" aria-busy={busy}>{columns.map(status=><section key={status} data-status={status}
      data-drop-target={dragging && transition(dragging)?.newStatus===status ? 'true' : undefined}
      onDragOver={event=>{
        if(!dragRef.current)return
        event.preventDefault()
        event.dataTransfer.dropEffect=writable && !moving && !error && transition(dragRef.current)?.newStatus===status?'move':'none'
      }}
      onDrop={event=>{event.preventDefault();dropIn(status)}}><h2><i/>{labels[status]} <span>{visibleBoard[status].length}{filtering && " / "+board[status].length}</span></h2>
    {visibleBoard[status].map(ticket=><article key={ticket.issueNumber} draggable={writable && !moving && !error && !!transition(ticket)}
      data-dragging={dragging?.issueNumber===ticket.issueNumber?'true':undefined}
      aria-describedby={writable?'drag-help':undefined}
      onDragStart={event=>{
        if(!writable || moving || error || !transition(ticket)){event.preventDefault();return}
        dragRef.current={...ticket};setDragging(ticket)
        event.dataTransfer.effectAllowed='move'
        event.dataTransfer.setData('text/plain',ticket.issueKey)
      }}
      onDragEnd={endDrag}><small>{ticket.issueKey}</small><h3><button className="ticket-link" onClick={()=>setEditing(ticket)}>{ticket.title}</button></h3><p className="ticket-meta"><span>{types[ticket.issueType] || ticket.issueType}</span><span>Priorité {(priorities[ticket.priority] || ticket.priority).toLowerCase()}</span></p>
    {!!ticket.labels?.length && <ul className="ticket-labels" aria-label={'Étiquettes de '+ticket.issueKey}>{ticket.labels.map(label=><li key={label}>{label}</li>)}</ul>}
    {(ticket.dueDate || ticket.storyPoints!=null) && <p className="ticket-planning">
      {ticket.dueDate && <span>Échéance <time dateTime={ticket.dueDate}>{new Date(ticket.dueDate+'T00:00:00').toLocaleDateString('fr-FR')}</time></span>}
      {ticket.storyPoints!=null && <span>{ticket.storyPoints} points</span>}
    </p>}
    <p>{members.find(m=>m.id===ticket.assigneeId)?.name || 'Non assigné'}</p>
    <button aria-label={'Historique de '+ticket.issueKey} onClick={()=>setHistory(ticket)}>Historique</button>
    {writable && transition(ticket) && <button disabled={moving || !!error} onClick={()=>move(ticket)}>Passer en « {labels[transition(ticket)!.newStatus]} » →</button>}</article>)}
    {!visibleBoard[status].length && <p className="empty">{board[status].length ? "Aucun résultat dans cette colonne" : "Aucun ticket"}</p>}</section>)}</div>}
    </div>
    {history && <HistoryDialog projectId={project.id} ticket={history} close={()=>setHistory(null)}/>}
    {editing && <TicketEditor key={editing.issueNumber} ticket={editing} members={members} writable={writable} projectId={project.id} close={()=>setEditing(null)} saved={(result,updated)=>{
      // A board read started before the save must not restore the old ticket.
      boardRequest.current?.abort()
      setBoard(current => current && Object.fromEntries(columns.map(status => {
        const remaining = current[status].filter(ticket => ticket.issueNumber !== editing.issueNumber)
        if (updated?.status === status) {
          remaining.push(updated)
          remaining.sort((a, b) => b.issueNumber - a.issueNumber)
        }
        return [status, remaining]
      })) as Board | null)
      setFeedback(editing.issueKey+" "+result);setEditing(null);reload(r=>r+1)
    }}/>}</main>
}
function HistoryDialog({projectId,ticket,close}:{projectId:number;ticket:Ticket;close:()=>void}) {
  const ref=useRef<HTMLDialogElement>(null)
  useEffect(()=>{const dialog=ref.current!;dialog.showModal();return ()=>dialog.close()},[])
  return <dialog ref={ref} aria-label={'Historique de '+ticket.issueKey} onCancel={e=>{e.preventDefault();close()}}>
    <div className="history-heading"><strong>{ticket.issueKey} · {ticket.title}</strong><button onClick={close}>Fermer</button></div>
    <Activity projectId={projectId} number={ticket.issueNumber}/>
  </dialog>
}
function TicketFields({draft, change, members}:{
  draft?: TicketDraft
  change?: (name: TicketField, value: string) => void
  members: Member[]
}) {
  const labelHelp = useId()
  const assignees = members.filter(member => member.role !== 'VIEWER')

  function field(name: TicketField) {
    return {
      name,
      value: draft?.[name],
      onChange: change && ((event: ChangeEvent<HTMLInputElement | HTMLTextAreaElement | HTMLSelectElement>) => {
        change(name, event.target.value)
      }),
    }
  }

  return <>
    <label>{ticketFieldLabels.title}<input {...field('title')} required maxLength={255}/></label>
    <label>{ticketFieldLabels.description}<textarea {...field('description')} rows={5}/></label>
    {!draft && <label>Type<select name="issueType" defaultValue="TASK">{Object.entries(types).map(([key, label]) => <option key={key} value={key}>{label}</option>)}</select></label>}
    <label>{ticketFieldLabels.assignee}<select {...field('assignee')}>
      <option value="">Non assigné</option>
      {assignees.map(member => <option key={member.id} value={member.id}>{member.name}</option>)}
      {draft?.assignee && !assignees.some(member => String(member.id) === draft.assignee) &&
        <option value={draft.assignee} disabled>Responsable indisponible</option>}
    </select></label>
    <label>{ticketFieldLabels.labels}<input {...field('labels')} placeholder="backend, sécurité" aria-describedby={labelHelp}/></label>
    <small id={labelHelp}>Séparez les étiquettes par une virgule. Maximum 10, de 40 caractères chacune.</small>
    <label>{ticketFieldLabels.dueDate}<input {...field('dueDate')} type="date"/></label>
    <label>{ticketFieldLabels.storyPoints}<input {...field('storyPoints')} type="number" min={0} max={1000} step={1}/></label>
    <label>{ticketFieldLabels.priority}<select {...field('priority')} defaultValue={draft ? undefined : 'MEDIUM'}>
      {Object.entries(priorities).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
    </select></label>
  </>
}

function showField(field: TicketField, value: string, members: Member[]) {
  if (field === 'assignee') return value ? members.find(member => String(member.id) === value)?.name ?? 'Responsable indisponible' : 'Non assigné'
  if (field === 'priority') return priorities[value] ?? value
  return value || 'Vide'
}

function TicketEditor({ticket, projectId, close, saved, members, writable}:{
  members: Member[]
  writable: boolean
  ticket: Ticket
  projectId: number
  close: () => void
  saved: (result: string, updated?: Ticket) => void
}) {
  const [{base, draft, conflicts}, setEditor] = useState(() => ({
    base: ticket,
    draft: getTicketDraft(ticket),
    conflicts: [] as FieldConflict[],
  }))
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const ref = useRef<HTMLDialogElement>(null)
  const reviewRef = useRef<HTMLDivElement>(null)
  const path = '/projects/' + projectId + '/issues/' + ticket.issueNumber

  useEffect(() => {
    const dialog = ref.current!
    dialog.showModal()
    return () => dialog.close()
  }, [])
  useEffect(() => {
    if (base.version !== ticket.version) reviewRef.current?.focus()
  }, [base.version, ticket.version, conflicts.length])

  function chooseValue(field: TicketField, value: string) {
    setEditor(current => ({
      ...current,
      draft: {...current.draft, [field]: value},
      conflicts: current.conflicts.filter(conflict => conflict.field !== field),
    }))
  }

  return <dialog ref={ref} aria-label={ticket.issueKey} onCancel={event => {event.preventDefault(); if (!busy) close()}}>
    <form className="create" onSubmit={async event => {
      event.preventDefault()
      if (busy || !writable || conflicts.length) return
      const title = draft.title.trim()
      if (!title) {setError('Saisissez un titre.'); return}
      const assignmentChanged = draft.assignee !== String(base.assigneeId ?? '')
      if (assignmentChanged && draft.assignee && !members.some(member => String(member.id) === draft.assignee && member.role !== 'VIEWER')) {
        setError('Choisissez un responsable disponible ou « Non assigné ».')
        return
      }
      setBusy(true)
      setError('')
      try {
        const updated = await api<Ticket>(path, {
          method: 'PATCH',
          body: JSON.stringify({
            title,
            labels: splitTicketLabels(draft.labels),
            description: draft.description,
            priority: draft.priority,
            assignment: assignmentChanged ? {userId: Number(draft.assignee) || null} : undefined,
            planning: {
              dueDate: draft.dueDate || null,
              storyPoints: draft.storyPoints === '' ? null : Number(draft.storyPoints),
            },
            expectedVersion: base.version,
          }),
        })
        saved('mis à jour.', updated)
      } catch (e) {
        if (!(e instanceof ApiError && e.status === 409)) {
          setError(message(e))
          return
        }
        try {
          const latest = await api<Ticket>(path, {cache: 'no-store'})
          setEditor({base: latest, ...rebaseTicketDraft(getTicketDraft(base), draft, getTicketDraft(latest))})
        } catch (loadError) {
          setError(loadError instanceof ApiError && loadError.status === 404
            ? 'Ce ticket a été supprimé. Vous pouvez copier votre brouillon.'
            : 'La version actuelle est inaccessible. Votre brouillon est conservé. Réessayez d’enregistrer.')
        }
      } finally {
        setBusy(false)
      }
    }}>
      <h2>{ticket.issueKey}</h2><p>{types[base.issueType]} · {labels[base.status]}</p>
      {base.version !== ticket.version && <div ref={reviewRef} tabIndex={-1} className="notice ticket-review">
        {conflicts.length ? <>
          <p role="alert">Plusieurs personnes ont modifié ce ticket. Choisissez une valeur pour chaque champ en conflit.</p>
          {conflicts.map(({field, current}) => <fieldset className="ticket-conflict" key={field}>
            <legend>{ticketFieldLabels[field]}</legend>
            <div className="ticket-conflict-values">
              <div>
                <strong>Valeur actuelle</strong>
                <p>{showField(field, current, members)}</p>
                <button type="button" disabled={!writable} onClick={() => chooseValue(field, current)}>Garder cette valeur</button>
              </div>
              <div>
                <strong>Votre brouillon</strong>
                <p>{showField(field, draft[field], members)}</p>
                <button type="button" disabled={!writable} onClick={() => chooseValue(field, draft[field])}>Garder mon brouillon</button>
              </div>
            </div>
          </fieldset>)}
        </> : <p role="status">La fiche a été actualisée. Vérifiez votre brouillon avant d’enregistrer.</p>}
      </div>}
      <fieldset disabled={!writable || busy || !!conflicts.length} className="ticket-editor-fields">
        <TicketFields draft={draft} members={members} change={(name, value) => {
          setEditor(current => ({...current, draft: {...current.draft, [name]: value}}))
        }}/>
      </fieldset>
      {error && <p role="alert">{error}</p>}
      {members.some(m=>m.currentUser && m.role==='PROJECT_ADMIN') && <button type="button" disabled={busy || !!conflicts.length} onClick={async ()=>{
        if (!window.confirm('Supprimer définitivement le ticket '+ticket.issueKey+' ?')) return
        setBusy(true);setError('')
        try {
          await api<void>(path+'?expectedVersion='+base.version,{method:'DELETE'})
          saved('supprimé.')
        } catch(e) {setError(e instanceof ApiError && e.status===409 ? 'Ce ticket a changé. Fermez la fiche et actualisez avant de le supprimer.' : message(e))}
        finally {setBusy(false)}
      }}>Supprimer le ticket</button>}
      {writable && <button disabled={busy || !!conflicts.length}>Enregistrer</button>}<button type="button" disabled={busy} onClick={close}>Fermer</button>
    </form>
    <Comments projectId={projectId} number={ticket.issueNumber} writable={writable}/>
    <Activity projectId={projectId} number={ticket.issueNumber}/>
  </dialog>
}
function FirstProject({onCreated}:{onCreated:(project:Project)=>void}) {
  const [error,setError] = useState('')
  const [busy,setBusy] = useState(false)
  return <form className="create" onSubmit={async event=>{
    event.preventDefault()
    if (busy) return
    const form = new FormData(event.currentTarget)
    const name = String(form.get('name')).trim()
    const projectKey = String(form.get('key')).trim().toUpperCase()
    if (!name) {setError('Saisissez un nom de projet.'); return}
    setBusy(true); setError('')
    try {
      onCreated(await api<Project>('/projects',{method:'POST',body:JSON.stringify({name,projectKey,description:form.get('description')})}))
    } catch(e) {
      setError(e instanceof ApiError && e.status===409 ? 'Cette clé est déjà utilisée. Choisissez une autre clé.' : message(e))
    } finally {setBusy(false)}
  }}>
    <h2>Créer un projet</h2>
    <label>Nom du projet<input name="name" maxLength={150} placeholder="Projet démo" required/></label>
    <label>Clé du projet<input name="key" pattern="[A-Za-z][A-Za-z0-9]{1,9}" minLength={2} maxLength={10} placeholder="DEMO" required aria-describedby="key-help"/></label>
    <label>Description du projet<textarea name="description" rows={3}/></label>
    <small id="key-help">2 à 10 lettres ou chiffres, en commençant par une lettre.</small>
    {error && <p role="alert">{error}</p>}
    <button disabled={busy}>{busy ? 'Création…' : 'Créer le projet'}</button>
  </form>
}
function NewTicket({projectId,onCreated,members}:{members:Member[];projectId:number;onCreated:(key:string)=>void}) {
  const [error,setError] = useState('')
  const [busy,setBusy] = useState(false)
  return <details><summary>+ Ajouter un ticket</summary><form className="create" onSubmit={async event=>{
    event.preventDefault()
    if (busy) return
    const form=event.currentTarget
    const data=new FormData(form)
    const title=String(data.get('title')).trim()
    if (!title) {setError('Saisissez un titre.');return}
    setBusy(true);setError('')
    try {
      const created = await api<Ticket>('/projects/'+projectId+'/issues',{method:'POST',body:JSON.stringify({title,labels:splitTicketLabels(String(data.get('labels') || '')),dueDate:data.get('dueDate') || null,storyPoints:data.get('storyPoints')===''?null:Number(data.get('storyPoints')),assigneeId:Number(data.get('assignee')) || null,issueType:data.get('issueType'),description:data.get('description'),priority:data.get('priority')})})
      form.reset();const panel = form.closest('details'); if (panel) {panel.open=false;panel.querySelector('summary')?.focus()} onCreated(created.issueKey)
    } catch(e) {setError(message(e))} finally {setBusy(false)}
  }}><TicketFields members={members}/>
  {error && <p role="alert">{error}</p>}<button disabled={busy}>{busy ? 'Création…' : 'Créer le ticket'}</button></form></details>
}
function Workspace(){
  const [creating,setCreating] = useState(false)
  const [projects,setProjects] = useState<Project[]|null>(null)
  const [id,select] = useState(0)
  const [error,setError] = useState('')
  const [notificationTicket,setNotificationTicket] = useState<Ticket|null>(null)
  const [username,setUsername]=useState<string>(()=>auth.tokenParsed?.preferred_username || auth.tokenParsed?.email || '')
  const storageKey='flowtrack:project:'+auth.subject
  function chooseProject(id:number){select(id);sessionStorage.setItem(storageKey,String(id));setCreating(false);setNotificationTicket(null)}
  async function openNotificationTicket({projectId,ticket}:{projectId:number;ticket:Ticket},signal:AbortSignal){
    const visibleProjects=await api<Project[]>('/projects',{signal})
    if (signal.aborted) return
    if (!visibleProjects.some(project=>project.id===projectId)) throw new ApiError(403,'Accès retiré.')
    setProjects(visibleProjects)
    chooseProject(projectId)
    setNotificationTicket(ticket)
  }
  useEffect(()=>{api<{username:string;email:string}>('/me').then(profile=>{setUsername(profile.username || profile.email);return api<Project[]>('/projects')}).then(rows=>{setProjects(rows);select(rows.find(p=>p.id===Number(sessionStorage.getItem(storageKey)))?.id || rows[0]?.id || 0)}).catch(e=>setError(message(e)))},[])
  function lostAccess(projectId:number){
    setProjects(rows=>rows?.filter(p=>p.id!==projectId) || [])
    chooseProject(projects?.find(p=>p.id!==projectId)?.id || 0)
    setError('Votre accès à ce projet a été retiré.')
  }
  function created(p:Project){setProjects(list=>[...(list || []),p]);chooseProject(p.id)}
  const project=projects?.find(p=>p.id===id)
  return <><nav><strong>FlowTrack</strong>{projects?.length ? <label>Projet <select value={id} onChange={e=>{chooseProject(Number(e.target.value))}}>{projects.map(p=><option value={p.id} key={p.id}>{p.name}</option>)}</select></label> : null}{!!projects?.length && <button onClick={()=>setCreating(!creating)}>{creating ? "Retour au tableau" : "+ Nouveau projet"}</button>}<span className="session-account">Compte connecté : <b>{username || 'Chargement…'}</b></span><Inbox onOpenTicket={openNotificationTicket}/><button onClick={()=>auth.logout({redirectUri:location.origin})}>Déconnexion</button></nav>
  {creating ? <main><FirstProject onCreated={created}/></main> : project ? <ProjectBoard key={project.id} project={project} onLostAccess={lostAccess} notificationTicket={notificationTicket} setNotificationTicket={setNotificationTicket}/> : <main><h1>Mes projets</h1><p role="status">{error || (projects ? 'Aucun projet associé à votre compte.' : 'Chargement des projets…')}</p>{projects?.length===0 && <FirstProject onCreated={created}/>}{error && <button onClick={()=>location.reload()}>Réessayer</button>}</main>}</>
}
const root=createRoot(document.getElementById('root')!)
root.render(<main><p role="status">Connexion à FlowTrack…</p></main>)
auth.init({onLoad:'login-required',pkceMethod:'S256',checkLoginIframe:false}).then(ok=>{
  if (!ok) throw new Error('Connexion requise.')
  root.render(<Workspace/>)
}).catch(()=>root.render(<main><h1>Connexion indisponible</h1><p>Vérifiez que Keycloak est démarré.</p><button onClick={()=>location.assign(location.origin)}>Réessayer</button></main>))
