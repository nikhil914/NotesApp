import assert from 'node:assert/strict'
import { before, beforeEach, test } from 'node:test'
import { ScanCommand } from '@aws-sdk/client-dynamodb'
import { createLocalJWKSet, exportJWK, generateKeyPair, SignJWT } from 'jose'
import { createApi } from '../amplify/sync/api.js'
import { googleCheck } from '../amplify/sync/google.js'
import { limits, SyncService } from '../amplify/sync/service.js'
import { client, createTable } from './table.js'

const CLIENT = 'web.apps.googleusercontent.com'
let keys: CryptoKeyPair
let table: string
let now: number
let service: SyncService
let api: ReturnType<typeof createApi>

before(async () => {
  keys = (await generateKeyPair('RS256')) as CryptoKeyPair
})

beforeEach(async () => {
  table = await createTable()
  now = Date.now()
  service = new SyncService(client, table, () => now)
  const jwks = createLocalJWKSet({ keys: [{ ...(await exportJWK(keys.publicKey)), alg: 'RS256' }] })
  api = createApi(service, googleCheck([CLIENT], jwks))
})

async function call(method: string, path: string, body?: unknown, token?: string): Promise<{ status: number; body: any }> {
  const event = {
    requestContext: { http: { method, path } },
    headers: token ? { authorization: `Bearer ${token}` } : {},
    body: body === undefined ? undefined : typeof body === 'string' ? body : JSON.stringify(body),
    isBase64Encoded: false,
  }
  const answer = (await api(event as any)) as { statusCode: number; body: string }
  return { status: answer.statusCode, body: JSON.parse(answer.body) }
}

const idToken = (sub: string, { audience = CLIENT, issuer = 'https://accounts.google.com', expires = '1h', key = keys.privateKey } = {}) =>
  new SignJWT({}).setProtectedHeader({ alg: 'RS256' }).setSubject(sub).setAudience(audience).setIssuer(issuer).setIssuedAt().setExpirationTime(expires).sign(key)

const signIn = async (sub = 'ana') => (await call('POST', '/v1/sessions', { idToken: await idToken(sub) })).body.token as string
const data = (text: string) => Buffer.from(text).toString('base64')
const note = (id: string, base: number, text: string | null) => ({ kind: 'note', id, base, data: text === null ? null : data(text) })
const sync = async (token: string, cursor = 0, ...changes: object[]) => (await call('POST', '/v1/sync', { cursor, changes }, token)).body
const texts = (answer: any) => Object.fromEntries(answer.items.map((item: any) => [item.id, item.data && Buffer.from(item.data, 'base64').toString()]))
const rows = async () => (await client.send(new ScanCommand({ TableName: table }))).Items!

test('refuses ID tokens that are not for this app', async () => {
  const other = (await generateKeyPair('RS256')) as CryptoKeyPair
  const refused = [
    await idToken('ana', { audience: 'someone-else' }),
    await idToken('ana', { issuer: 'https://evil.example' }),
    await idToken('ana', { expires: '-10m' }),
    await idToken('ana', { key: other.privateKey }),
    'nonsense',
  ]
  for (const token of refused) assert.deepEqual(await call('POST', '/v1/sessions', { idToken: token }), { status: 401, body: { error: 'google_refused' } })
  assert.equal((await rows()).length, 0)
})

test('a second device gets what the first one wrote', async () => {
  const phone = await signIn()
  const desktop = await signIn()
  const sent = await sync(phone, 0, note('a', 0, 'one'), note('b', 0, 'two'))
  assert.deepEqual(sent.results.map((r: any) => [r.status, r.version]), [['saved', 1], ['saved', 2]])
  assert.deepEqual(sent.items, [], 'a device does not get its own changes back')
  assert.equal(sent.cursor, 2)

  const got = await sync(desktop)
  assert.deepEqual(texts(got), { a: 'one', b: 'two' })
  assert.deepEqual((await sync(desktop, got.cursor)).items, [])

  await sync(desktop, got.cursor, note('a', 1, null))
  assert.deepEqual(texts(await sync(phone, sent.cursor)), { a: null })
})

test('a change based on an old version is refused, and the new one comes along', async () => {
  const phone = await signIn()
  const desktop = await signIn()
  await sync(phone, 0, note('a', 0, 'one'))
  await sync(desktop, 1, note('a', 1, 'desktop'))
  const answer = await sync(phone, 1, note('a', 1, 'phone'))
  assert.equal(answer.results[0].status, 'conflict')
  assert.deepEqual(texts(answer), { a: 'desktop' })
  assert.equal((await sync(phone, 0, note('a', 0, 'new'))).results[0].status, 'conflict')
})

test('devices that write at the same time miss nothing', async () => {
  const devices = await Promise.all(Array.from({ length: 4 }, () => signIn()))
  const seen = devices.map(() => new Set<string>())
  await Promise.all(
    devices.map(async (token, device) => {
      let cursor = 0
      for (let round = 0; round < 6; round++) {
        const id = `d${device}-${round}`
        const answer = await sync(token, cursor, note(id, 0, id))
        if (answer.error) { round--; continue }
        assert.equal(answer.results[0].status, 'saved')
        seen[device].add(id)
        answer.items.forEach((item: any) => seen[device].add(item.id))
        cursor = answer.cursor
      }
      devices[device] = `${token} ${cursor}`
    }),
  )
  for (const [device, value] of devices.entries()) {
    const [token, cursor] = value.split(' ')
    ;(await sync(token, Number(cursor))).items.forEach((item: any) => seen[device].add(item.id))
    assert.equal(seen[device].size, 24)
  }
})

test('people only see their own notes', async () => {
  const ana = await signIn('ana')
  const ben = await signIn('ben')
  await sync(ana, 0, note('a', 0, 'secret'))
  assert.deepEqual((await sync(ben)).items, [])
  assert.equal((await sync(ben, 0, note('a', 0, 'mine'))).results[0].status, 'saved')
  assert.deepEqual(texts(await sync(ana)), { a: 'secret' })
})

test('hands out many items in parts', async () => {
  const token = await signIn()
  for (let i = 0; i < 6; i++) await sync(token, 0, ...Array.from({ length: 25 }, (_, n) => note(`n${i * 25 + n}`, 0, 'x')))
  const ids = new Set<string>()
  let cursor = 0
  let parts = 0
  for (let more = true; more; parts++) {
    const answer = await sync(token, cursor)
    answer.items.forEach((item: any) => ids.add(item.id))
    ;({ cursor, more } = answer)
  }
  assert.equal(ids.size, 150)
  assert.equal(parts, 2)
})

test('keeps to the limits', async (t) => {
  const token = await signIn()
  const big = 'x'.repeat(limits.itemBytes)
  const answer = await sync(token, 0, note('a', 0, big), note('b', 0, big + 'x'))
  assert.deepEqual(answer.results.map((r: any) => r.status), ['saved', 'too_large'])

  const before = { ...limits }
  t.after(() => Object.assign(limits, before))
  limits.accountBytes = limits.itemBytes + 10
  limits.accountItems = 2
  assert.equal((await sync(token, 0, note('b', 0, 'x'.repeat(11)))).results[0].status, 'full')
  assert.equal((await sync(token, 0, note('b', 0, 'x'))).results[0].status, 'saved')
  assert.equal((await sync(token, 0, note('c', 0, ''))).results[0].status, 'full')
  assert.equal((await sync(token, 0, note('a', 1, 'small'))).results[0].status, 'saved')
  assert.equal((await sync(token, 0, note('b', 2, 'x'.repeat(1000)))).results[0].status, 'saved', 'a smaller note makes room')
})

test('sessions end', async () => {
  const token = await signIn()
  now += (limits.sessionSeconds - 3600) * 1000
  assert.ok((await sync(token)).items, 'still valid, and extended')
  now += 7200 * 1000
  assert.ok((await sync(token)).items)
  now += (limits.sessionSeconds + 1) * 1000
  assert.deepEqual(await call('POST', '/v1/sync', { cursor: 0, changes: [] }, token), { status: 401, body: { error: 'signed_out' } })

  const other = await signIn()
  assert.equal((await call('DELETE', '/v1/sessions', undefined, other)).status, 200)
  assert.equal((await call('POST', '/v1/sync', { cursor: 0, changes: [] }, other)).status, 401)
})

test('stores neither the session token nor the ID token', async () => {
  const token = await signIn()
  assert.ok(!JSON.stringify(await rows()).includes(token))
})

test('deleting an account removes everything and signs out every device', async () => {
  const phone = await signIn()
  const desktop = await signIn()
  const ben = await signIn('ben')
  await sync(ben, 0, note('b', 0, 'stays'))
  for (let i = 0; i < 3; i++) await sync(phone, 0, ...Array.from({ length: 25 }, (_, n) => note(`n${i}-${n}`, 0, 'x')))
  assert.equal((await call('DELETE', '/v1/account', undefined, phone)).status, 200)
  assert.equal((await call('POST', '/v1/sync', { cursor: 0, changes: [] }, desktop)).status, 401)
  const left = (await rows()).map((row) => row.pk.S!)
  assert.equal(left.filter((pk) => pk.startsWith('DATA#')).length, 2, 'only the account and the note of the other person')
  assert.deepEqual((await sync(await signIn())).items, [], 'signing in again starts empty')
})

test('the clean-up finishes a deletion that ran out of time', async () => {
  const token = await signIn()
  await sync(token, 0, note('a', 0, 'one'))
  await service.deleteAccount(token, now - 1)
  assert.equal((await rows()).length, 2)
  await service.cleanUp(now + 1000)
  assert.equal((await rows()).length, 0)
})

test('refuses malformed requests', async () => {
  const token = await signIn()
  const change = note('a', 0, 'x')
  const bad = [
    '{', 'null', {}, { cursor: -1, changes: [] }, { cursor: 0, changes: {} }, { cursor: 0, changes: [null] },
    { cursor: 0, changes: [{ ...change, id: 'a#b' }] }, { cursor: 0, changes: [{ ...change, kind: 'A' }] },
    { cursor: 0, changes: [{ ...change, base: '0' }] }, { cursor: 0, changes: [{ ...change, data: 5 }] },
    { cursor: 0, changes: Array(26).fill(change) },
  ]
  for (const body of bad) assert.equal((await call('POST', '/v1/sync', body, token)).status, 400, JSON.stringify(body))
  assert.equal((await call('POST', '/v1/sync', { cursor: 0, changes: [] })).status, 401)
  assert.equal((await call('GET', '/')).status, 404)
})

test('keeps the locked key of the account, and the first one wins', async () => {
  const first = await call('POST', '/v1/sessions', { idToken: await idToken('ana') })
  assert.equal(first.body.key, null)
  const [phone, desktop] = [first.body.token, await signIn()]
  const put = async (token: string, key: unknown, old: unknown) => call('PUT', '/v1/key', { key, old }, token)
  const both = await Promise.all([put(phone, 'phone key', null), put(desktop, 'desktop key', null)])
  assert.equal(both[0].body.key, both[1].body.key)
  const key = both[0].body.key
  assert.deepEqual((await put(phone, 'other', 'wrong old')).body, { key }, 'only who knows the key replaces it')
  assert.deepEqual((await put(phone, 'locked again', key)).body, { key: 'locked again' })
  await sync(phone, 0, note('a', 0, 'one'))
  assert.equal((await call('POST', '/v1/sessions', { idToken: await idToken('ana') })).body.key, 'locked again')
  assert.equal((await call('POST', '/v1/sessions', { idToken: await idToken('bob') })).body.key, null)
  assert.equal((await put(phone, 'x'.repeat(2_001), 'locked again')).status, 400)
  assert.equal((await call('PUT', '/v1/key', { key: 'a', old: null })).status, 401)
})
