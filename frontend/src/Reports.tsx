import {useEffect, useState} from 'react'
import {api} from './api'

type ClosedSprint = {
  id: number
  name: string
  completedAt: string | null
  total: number
  completed: number
}

type ProjectReport = {
  issues: {total: number; completed: number; measured: number; averageCycleSeconds: number | null}
  recentSprints: ClosedSprint[]
}

const count = new Intl.NumberFormat('fr-FR')
const duration = new Intl.NumberFormat('fr-FR', {maximumFractionDigits: 1})
const ratio = new Intl.NumberFormat('fr-FR', {style: 'percent', maximumFractionDigits: 0})
const date = new Intl.DateTimeFormat('fr-FR', {dateStyle: 'medium'})

function cycleTime(seconds: number | null) {
  if (seconds === null) return '—'
  if (seconds < 60) return '< 1 min'
  if (seconds < 3600) return duration.format(seconds / 60) + ' min'
  if (seconds < 86400) return duration.format(seconds / 3600) + ' h'
  return duration.format(seconds / 86400) + ' j'
}

export function Reports({projectId, revision}: {projectId: number; revision: number}) {
  const [report, setReport] = useState<ProjectReport | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [refresh, setRefresh] = useState(0)

  useEffect(() => {
    const controller = new AbortController()
    setLoading(true)
    setError('')
    api<ProjectReport>('/projects/' + projectId + '/reports', {signal: controller.signal, cache: 'no-store'})
      .then(data => {
        if (!controller.signal.aborted) setReport(data)
      })
      .catch(error => {
        if (controller.signal.aborted) return
        setReport(null)
        setError(error instanceof Error ? error.message : 'Impossible de charger les rapports.')
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoading(false)
      })
    return () => controller.abort()
  }, [projectId, revision, refresh])

  return <div className="reports-panel" role="region" aria-labelledby="reports-heading" aria-busy={loading}>
    <header>
      <h2 id="reports-heading">Rapports</h2>
      <button disabled={loading} onClick={() => setRefresh(value => value + 1)}>Actualiser les rapports</button>
    </header>
    {loading && !report && <p role="status">Chargement des rapports…</p>}
    {error && <p className="notice" role="alert">{error}</p>}
    {report && <>
      <dl className="report-summary">
        <div><dt>Tickets du projet</dt><dd>{count.format(report.issues.total)}</dd></div>
        <div><dt>Tickets terminés</dt><dd>{count.format(report.issues.completed)}</dd></div>
        <div><dt>Temps de cycle moyen</dt><dd>{cycleTime(report.issues.averageCycleSeconds)}</dd></div>
      </dl>
      <p className="report-basis">
        {report.issues.measured === 0
          ? 'Aucun ticket terminé avec un historique de cycle complet.'
          : 'Mesuré de « En cours » à « Terminé » sur ' + count.format(report.issues.measured) +
            (report.issues.measured === 1 ? ' ticket.' : ' tickets.')}
      </p>
      <h3>Derniers sprints clôturés</h3>
      {report.recentSprints.length === 0 ? <p>Aucun sprint clôturé.</p> :
        <div className="report-table">
          <table>
            <thead><tr><th scope="col">Sprint</th><th scope="col">Clôturé le</th>
              <th scope="col">Tickets terminés</th><th scope="col">Taux de réalisation</th></tr></thead>
            <tbody>{report.recentSprints.map(sprint => <tr key={sprint.id}>
              <th scope="row">{sprint.name}</th>
              <td>{sprint.completedAt
                ? <time dateTime={sprint.completedAt}>{date.format(new Date(sprint.completedAt))}</time>
                : '—'}</td>
              <td>{count.format(sprint.completed)} / {count.format(sprint.total)}</td>
              <td>{sprint.total === 0 ? 'Aucun ticket' : <div className="report-ratio">
                <progress max={sprint.total} value={sprint.completed} aria-label={'Réalisation de ' + sprint.name}/>
                <span>{ratio.format(sprint.completed / sprint.total)}</span>
              </div>}</td>
            </tr>)}</tbody>
          </table>
        </div>}
    </>}
  </div>
}
