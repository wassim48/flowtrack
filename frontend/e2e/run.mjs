import {execFileSync, spawnSync} from 'node:child_process'
import {randomUUID} from 'node:crypto'
import {mkdtempSync, writeFileSync, rmSync, chmodSync} from 'node:fs'
import {tmpdir} from 'node:os'
import {join} from 'node:path'
import {setTimeout as delay} from 'node:timers/promises'

const origin = 'http://localhost:15173'
const secret = randomUUID()
const temp = mkdtempSync(join(tmpdir(), 'flowtrack-e2e-'))
// The non-root Keycloak container must be able to enumerate the bind mount on Linux.
if(process.platform!=='win32') chmodSync(temp,0o755)
const ids = []
const docker = (...args) => execFileSync('docker', args, {encoding:'utf8'}).trim()

async function waitFor(check, service) {
  for (let i=0; i<90; i++) {
    try { if (await check()) return } catch {}
    await delay(1000)
  }
  throw new Error(service + ' did not start')
}

try {
  const users = ['alice','bob','carol'].map(username=>({username, enabled:true, firstName:username,
    lastName:'Test', email:username+'@example.test', emailVerified:true,
    credentials:[{type:'password',value:secret,temporary:false}]}))
  const realmFile = join(temp,'flowtrack-realm.json')
  writeFileSync(realmFile,JSON.stringify({realm:'flowtrack',enabled:true,users,clients:[{
    clientId:'flowtrack-frontend',publicClient:true,standardFlowEnabled:true,directAccessGrantsEnabled:false,
    protocolMappers:[{
      name:'flowtrack-api-audience',protocol:'openid-connect',protocolMapper:'oidc-audience-mapper',
      config:{'included.custom.audience':'flowtrack-api','id.token.claim':'false','access.token.claim':'true'}
    }],
    redirectUris:[origin+'/*'],webOrigins:[origin],attributes:{'pkce.code.challenge.method':'S256'}
  }]}),{mode:0o644})
  const kafka=docker('create','-p','127.0.0.1:29092:29092',
    '-e','KAFKA_NODE_ID=1','-e','KAFKA_PROCESS_ROLES=broker,controller',
    '-e','KAFKA_LISTENERS=PLAINTEXT://:29092,CONTROLLER://:9093',
    '-e','KAFKA_ADVERTISED_LISTENERS=PLAINTEXT://localhost:29092',
    '-e','KAFKA_LISTENER_SECURITY_PROTOCOL_MAP=PLAINTEXT:PLAINTEXT,CONTROLLER:PLAINTEXT',
    '-e','KAFKA_CONTROLLER_LISTENER_NAMES=CONTROLLER','-e','KAFKA_CONTROLLER_QUORUM_VOTERS=1@localhost:9093',
    '-e','KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR=1','apache/kafka:4.3.2')
  ids.push(kafka)
  docker('start',kafka)
  const db=docker('create','-p','127.0.0.1:25432:5432','-e','POSTGRES_DB=flowtrack',
    '-e','POSTGRES_USER=flowtrack','-e','POSTGRES_PASSWORD='+secret,
    '--health-cmd','pg_isready -U flowtrack -d flowtrack','--health-interval','1s','--health-timeout','3s','--health-retries','30','postgres:16-alpine')
  ids.push(db)
  docker('start',db)
  const kc=docker('create','-p','127.0.0.1:18081:8080','--mount','type=bind,src='+temp+',dst=/opt/keycloak/data/import,readonly','quay.io/keycloak/keycloak:26.8.2','start-dev','--import-realm')
  ids.push(kc)

  docker('start',kc)
  await waitFor(()=>docker('inspect','--format','{{.State.Health.Status}}',db)==='healthy','PostgreSQL')
  console.log('Waiting for isolated Keycloak...')
  await waitFor(()=>docker('logs',kc).includes('Listening on: http://0.0.0.0:8080'),'Keycloak')
  const run=spawnSync(process.execPath,['node_modules/@playwright/test/cli.js','test','--config','e2e/playwright.config.ts'],{
    stdio:'inherit',env:{...process.env,FLOWTRACK_E2E_PASSWORD:secret}
  })
  if (run.error) throw run.error
  process.exitCode=run.status ?? 1
} finally {
  for(const id of ids.reverse()) { spawnSync('docker',['rm','-fv',id],{stdio:'ignore'}) }
  rmSync(temp,{recursive:true,force:true})
}
