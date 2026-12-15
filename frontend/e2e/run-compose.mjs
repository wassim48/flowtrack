import {spawnSync} from 'node:child_process'
import {randomUUID} from 'node:crypto'
import {fileURLToPath} from 'node:url'
import {resolve} from 'node:path'

const infrastructure = fileURLToPath(new URL('../../infrastructure/', import.meta.url))
const project = 'flowtrack-e2e-' + randomUUID().slice(0, 8)
const tracing = process.env.FLOWTRACK_E2E_TRACING === 'true'
const release = process.env.FLOWTRACK_RELEASE_DIR
if (release && tracing) throw new Error('Run tracing against the source-built demo')
const env = {...process.env, FLOWTRACK_PORT: '15173', FLOWTRACK_MAIL_PORT: '18026', FLOWTRACK_JAEGER_PORT: '16687'}
const composeArgs = ['compose', '-p', project, '-f', 'docker-compose.yml', '-f', 'compose.app.yml']
if (tracing) composeArgs.push('-f', 'compose.tracing.yml')
if (release) composeArgs.push('-f', 'compose.release.yml')

function compose(...args) {
  const result = spawnSync('docker', [...composeArgs, ...args], {cwd: release ? resolve(release) : infrastructure, env, stdio: 'inherit'})
  if (result.error) throw result.error
  return result.status ?? 1
}

try {
  const imageOptions = release ? ['--no-build', '--pull', 'never'] : ['--build']
  if (compose('up', ...imageOptions, '--wait', '--wait-timeout', '240') !== 0) {
    throw new Error('The packaged stack did not start')
  }
  const testArgs = ['node_modules/@playwright/test/cli.js', 'test', '--config', 'e2e/playwright.config.ts']
  if (release) testArgs.push('release.e2e.ts')
  const test = spawnSync(process.execPath, testArgs, {
    stdio: 'inherit',
    env: {...env, FLOWTRACK_E2E_BASE_URL: 'http://localhost:15173', FLOWTRACK_E2E_PASSWORD: 'flowtrack-demo', FLOWTRACK_E2E_MAILPIT_URL: 'http://127.0.0.1:18026',
      ...(tracing ? {FLOWTRACK_E2E_JAEGER_URL: 'http://127.0.0.1:16687'} : {})}
  })
  if (test.error) throw test.error
  process.exitCode = test.status ?? 1
} catch (error) {
  compose('ps', '-a')
  compose('logs', '--tail', '30')
  throw error
} finally {
  if (compose('down', '--volumes') !== 0) {
    process.exitCode = 1
  }
}
