import {useCallback,useEffect,useRef,useState} from 'react'
import {api} from './api'

type Item={id:number;issueKey:string;actor:string;kind:string;occurredAt:string;read:boolean}
type Page={items:Item[];unread:number;nextCursor:number|null}

const messages:Record<string,string>={
  ISSUE_ASSIGNED:'vous a assigné ce ticket.',
  COMMENT_MENTIONED:'vous a mentionné dans un commentaire.',
  ISSUE_IN_REVIEW:'a déplacé ce ticket dans « En revue ».',
  ISSUE_COMPLETED:'a terminé ce ticket.',
}
const REFRESH_INTERVAL_MS = 10_000
type Request = {controller: AbortController; background: boolean}

export function Inbox(){
  const [open,setOpen]=useState(false)
  const [page,setPage]=useState<Page|null>(null)
  const [busy,setBusy]=useState(false)
  const [error,setError]=useState('')
  const [browsingOlder,setBrowsingOlder]=useState(false)
  const currentRequest=useRef<Request|null>(null)

  const run=useCallback(async (
    task:(signal:AbortSignal)=>Promise<void>, failure:string, background=false
  )=>{
    const pending=currentRequest.current
    if (pending) {
      if (background || !pending.background) return
      pending.controller.abort()
    }

    const controller=new AbortController()
    currentRequest.current={controller,background}
    if (!background) {
      setBusy(true)
      setError('')
    }
    try {
      await task(controller.signal)
    } catch {
      if (!background && !controller.signal.aborted) setError(failure)
    } finally {
      if (currentRequest.current?.controller===controller) {
        currentRequest.current=null
        if (!background) setBusy(false)
      }
    }
  },[])

  const refresh=useCallback((background=false)=>run(async signal=>{
    const latest=await api<Page>('/notifications',{signal})
    if (!signal.aborted) {
      setPage(latest)
      setBrowsingOlder(false)
    }
  },'Chargement impossible.',background),[run])

  useEffect(()=>()=> {
    currentRequest.current?.controller.abort()
    currentRequest.current=null
  },[])

  useEffect(()=>{void refresh()},[open,refresh])

  useEffect(()=>{
    if (open && browsingOlder) return
    const refreshIfVisible=()=>{
      if (!document.hidden) void refresh(true)
    }
    const timer=window.setInterval(refreshIfVisible,REFRESH_INTERVAL_MS)
    document.addEventListener('visibilitychange',refreshIfVisible)
    return ()=>{
      window.clearInterval(timer)
      document.removeEventListener('visibilitychange',refreshIfVisible)
    }
  },[open,browsingOlder,refresh])

  async function read(item:Item){
    await run(async signal=>{
      await api<void>('/notifications/'+item.id+'/read',{method:'PATCH',signal})
      if (!signal.aborted) {
        setPage(p=>p && {...p,unread:Math.max(0,p.unread-1),items:p.items.map(n=>n.id===item.id?{...n,read:true}:n)})
      }
    },'La lecture n’a pas été enregistrée.')
  }

  async function more(){
    const cursor=page?.nextCursor
    if (!cursor) return
    await run(async signal=>{
      const next=await api<Page>('/notifications?before='+cursor,{signal})
      if (!signal.aborted) {
        setPage(p=>p && {...next,items:[...p.items,...next.items]})
        setBrowsingOlder(true)
      }
    },'Chargement impossible.')
  }
  return <div className="inbox"><button aria-expanded={open} onClick={()=>setOpen(!open)}>Notifications{page?.unread?' ('+page.unread+')':''}</button>
    {open && <div className="inbox-panel"><h2>Notifications</h2>
      <button onClick={()=>void refresh()} disabled={busy}>Actualiser les notifications</button>
      {error && <p role="alert">{error}</p>}
      {busy && <p role="status">Chargement…</p>}
      {!busy && !error && page?.items.length===0 && <p>Aucune notification.</p>}
      {page?.items.map(item=><article key={item.id}>
        <strong>{item.issueKey}</strong><p>{item.actor} {messages[item.kind] ?? 'a mis à jour ce ticket.'}</p>
        <small>{new Date(item.occurredAt).toLocaleString('fr-FR')}</small>
        {item.read ? <p>Lue</p> : <button disabled={busy} onClick={()=>read(item)}>Marquer comme lue</button>}
      </article>)}
      {page?.nextCursor && <button disabled={busy} onClick={more}>Précédentes</button>}
    </div>}
  </div>
}
