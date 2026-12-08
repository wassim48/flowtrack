import {useEffect,useState} from 'react'
import {api,ApiError} from './api'
import {labels,type Status} from './board'
type Sprint={id:number;name:string;goal:string;state:'PLANNED'|'ACTIVE'|'COMPLETED';startDate:string;endDate:string;version:number}
type Item={issueNumber:number;issueKey:string;title:string;status:Status;version:number;storyPoints:number|null}
const states={PLANNED:'Planifié',ACTIVE:'Actif',COMPLETED:'Terminé'}
export function Sprints({projectId,admin,revision}:{projectId:number;admin:boolean;revision:number}){
  const base='/projects/'+projectId+'/sprints'
  const [sprints,setSprints]=useState<Sprint[]>([])
  const [selected,select]=useState(0)
  const [items,setItems]=useState<Item[]>([])
  const [backlog,setBacklog]=useState<Item[]>([])
  const [loading,setLoading]=useState(true)
  const [saving,setSaving]=useState(false)
  const [error,setError]=useState('')
  const [refresh,reload]=useState(0)
  const [destination,setDestination]=useState('BACKLOG')
  const failure=(e:unknown)=>e instanceof ApiError && e.status===409
    ? 'Conflit : actualisez les sprints. Un autre sprint peut déjà être actif ou le ticket déjà planifié.'
    : e instanceof Error?e.message:'Action impossible.'
  useEffect(()=>{
    const ctl=new AbortController()
    setLoading(true);setError('')
    Promise.all([api<Sprint[]>(base,{signal:ctl.signal}),api<Item[]>(base+'/backlog',{signal:ctl.signal}),
      selected?api<Item[]>(base+'/'+selected+'/issues',{signal:ctl.signal}):Promise.resolve([])])
      .then(([rows,available,contents])=>{
        if(ctl.signal.aborted)return
        setSprints(rows);setBacklog(available);setItems(contents)
        if(!selected && rows.length)select(rows[0].id)
      }).catch(e=>{if(!ctl.signal.aborted)setError(failure(e))})
      .finally(()=>{if(!ctl.signal.aborted)setLoading(false)})
    return ()=>ctl.abort()
  },[base,selected,revision,refresh])
  const sprint=sprints.find(s=>s.id===selected)
  async function change(path:string,body:unknown,method='POST'){
    if(saving)return false
    setSaving(true);setError('')
    try{
      const updated=await api<Sprint>(base+path,{method,body:method==='DELETE'?undefined:JSON.stringify(body)})
      select(updated.id);reload(n=>n+1);return true
    }catch(e){setError(failure(e));return false}finally{setSaving(false)}
  }
  return <div className="sprint-panel">
    <header><h2>Sprints</h2><button disabled={loading || saving} onClick={()=>reload(n=>n+1)}>Actualiser les sprints</button></header>
    {error && <p role="alert" className="notice">{error}</p>}
    {loading && <p role="status">Chargement des sprints…</p>}
    {admin && <details><summary>Créer un sprint</summary>
      <form className="create" onSubmit={async e=>{
        e.preventDefault()
        const form=e.currentTarget,data=new FormData(form)
        if(await change('',{name:String(data.get('name')).trim(),goal:data.get('goal'),
          startDate:data.get('start'),endDate:data.get('end')}))form.reset()
      }}>
        <label>Nom du sprint<input name="name" required maxLength={120}/></label>
        <label>Objectif<textarea name="goal" maxLength={2000} rows={2}/></label>
        <label>Début prévu<input name="start" type="date" required/></label>
        <label>Fin prévue<input name="end" type="date" required/></label>
        <button disabled={saving}>Créer le sprint</button>
      </form>
    </details>}
    {!loading && sprints.length===0 && <p>Aucun sprint pour ce projet.</p>}
    {!!sprints.length && <label>Sprint à consulter<select value={selected} onChange={e=>{select(Number(e.target.value));setDestination('BACKLOG')}}>
      {sprints.map(s=><option key={s.id} value={s.id}>{s.name} · {states[s.state]}</option>)}
    </select></label>}
    {sprint && <div>
      <h3>{sprint.name} · {states[sprint.state]}</h3><p>{sprint.goal}</p>
      <p>Du {sprint.startDate} au {sprint.endDate} · {items.filter(i=>i.status==='DONE').length} / {items.length} terminés</p>
      <p>{items.filter(i=>i.status==='DONE').reduce((n,i)=>n+(i.storyPoints ?? 0),0)} / {items.reduce((n,i)=>n+(i.storyPoints ?? 0),0)} points terminés · {items.filter(i=>i.storyPoints==null).length} tickets non estimés</p>
      {sprint.state==='COMPLETED' && <p>Bilan conservé à la clôture du sprint.</p>}
      <ul className="sprint-items">{items.map(i=><li key={i.issueKey}><strong>{i.issueKey}</strong> {i.title} · {labels[i.status]} · {i.storyPoints==null?'Non estimé':i.storyPoints+' points'}
        {admin && sprint.state!=='COMPLETED' && <button disabled={saving} onClick={()=>change('/'+sprint.id+'/issues/'+i.issueNumber+'?expectedVersion='+sprint.version+'&issueVersion='+i.version,null,'DELETE')}>Retirer {i.issueKey}</button>}
      </li>)}</ul>
      {admin && sprint.state!=='COMPLETED' && <form className="create" onSubmit={async e=>{
        e.preventDefault()
        const number=Number(new FormData(e.currentTarget).get('issue'))
        const issue=backlog.find(i=>i.issueNumber===number)
        if(issue)await change('/'+sprint.id+'/issues/'+number,{expectedVersion:sprint.version,issueVersion:issue.version},'PUT')
      }}>
        <label>Ticket du backlog<select name="issue" required defaultValue=""><option value="" disabled>Choisir un ticket</option>
          {backlog.map(i=><option key={i.issueNumber} value={i.issueNumber}>{i.issueKey} · {i.title}</option>)}
        </select></label><button disabled={saving || backlog.length===0}>Ajouter au sprint</button>
      </form>}
      {admin && sprint.state==='PLANNED' && <button disabled={saving} onClick={()=>change('/'+sprint.id+'/start',{expectedVersion:sprint.version})}>Démarrer le sprint</button>}
      {admin && sprint.state==='ACTIVE' && <form className="create" onSubmit={async e=>{
        e.preventDefault()
        if(!saving && window.confirm('Clôturer ce sprint et conserver son bilan ?'))await change('/'+sprint.id+'/complete',{
          expectedVersion:sprint.version,destination:destination==='BACKLOG'?'BACKLOG':'SPRINT',
          targetSprintId:destination==='BACKLOG'?null:Number(destination)})
      }}>
        <label>Destination des tickets inachevés<select value={destination} onChange={e=>setDestination(e.target.value)}>
          <option value="BACKLOG">Retour au backlog</option>
          {sprints.filter(s=>s.state==='PLANNED').map(s=><option key={s.id} value={s.id}>Transférer vers {s.name}</option>)}
        </select></label><button disabled={saving}>Clôturer le sprint</button>
      </form>}
    </div>}
  </div>
}
