import {expect, test, type Page} from '@playwright/test'

test.skip(!process.env.FLOWTRACK_RELEASE_DIR, 'Requires the extracted release bundle')

async function login(page: Page, username: string) {
  await page.goto('/')
  await page.locator('#username').fill(username)
  await page.locator('#password').fill(process.env.FLOWTRACK_E2E_PASSWORD!)
  await page.locator('#kc-login').click()
  await expect(page.getByRole('heading', {name: 'Portail partenaires'})).toBeVisible()
  await expect(page.locator('.session-account')).toHaveText('Compte connecté : ' + username)
  await expect(page.locator('.board article')).toHaveCount(4)
}

test('the release opens a seeded project and delivers a live assignment', async ({page: alice, browser, baseURL}) => {
  const session = await browser.newContext({baseURL})
  try {
    const bob = await session.newPage()
    await login(alice, 'alice')
    await login(bob, 'bob')
    await alice.getByRole('button', {name: 'Vérifier les notifications', exact: true}).click()
    const editor = alice.getByRole('dialog', {name: 'DEMO-1'})
    await editor.getByLabel('Responsable').selectOption({label: 'bob'})
    await editor.getByRole('button', {name: 'Enregistrer', exact: true}).click()
    await expect(editor).toBeHidden()

    await expect(bob.getByRole('button', {name: 'Notifications (1)', exact: true})).toBeVisible({timeout: 25000})
    await bob.getByRole('button', {name: 'Notifications (1)', exact: true}).click()
    await bob.getByRole('button', {name: 'Ouvrir DEMO-1', exact: true}).click()
    const assigned = bob.getByRole('dialog', {name: 'DEMO-1'})
    await expect(assigned.getByLabel('Responsable').locator('option:checked')).toHaveText('bob')
    await assigned.getByRole('button', {name: 'Fermer', exact: true}).click()
    await bob.locator('.board article').filter({hasText: 'DEMO-1'}).getByRole('button', {name: /Passer en « En cours »/}).click()
    await expect(alice.locator('[data-status="IN_PROGRESS"] article').filter({hasText: 'DEMO-1'})).toBeVisible()
  } finally {
    await session.close()
  }
})
