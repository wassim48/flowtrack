import {test,expect,type Page,type Response} from '@playwright/test'
import {randomBytes} from 'node:crypto'

async function login(page:Page, username:string) {
  await page.goto('/')
  await page.locator('#username').fill(username)
  await page.locator('#password').fill(process.env.FLOWTRACK_E2E_PASSWORD!)
  await page.locator('#kc-login').click()
  await expect(page.getByRole('button',{name:'Déconnexion'})).toBeVisible()
  await expect(page.locator('.session-account')).toHaveText('Compte connecté : '+username)
  await expect(page.getByRole('button',{name:'Créer le projet'})).toBeVisible()
}

test('Alice assigne un ticket à Bob, qui le déplace en cours',async ({browser,page:alice,baseURL})=>{
  if (process.env.FLOWTRACK_E2E_BASE_URL) {
    const response = await alice.request.get('/')
    expect(response.headers()['content-security-policy']).toContain("frame-ancestors 'none'")
    expect(response.headers()['x-content-type-options']).toBe('nosniff')
  }
  const session=await browser.newContext({baseURL})
  try {
    const bob=await session.newPage()
    await login(bob,'bob')
    await login(alice,'alice')
    await alice.getByLabel('Nom du projet').fill('Collaboration')
    await alice.getByLabel('Clé du projet').fill('TEST')
    await alice.getByRole('button',{name:'Créer le projet'}).click()
    await alice.getByRole('button',{name:'+ Nouveau projet'}).click()
    await alice.getByLabel('Nom du projet').fill('Autre projet')
    await alice.getByLabel('Clé du projet').fill('OTHER')
    await alice.getByRole('button',{name:'Créer le projet'}).click()
    await expect(alice.getByRole('heading',{name:'Autre projet'})).toBeVisible()
    await alice.getByRole('combobox',{name:'Projet',exact:true}).selectOption({label:'Collaboration'})
    await alice.reload()
    await expect(alice.getByRole('heading',{name:'Collaboration'})).toBeVisible()
    await alice.locator('summary').filter({hasText:'Membres'}).click()
    await alice.getByLabel('Adresse e-mail').fill('bob@example.test')
    await alice.getByRole('button',{name:'Ajouter à TEST'}).click()
    await expect(alice.getByRole('listitem').filter({hasText:'bob'})).toBeVisible()
    await alice.locator('summary').filter({hasText:'Ajouter un ticket'}).click()
    await alice.getByLabel('Titre',{exact:true}).fill('Vérifier la connexion')
    await alice.locator('details').filter({has:alice.locator('summary').filter({hasText:'Ajouter un ticket'})}).getByLabel('Responsable').selectOption({label:'bob'})
    const firstForm=alice.locator('details').filter({has:alice.locator('summary').filter({hasText:'Ajouter un ticket'})})
    await firstForm.getByLabel('Étiquettes').fill('Backend, sécurité, backend')
    await firstForm.getByLabel('Échéance').fill('2026-11-26')
    await firstForm.getByLabel('Points d’effort').fill('3')
    const jaegerUrl = process.env.FLOWTRACK_E2E_JAEGER_URL
    const traceId = randomBytes(16).toString('hex')
    if (jaegerUrl) {
      await alice.route(/\/api\/projects\/\d+\/issues$/, async route => {
        if (route.request().method() !== 'POST') return route.continue()
        await route.continue({headers: {
          ...route.request().headers(),
          traceparent: '00-' + traceId + '-0123456789abcdef-01'
        }})
      }, {times:1})
    }
    await alice.getByRole('button',{name:'Créer le ticket'}).click()
    await expect(alice.locator('article')).toContainText('bob')
    const mailpitUrl = process.env.FLOWTRACK_E2E_MAILPIT_URL
    if (mailpitUrl) {
      await expect.poll(async () => {
        const response = await alice.request.get(mailpitUrl + '/api/v1/messages')
        if (!response.ok()) return []
        const {messages} = await response.json() as {
          messages: {Subject: string; To: {Address: string}[]}[]
        }
        return messages.filter(message => message.Subject === 'FlowTrack : ticket TEST-1 assigné')
          .flatMap(message => message.To.map(recipient => recipient.Address))
      }, {timeout: 20000}).toEqual(['bob@example.test'])
    }
    if (jaegerUrl) {
      await expect.poll(async () => {
        const response = await alice.request.get(jaegerUrl + '/api/v3/traces/' + traceId)
        if (!response.ok()) return false
        const {result} = await response.json() as {result?: {resourceSpans: {scopeSpans: {spans: {
          spanId: string
          parentSpanId?: string
          kind: number
        }[]}[]}[]}}
        const spans = (result?.resourceSpans ?? []).flatMap(resource => resource.scopeSpans.flatMap(scope => scope.spans))
        const byId = new Map(spans.map(span => [span.spanId, span]))
        // Jaeger emits the numeric OTLP span kinds: server=2, producer=4, consumer=5.
        return spans.some(consumer => {
          if (consumer.kind !== 5) return false
          const producer = byId.get(consumer.parentSpanId ?? '')
          if (producer?.kind !== 4) return false
          for (let ancestor = byId.get(producer.parentSpanId ?? ''); ancestor;
            ancestor = byId.get(ancestor.parentSpanId ?? '')) {
            if (ancestor.kind === 2) return true
          }
          return false
        })
      }, {timeout:30000}).toBe(true)
    }
    await alice.getByRole('button',{name:'Vérifier la connexion'}).click()
    await expect(alice.getByRole('dialog').getByLabel('Échéance')).toHaveValue('2026-11-26')
    await expect(alice.getByRole('dialog').getByLabel('Points d’effort')).toHaveValue('3')
    await expect(alice.getByRole('dialog').getByLabel('Étiquettes')).toHaveValue('backend, sécurité')
    await alice.getByRole('dialog').getByLabel('Étiquettes').fill('backend, api')
    await alice.getByRole('dialog').getByLabel('Points d’effort').fill('5')
    await alice.getByRole('button',{name:'Enregistrer',exact:true}).click()
    await alice.getByRole('button',{name:'Vérifier la connexion'}).click()
    await expect(alice.getByRole('dialog').getByLabel('Points d’effort')).toHaveValue('5')
    await alice.getByLabel('Message',{exact:true}).fill('@bob Peux-tu vérifier la connexion ?')
    await alice.getByRole('button',{name:'Publier',exact:true}).click()
    await expect(alice.getByText('@bob Peux-tu vérifier la connexion ?', {exact:true})).toBeVisible()
    await alice.getByRole('button',{name:'Fermer',exact:true}).click()
    await bob.reload()
    await expect(bob.locator('.session-account')).toContainText('bob')
    await expect(bob.locator('article')).toContainText('bob')
    await expect(bob.getByRole('combobox',{name:'Projet',exact:true}).locator('option')).toHaveText(['Collaboration'])
    await bob.getByRole('button',{name:'Historique de TEST-1'}).click()
    const history=bob.getByRole('dialog',{name:'Historique de TEST-1'})
    await expect(async ()=>{
      await history.getByRole('button',{name:'Actualiser l’historique'}).click()
      await expect(history.getByText('a assigné le ticket à bob',{exact:false})).toBeVisible({timeout:1500})
    }).toPass({timeout:20000})
    await history.getByRole('button',{name:'Fermer'}).click()
    await bob.getByRole('button',{name:'Vérifier la connexion'}).click()
    await expect(bob.getByText('@bob Peux-tu vérifier la connexion ?', {exact:true})).toBeVisible()
    const bobEditor = bob.getByRole('dialog', {name: 'TEST-1'})
    await alice.getByRole('button', {name: 'Vérifier la connexion', exact: true}).click()
    const aliceEditor = alice.getByRole('dialog', {name: 'TEST-1'})

    await aliceEditor.getByLabel('Description').fill('Brouillon Alice')
    await aliceEditor.getByLabel('Points d’effort').fill('7')
    await bobEditor.getByLabel('Description').fill('Version enregistrée par Bob')
    await bobEditor.getByLabel('Priorité').selectOption('HIGH')
    await bobEditor.getByRole('button', {name: 'Enregistrer', exact: true}).click()
    await expect(bobEditor).toBeHidden()

    const issuePatch = (response: Response) =>
      response.request().method() === 'PATCH' && /\/api\/projects\/\d+\/issues\/1$/.test(response.url())
    const staleUpdate = alice.waitForResponse(issuePatch)
    const saveDraft = aliceEditor.getByRole('button', {name: 'Enregistrer', exact: true})
    await saveDraft.click()
    expect((await staleUpdate).status()).toBe(409)

    const conflict = aliceEditor.getByRole('group', {name: 'Description'})
    await expect(conflict.getByText('Version enregistrée par Bob', {exact: true})).toBeVisible()
    await expect(conflict.getByText('Brouillon Alice', {exact: true})).toBeVisible()
    await expect(saveDraft).toBeDisabled()
    await conflict.getByRole('button', {name: 'Garder mon brouillon'}).click()
    await expect(aliceEditor.getByLabel('Description')).toHaveValue('Brouillon Alice')
    await expect(aliceEditor.getByLabel('Points d’effort')).toHaveValue('7')
    await expect(aliceEditor.getByLabel('Priorité')).toHaveValue('HIGH')

    const mergedUpdate = alice.waitForResponse(issuePatch)
    await saveDraft.click()
    const savedTicket = await mergedUpdate
    expect(savedTicket.status()).toBe(200)
    expect(await savedTicket.json()).toMatchObject({description: 'Brouillon Alice', storyPoints: 7, priority: 'HIGH'})
    await expect(aliceEditor).toBeHidden()

    const moving=bob.locator('[data-status="TODO"] article').filter({hasText:'TEST-1'})
    await expect(moving).toContainText('7 points')
    await moving.dragTo(bob.locator('[data-status="DONE"]'))
    await expect(bob.locator('[data-status="TODO"] article')).toContainText('TEST-1')
    await expect(bob.locator('[data-status="DONE"] article')).toHaveCount(0)
    await moving.dragTo(bob.locator('[data-status="IN_PROGRESS"]'))
    await expect(bob.locator('[data-status="IN_PROGRESS"] article')).toContainText('TEST-1')
    // Alice leaves the board open while Bob moves the ticket.
    await expect(alice.locator('[data-status="IN_PROGRESS"] article')).toContainText('TEST-1')
    // Add a second ticket to prove filters exclude rather than simply display everything.
    await alice.locator('summary').filter({hasText:'Ajouter un ticket'}).click()
    const form=alice.locator('details').filter({has:alice.locator('summary').filter({hasText:'Ajouter un ticket'})})
    await form.getByLabel('Titre',{exact:true}).fill('Anomalie critique')
    await form.getByLabel('Priorité').selectOption('CRITICAL')
    await form.getByLabel('Points d’effort').fill('8')
    await form.getByRole('button',{name:'Créer le ticket'}).click()
    await expect(alice.locator('.board article')).toHaveCount(2)
    const aliceFilters=alice.getByRole('search',{name:'Filtres du tableau'})
    const bobFilters=bob.getByRole('search',{name:'Filtres du tableau'})
    await aliceFilters.getByLabel('Responsable').selectOption('me')
    await expect(alice.locator('.board article')).toHaveCount(0)
    await bobFilters.getByLabel('Responsable').selectOption('me')
    await expect(bob.locator('.board article')).toHaveCount(1)
    await expect(bob.locator('.board article')).toContainText('TEST-1')
    const aliceInbox = alice.getByRole('button', {name: /^Notifications/})
    await aliceInbox.click()
    await expect(alice.getByText('Aucune notification.', {exact: true})).toBeVisible()
    await bob.locator('[data-status="IN_PROGRESS"] article').dragTo(bob.locator('[data-status="REVIEW"]'))
    await expect(alice.getByText('bob a déplacé ce ticket dans « En revue ».', {exact: true}))
      .toBeVisible({timeout: 25000})
    await expect(aliceInbox).toHaveText('Notifications (1)')
    await alice.getByRole('button', {name: 'Marquer comme lue'}).click()
    await expect(aliceInbox).toHaveText('Notifications')
    await aliceInbox.click()
    await expect(bob.locator('[data-status="REVIEW"] article')).toContainText('TEST-1')
    await expect(alice.locator('.board article')).toHaveCount(0)
    await aliceFilters.getByRole('button',{name:'Effacer les filtres'}).click()
    await expect(alice.locator('[data-status="REVIEW"] article')).toContainText('TEST-1')
    await aliceFilters.getByLabel('Rechercher un ticket').fill('test-2')
    await aliceFilters.getByLabel('Priorité').selectOption('CRITICAL')
    await aliceFilters.getByLabel('Statut').selectOption('TODO')
    await expect(alice.locator('.board article')).toHaveCount(1)
    await expect(alice.locator('.board article')).toContainText('Anomalie critique')
    await aliceFilters.getByLabel('Statut').selectOption('DONE')
    await expect(alice.locator('.board article')).toHaveCount(0)
    await expect(alice.getByText('Aucun ticket ne correspond aux filtres.',{exact:false})).toBeVisible()
    await aliceFilters.getByRole('button',{name:'Effacer les filtres'}).click()
    await aliceFilters.getByLabel('Rechercher un ticket').fill('anomalie CRITIQUE')
    await expect(alice.locator('.board article')).toHaveCount(1)
    await aliceFilters.getByRole('button',{name:'Effacer les filtres'}).click()
    await aliceFilters.getByLabel('Responsable').selectOption('none')
    await expect(alice.locator('.board article')).toHaveCount(1)
    await expect(alice.locator('.board article')).toContainText('TEST-2')
    await aliceFilters.getByRole('button',{name:'Effacer les filtres'}).click()
    await expect(alice.locator('.board article')).toHaveCount(2)
    await aliceFilters.getByLabel('Étiquette',{exact:false}).selectOption('api')
    await expect(alice.locator('.board article')).toHaveCount(1)
    await expect(alice.locator('.board article')).toContainText('TEST-1')
    await aliceFilters.getByRole('button',{name:'Effacer les filtres'}).click()
    await alice.getByRole('button',{name:'Sprints',exact:true}).click()
    const panel=alice.locator('.sprint-panel')
    await panel.locator('summary').filter({hasText:'Créer un sprint'}).click()
    await panel.getByLabel('Nom du sprint').fill('Sprint connexion')
    await panel.getByLabel('Objectif').fill('Valider le parcours de connexion')
    await panel.getByLabel('Début prévu').fill('2026-11-12')
    await panel.getByLabel('Fin prévue').fill('2026-11-26')
    await panel.getByRole('button',{name:'Créer le sprint',exact:true}).click()
    await expect(panel.getByRole('heading',{name:'Sprint connexion · Planifié'})).toBeVisible()
    await panel.getByLabel('Ticket du backlog').selectOption({label:'TEST-2 · Anomalie critique'})
    await panel.getByRole('button',{name:'Ajouter au sprint'}).click()
    await expect(panel.locator('.sprint-items')).toContainText('TEST-2')
    await expect(panel.getByText('0 / 8 points terminés',{exact:false})).toBeVisible()
    await panel.getByRole('button',{name:'Démarrer le sprint'}).click()
    await expect(panel.getByRole('heading',{name:'Sprint connexion · Actif'})).toBeVisible()
    await bob.getByRole('button',{name:'Sprints',exact:true}).click()
    await expect(bob.locator('.sprint-panel .sprint-items')).toContainText('TEST-2')
    await expect(bob.getByRole('button',{name:'Clôturer le sprint'})).toHaveCount(0)
    alice.once('dialog',dialog=>dialog.accept())
    await panel.getByRole('button',{name:'Clôturer le sprint'}).click()
    await expect(panel.getByRole('heading',{name:'Sprint connexion · Terminé'})).toBeVisible()
    await expect(panel.locator('.sprint-items')).toContainText('TEST-2')
    await expect(panel.getByText('0 / 8 points terminés',{exact:false})).toBeVisible()
    await alice.getByRole('button',{name:'Tableau',exact:true}).click()
    await expect(alice.locator('.board article')).toHaveCount(2)

    const bobInbox = bob.getByRole('button', {name: /^Notifications/})
    await expect(bobInbox).toHaveText('Notifications (2)', {timeout: 25000})
    await expect(bobInbox).toHaveAttribute('aria-expanded', 'false')
    await alice.getByRole('button', {name: /Passer en « Terminé »/}).click()
    await expect(alice.locator('[data-status="DONE"] article')).toContainText('TEST-1')
    await expect(bobInbox).toHaveText('Notifications (3)', {timeout: 25000})
    await bobInbox.click()
    await expect(bob.getByText('alice a terminé ce ticket.', {exact: true})).toBeVisible()
    await bobInbox.click()

    await alice.getByRole('button', {name: 'Rapports', exact: true}).click()
    const reports = alice.getByRole('region', {name: 'Rapports'})
    await expect(reports.getByText('Tickets du projet', {exact: true}).locator('..').locator('dd')).toHaveText('2')
    await expect(reports.getByText('Tickets terminés', {exact: true}).locator('..').locator('dd')).toHaveText('1')
    const closedSprint = reports.getByRole('row').filter({hasText: 'Sprint connexion'})
    await expect(closedSprint.getByRole('cell', {name: '0 / 1', exact: true})).toBeVisible()
    await expect(closedSprint.getByRole('progressbar')).toHaveAttribute('value', '0')
    await expect(async () => {
      await reports.getByRole('button', {name: 'Actualiser les rapports'}).click()
      await expect(reports.getByText('Mesuré de « En cours » à « Terminé » sur 1 ticket.', {exact: true}))
        .toBeVisible({timeout: 1500})
    }).toPass({timeout: 20000})
    await alice.getByRole('button', {name: 'Tableau', exact: true}).click()

    await alice.getByRole('combobox', {name: 'Projet', exact: true}).selectOption({label: 'Autre projet'})
    await expect(alice.getByRole('heading', {name: 'Autre projet'})).toBeVisible()
    await aliceInbox.click()
    await alice.getByRole('button', {name: 'Ouvrir TEST-1', exact: true}).click()
    await expect(alice.getByRole('heading', {name: 'Collaboration'})).toBeVisible()
    const linkedTicket = alice.getByRole('dialog', {name: 'TEST-1'})
    await expect(linkedTicket.getByLabel('Titre')).toHaveValue('Vérifier la connexion')
    await linkedTicket.getByRole('button', {name: 'Fermer', exact: true}).click()

    const viewerSession=await browser.newContext({baseURL})
    try {
      const carol=await viewerSession.newPage()
      await login(carol,'carol')
      const team=alice.locator('details').filter({has:alice.locator('summary').filter({hasText:'Membres'})})
      if(await team.getAttribute('open')===null)await team.locator('summary').click()
      await team.getByLabel('Adresse e-mail').fill('carol@example.test')
      await team.getByRole('combobox',{name:'Rôle du nouveau membre',exact:true}).selectOption('VIEWER')
      await team.getByRole('button',{name:'Ajouter à TEST'}).click()
      await expect(team.getByRole('listitem').filter({hasText:'carol'})).toBeVisible()
      await carol.reload()
      await expect(carol.locator('.board article')).toHaveCount(2)
      await expect(carol.locator('.board article[draggable="true"]')).toHaveCount(0)
      await expect(carol.getByRole('button',{name:/Passer en/})).toHaveCount(0)
      await expect(carol.getByRole('button',{name:'Anomalie critique'})).toBeVisible()
      await bob.getByRole('button',{name:'Tableau',exact:true}).click()
      await bob.getByRole('search').getByRole('button',{name:'Effacer les filtres'}).click()
      await bob.getByRole('button',{name:'Vérifier la connexion',exact:true}).click()
      await expect(bob.getByRole('button',{name:'Enregistrer',exact:true})).toBeVisible()
      await team.getByRole('combobox',{name:'Rôle de bob',exact:true}).selectOption('VIEWER')
      await expect(bob.getByRole('button',{name:'Enregistrer',exact:true})).toHaveCount(0)
      await bob.getByRole('button',{name:'Fermer',exact:true}).click()
      await expect(bob.locator('.board article[draggable="true"]')).toHaveCount(0)
      await expect(bob.locator('.board article').filter({hasText:'TEST-1'})).toContainText('Non assigné')
      alice.once('dialog',dialog=>dialog.accept())
      await team.getByRole('button',{name:'Retirer bob',exact:true}).click()
      await expect(bob.locator('.board article')).toHaveCount(0)
      await expect(bob.getByText('Votre accès à ce projet a été retiré.',{exact:true})).toBeVisible()
      await expect(carol.locator('.board article')).toHaveCount(2)
      await expect(alice.locator('.board article')).toHaveCount(2)
    } finally {await viewerSession.close()}
  } finally {await session.close()}
})
