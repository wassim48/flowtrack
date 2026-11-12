import {describe,it,expect} from 'vitest'
import {matchesFilters,emptyFilters} from './BoardFilters'
import type {Ticket} from './board'

const ticket:Ticket={issueNumber:6,issueKey:'POL1-6',title:'Vérifier la connexion',assigneeId:12,
  priority:'CRITICAL',status:'TODO',issueType:'BUG',version:2}

describe('recherche du Kanban',()=>{
  it('filtre par étiquette et conserve les autres critères',()=>{
    const labeled={...ticket,labels:['backend','sécurité']}
    expect(matchesFilters(labeled,{...emptyFilters,label:'backend',priority:'CRITICAL'})).toBe(true)
    expect(matchesFilters(labeled,{...emptyFilters,label:'backend',priority:'LOW'})).toBe(false)
    expect(matchesFilters(labeled,{...emptyFilters,label:'frontend'})).toBe(false)
    expect(matchesFilters(ticket,{...emptyFilters,label:'backend'})).toBe(false)
  })
  it('recherche sans casse ni accents et accepte plusieurs mots ou une clé',()=>{
    for(const query of ['  VERIFIER  connexion ','pol1-6','POL1-6 vérifier'])
      expect(matchesFilters(ticket,{...emptyFilters,query})).toBe(true)
    expect(matchesFilters(ticket,{...emptyFilters,query:'connexion absente'})).toBe(false)
  })
  it('croise priorité, statut et responsable',()=>{
    const filters={...emptyFilters,priority:'CRITICAL',status:'TODO' as const,assignee:'12'}
    expect(matchesFilters(ticket,filters)).toBe(true)
    expect(matchesFilters(ticket,{...filters,status:'DONE'})).toBe(false)
    expect(matchesFilters(ticket,{...filters,priority:'LOW'})).toBe(false)
    expect(matchesFilters(ticket,{...filters,assignee:'99'})).toBe(false)
  })
  it('Mes tickets dépend du compte connecté et exclut les tickets non assignés',()=>{
    const filters={...emptyFilters,assignee:'me'}
    expect(matchesFilters(ticket,filters,12)).toBe(true)
    expect(matchesFilters(ticket,filters,13)).toBe(false)
    expect(matchesFilters(ticket,filters)).toBe(false)
    expect(matchesFilters({...ticket,assigneeId:null},filters,12)).toBe(false)
    expect(matchesFilters({...ticket,assigneeId:null},{...filters,assignee:'none'})).toBe(true)
    expect(matchesFilters(ticket,{...filters,assignee:'none'})).toBe(false)
  })
})
