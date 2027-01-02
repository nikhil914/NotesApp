import type { LambdaFunctionURLEvent, LambdaFunctionURLResult } from 'aws-lambda'
import { ApiError } from './errors.js'
import { fileLimits, type FileService } from './files.js'
import type { GoogleCheck } from './google.js'
import { limits, type Change, type SyncService } from './service.js'

/** How long a request may spend on deleting. The rest is done by the clean-up. */
const DELETE_MILLIS = 8_000

export function createApi(service: SyncService, files: FileService, checkGoogle: GoogleCheck) {
  return async (event: LambdaFunctionURLEvent): Promise<LambdaFunctionURLResult> => {
    try {
      const answer = await route(event)
      return respond(200, answer)
    } catch (error) {
      if (error instanceof ApiError) return respond(error.status, { error: error.code })
      const name = (error as Error).name
      if (/Throttl|ProvisionedThroughput|TransactionConflict|TimeoutError/.test(name)) return respond(503, { error: 'busy' })
      // Only the name, because messages can hold what people wrote.
      console.error('Request failed:', name)
      return respond(500, { error: 'internal' })
    }
  }

  async function route(event: LambdaFunctionURLEvent): Promise<object> {
    const { method, path } = event.requestContext.http
    switch (`${method} ${path}`) {
      case 'POST /v1/sessions': {
        const { idToken } = body(event)
        if (typeof idToken !== 'string') throw new ApiError(400, 'bad_request')
        return service.signIn(await checkGoogle(idToken))
      }
      case 'DELETE /v1/sessions':
        await service.signOut(token(event))
        return {}
      case 'PUT /v1/key': {
        const { key, old } = body(event)
        if (!isKey(key) || (old !== null && !isKey(old))) throw new ApiError(400, 'bad_request')
        return { key: await service.setKey(token(event), key, old) }
      }
      case 'POST /v1/sync': {
        const { cursor, changes } = body(event)
        if (!isCount(cursor) || !Array.isArray(changes) || changes.length > limits.changesPerRequest) throw new ApiError(400, 'bad_request')
        const answer = await service.sync(token(event), cursor, changes.map(change))
        return { ...answer, items: answer.items.map((item) => ({ ...item, data: item.data && Buffer.from(item.data).toString('base64') })) }
      }
      case 'DELETE /v1/account':
        await service.deleteAccount(token(event), Date.now() + DELETE_MILLIS)
        return {}
      case 'POST /v1/developer': {
        const { code } = body(event)
        if (typeof code !== 'string' || code.length > 200) throw new ApiError(400, 'bad_request')
        await files.turnOn(await account(event), code)
        return {}
      }
      case 'DELETE /v1/developer':
        await files.turnOff(await account(event))
        return {}
      case 'GET /v1/files':
        return files.list(await account(event))
      case 'POST /v1/files': {
        const { id, name, bytes } = body(event)
        const isValid = typeof id === 'string' && FILE_ID.test(id) && typeof name === 'string' && name.length > 0 && name.length <= fileLimits.nameLength && isCount(bytes) && bytes > 0
        if (!isValid) throw new ApiError(400, 'bad_request')
        return files.startUpload(await account(event), id, name, bytes)
      }
      default:
        return fileRoute(event)
    }
  }

  /** What is done with one file: `/v1/files/<id>`. */
  async function fileRoute(event: LambdaFunctionURLEvent): Promise<object> {
    const { method, path } = event.requestContext.http
    const id = path.startsWith('/v1/files/') ? path.slice('/v1/files/'.length) : ''
    if (!FILE_ID.test(id)) throw new ApiError(404, 'not_found')
    switch (method) {
      case 'GET':
        return files.link(await account(event), id)
      case 'PUT':
        await files.finishUpload(await account(event), id)
        return {}
      case 'DELETE':
        await files.delete(await account(event), id)
        return {}
      default:
        throw new ApiError(404, 'not_found')
    }
  }

  async function account(event: LambdaFunctionURLEvent): Promise<string> {
    return (await service.session(token(event))).account
  }
}

const FILE_ID = /^[a-f0-9]{32}$/

function change(value: any): Change {
  const { kind, id, base, data } = value ?? {}
  const isValid =
    typeof kind === 'string' && /^[a-z]{1,16}$/.test(kind) &&
    typeof id === 'string' && /^[A-Za-z0-9-]{1,80}$/.test(id) &&
    isCount(base) && (data === null || typeof data === 'string')
  if (!isValid) throw new ApiError(400, 'bad_request')
  return { kind, id, base, data: data === null ? null : Buffer.from(data, 'base64') }
}

const isKey = (value: unknown): value is string => typeof value === 'string' && value.length > 0 && value.length <= limits.keyLength

const isCount = (value: unknown): value is number => Number.isSafeInteger(value) && (value as number) >= 0

function token(event: LambdaFunctionURLEvent): string {
  const [, token] = /^Bearer (\S{1,200})$/.exec(event.headers.authorization ?? '') ?? []
  if (token === undefined) throw new ApiError(401, 'signed_out')
  return token
}

function body(event: LambdaFunctionURLEvent): Record<string, any> {
  try {
    const text = event.isBase64Encoded ? Buffer.from(event.body ?? '', 'base64').toString() : (event.body ?? '')
    const value = JSON.parse(text)
    if (typeof value === 'object' && value !== null) return value
  } catch {
    // Answered below.
  }
  throw new ApiError(400, 'bad_request')
}

const respond = (statusCode: number, answer: object): LambdaFunctionURLResult => ({
  statusCode,
  headers: { 'content-type': 'application/json', 'cache-control': 'no-store' },
  body: JSON.stringify(answer),
})
