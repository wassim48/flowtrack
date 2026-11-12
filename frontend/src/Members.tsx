import {useState} from 'react'
import {api,ApiError} from './api'

type Member={id:number;name:string;role:string;currentUser:boolean}
const roles:Record<string,string>={MEMBER:'Membre',VIEWER:'Lecture seule',PROJECT_ADMIN:'Administrateur'}
export function Members({projectId,projectKey,members,changed}:{projectId:number;projectKey:string;members:Member[];changed:()=>void}){
  const [busy,setBusy]=useState(false)
  const [error,setError]=useState('')
  const admin=members.some(m=>m.currentUser && m.role==='PROJECT_ADMIN')
  async function mutate(path:string,method:string,body?:unknown){
    if(busy)return false
    setBusy(true);setError('')
    try{
      await api('/projects/'+projectId+'/members'+path,{method,body:body===undefined?undefined:JSON.stringify(body)})
      changed();return true
    }catch(e){
      setError(e instanceof ApiError && e.status===409
        ? 'Conflit : conservez au moins un administrateur et actualisez les membres avant de réessayer.'
        : e instanceof ApiError && e.status===404
        ? 'Compte introuvable. Cette personne doit d’abord se connecter à FlowTrack.'
        : e instanceof Error?e.message:'Action impossible.')
      return false
    }finally{setBusy(false)}
  }
  return <details><summary>Membres ({members.length})</summary>
    {error && <p className="notice" role="alert">{error}</p>}
    <ul className="project-members">{members.map(member=><li key={member.id}>
      <span>{member.name} · {roles[member.role]}{member.currentUser?' · Vous':''}</span>
      {admin && <div>
        <label>Rôle de {member.name}<select aria-label={'Rôle de '+member.name} value={member.role} disabled={busy}
          onChange={async e=>{
            const role=e.target.value
            if(member.currentUser && !window.confirm('Modifier votre propre rôle dans '+projectKey+' ?'))return
            await mutate('/'+member.id,'PATCH',{role,expectedRole:member.role})
          }}>{Object.entries(roles).map(([role,label])=><option key={role} value={role}>{label}</option>)}</select></label>
        <button disabled={busy} onClick={()=>{if(window.confirm('Retirer '+member.name+' de '+projectKey+' ? Les tickets qui lui sont assignés seront désassignés.'))
          void mutate('/'+member.id+'?expectedRole='+member.role,'DELETE')}}>Retirer {member.name}</button>
      </div>}
    </li>)}</ul>
    {admin && <form className="create" onSubmit={async e=>{
      e.preventDefault()
      const form=e.currentTarget,data=new FormData(form)
      if(await mutate('','POST',{email:String(data.get('email')).trim(),role:data.get('role')}))form.reset()
    }}>
      <label>Adresse e-mail<input type="email" name="email" required/></label>
      <label>Rôle<select name="role" aria-label="Rôle du nouveau membre">{Object.entries(roles).map(([role,label])=><option key={role} value={role}>{label}</option>)}</select></label>
      <small>Le passage en lecture seule retire également les assignations de cette personne.</small>
      <button disabled={busy}>Ajouter à {projectKey}</button>
    </form>}
  </details>
}
