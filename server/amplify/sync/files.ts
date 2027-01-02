import { createHash, timingSafeEqual } from 'node:crypto'
import { ConditionalCheckFailedException, TransactionCanceledException, type DynamoDBClient } from '@aws-sdk/client-dynamodb'
import { DeleteCommand, DynamoDBDocumentClient, GetCommand, QueryCommand, TransactWriteCommand, UpdateCommand } from '@aws-sdk/lib-dynamodb'
import { ApiError } from './errors.js'
import type { FileStore } from './store.js'

/*
 * Files of accounts in developer mode. The contents are in the bucket under <account>/<id>, encrypted by the device like
 * everything else. The table of service.ts also holds:
 *
 *   pk             sk              what
 *   DATA#<account> file#<id>       `bytes` and the encrypted `name` of a file, `pending` until its upload is confirmed
 *   UPLOADS        <account>/<id>  an upload that was not confirmed yet, `created` then
 *   FILES          usage           `bytes` and `files` of all accounts together
 *   TRIES#<account> code           how often an account tried a code, until `expires`
 */

export const fileLimits = {
  /** 25 MB, and some room for what encryption adds. */
  fileBytes: 25 * 1024 * 1024 + 1024,
  /** Of all accounts together, because storage costs money from the first byte. */
  totalBytes: 5 * 1024 ** 3,
  totalFiles: 2_000,
  nameLength: 2_000,
  /** A shorter code could be guessed, and turns the whole feature off. */
  codeLength: 16,
  triesPerHour: 5,
  linkSeconds: 15 * 60,
  /** After this nobody can still be uploading. */
  uploadSeconds: 2 * 3600,
}

export interface StoredFile {
  id: string
  name: string
  bytes: number
  created: number
}

const digest = (text: string) => createHash('sha256').update(text).digest('hex')

export class FileService {
  private readonly db: DynamoDBDocumentClient

  /** @param code gives the access code of the moment. */
  constructor(
    client: DynamoDBClient,
    private readonly table: string,
    private readonly store: FileStore,
    private readonly code: () => string | undefined,
    private readonly now: () => number = Date.now,
  ) {
    this.db = DynamoDBDocumentClient.from(client)
  }

  /** What an account in developer mode is marked with. Another code makes every mark worthless. */
  private mark(): string | undefined {
    const code = this.code()?.trim() ?? ''
    // Amplify leaves a text in angle brackets when the secret is missing. Anyone could type that.
    return code.length < fileLimits.codeLength || code.startsWith('<') ? undefined : digest(code)
  }

  isDeveloper(mark: unknown): boolean {
    return typeof mark === 'string' && mark === this.mark()
  }

  async turnOn(account: string, code: string): Promise<void> {
    await this.countTry(account)
    const mark = this.mark()
    if (mark === undefined || !timingSafeEqual(Buffer.from(mark), Buffer.from(digest(code.trim())))) throw new ApiError(403, 'wrong_code')
    await this.db.send(
      new UpdateCommand({
        TableName: this.table,
        Key: this.accountKey(account),
        UpdateExpression: 'SET developer = :mark',
        ConditionExpression: 'attribute_exists(pk)',
        ExpressionAttributeValues: { ':mark': mark },
      }),
    )
    await this.db.send(new DeleteCommand({ TableName: this.table, Key: { pk: `TRIES#${account}`, sk: 'code' } }))
  }

  async turnOff(account: string): Promise<void> {
    await this.db.send(new UpdateCommand({ TableName: this.table, Key: this.accountKey(account), UpdateExpression: 'REMOVE developer', ConditionExpression: 'attribute_exists(pk)' }))
  }

  /** `used` and `total` are about the files of all accounts, which share the room. */
  async list(account: string): Promise<{ files: StoredFile[]; used: number; total: number }> {
    await this.check(account)
    const files = (await this.rows(account)).filter((row) => !row.pending)
    const usage = await this.db.send(new GetCommand({ TableName: this.table, Key: { pk: 'FILES', sk: 'usage' } }))
    return {
      files: files.map(({ sk, name, bytes, created }) => ({ id: sk.slice('file#'.length), name, bytes, created })).sort((a, b) => b.created - a.created),
      used: usage.Item?.bytes ?? 0,
      total: fileLimits.totalBytes,
    }
  }

  /** Reserves the room, so that uploads at the same time can not go over the limit together. */
  async startUpload(account: string, id: string, name: string, bytes: number): Promise<{ url: string }> {
    await this.check(account)
    if (bytes > fileLimits.fileBytes) throw new ApiError(413, 'too_large')
    const created = this.now()
    try {
      await this.db.send(
        new TransactWriteCommand({
          TransactItems: [
            {
              Update: {
                TableName: this.table,
                Key: { pk: 'FILES', sk: 'usage' },
                UpdateExpression: 'ADD #bytes :bytes, #files :one',
                ConditionExpression: 'attribute_not_exists(pk) OR (#bytes <= :room AND #files < :most)',
                ExpressionAttributeNames: { '#bytes': 'bytes', '#files': 'files' },
                ExpressionAttributeValues: { ':bytes': bytes, ':one': 1, ':room': fileLimits.totalBytes - bytes, ':most': fileLimits.totalFiles },
              },
            },
            {
              Put: {
                TableName: this.table,
                Item: { ...this.fileKey(account, id), name, bytes, created, pending: true },
                ConditionExpression: 'attribute_not_exists(pk)',
              },
            },
            { Put: { TableName: this.table, Item: { pk: 'UPLOADS', sk: `${account}/${id}`, created } } },
          ],
        }),
      )
    } catch (error) {
      const [usage, file] = reasons(error)
      if (usage === 'ConditionalCheckFailed') throw new ApiError(507, 'full')
      if (file === 'ConditionalCheckFailed') throw new ApiError(409, 'exists')
      throw error
    }
    return { url: await this.store.uploadUrl(`${account}/${id}`, bytes, fileLimits.linkSeconds) }
  }

  async finishUpload(account: string, id: string): Promise<void> {
    await this.check(account)
    const file = await this.row(account, id)
    if (!file.pending) return
    if ((await this.store.size(`${account}/${id}`)) !== file.bytes) throw new ApiError(409, 'not_uploaded')
    try {
      await this.db.send(
        new TransactWriteCommand({
          TransactItems: [
            {
              Update: {
                TableName: this.table,
                Key: this.fileKey(account, id),
                UpdateExpression: 'REMOVE pending',
                ConditionExpression: 'attribute_exists(pk)',
              },
            },
            { Delete: { TableName: this.table, Key: { pk: 'UPLOADS', sk: `${account}/${id}` } } },
          ],
        }),
      )
    } catch (error) {
      if (reasons(error)[0] === 'ConditionalCheckFailed') throw new ApiError(404, 'not_found')
      throw error
    }
  }

  async link(account: string, id: string): Promise<{ url: string }> {
    await this.check(account)
    if ((await this.row(account, id)).pending) throw new ApiError(404, 'not_found')
    return { url: await this.store.downloadUrl(`${account}/${id}`, fileLimits.linkSeconds) }
  }

  /** Deleting twice is fine. */
  async delete(account: string, id: string): Promise<void> {
    await this.check(account)
    await this.remove(account, id)
  }

  /** @return false when the time ran out. */
  async deleteAll(account: string, deadline: number): Promise<boolean> {
    for (const { sk } of await this.rows(account)) {
      if (this.now() >= deadline) return false
      await this.remove(account, sk.slice('file#'.length))
    }
    return true
  }

  /** Removes uploads that were given up. */
  async cleanUp(deadline: number): Promise<void> {
    const uploads = await this.query({ KeyConditionExpression: 'pk = :pk', ExpressionAttributeValues: { ':pk': 'UPLOADS' } })
    for (const { sk, created } of uploads) {
      if (this.now() >= deadline) return
      if (created > this.now() - fileLimits.uploadSeconds * 1000) continue
      const [account, id] = sk.split('/')
      await this.remove(account, id)
    }
  }

  /** The row goes last, so that a failure leaves something to try again with. */
  private async remove(account: string, id: string): Promise<void> {
    const found = await this.db.send(new GetCommand({ TableName: this.table, Key: this.fileKey(account, id), ConsistentRead: true }))
    if (found.Item === undefined) return
    await this.store.delete(`${account}/${id}`)
    try {
      await this.db.send(
        new TransactWriteCommand({
          TransactItems: [
            { Delete: { TableName: this.table, Key: this.fileKey(account, id), ConditionExpression: 'attribute_exists(pk)' } },
            {
              Update: {
                TableName: this.table,
                Key: { pk: 'FILES', sk: 'usage' },
                UpdateExpression: 'ADD #bytes :bytes, #files :one',
                ExpressionAttributeNames: { '#bytes': 'bytes', '#files': 'files' },
                ExpressionAttributeValues: { ':bytes': -found.Item.bytes, ':one': -1 },
              },
            },
            { Delete: { TableName: this.table, Key: { pk: 'UPLOADS', sk: `${account}/${id}` } } },
          ],
        }),
      )
    } catch (error) {
      // Somebody else removed it at the same moment, and gave the room back.
      if (reasons(error)[0] !== 'ConditionalCheckFailed') throw error
    }
  }

  private async check(account: string): Promise<void> {
    const found = await this.db.send(new GetCommand({ TableName: this.table, Key: this.accountKey(account), ConsistentRead: true }))
    if (!this.isDeveloper(found.Item?.developer)) throw new ApiError(403, 'not_developer')
  }

  /** Counts before the code is looked at, so that many requests at once do not get more tries. */
  private async countTry(account: string): Promise<void> {
    const seconds = Math.floor(this.now() / 1000)
    const key = { TableName: this.table, Key: { pk: `TRIES#${account}`, sk: 'code' } }
    try {
      await this.db.send(
        new UpdateCommand({
          ...key,
          UpdateExpression: 'SET tries = :one, expires = :expires',
          ConditionExpression: 'attribute_not_exists(pk) OR expires <= :now',
          ExpressionAttributeValues: { ':one': 1, ':expires': seconds + 3600, ':now': seconds },
        }),
      )
    } catch (error) {
      if (!(error instanceof ConditionalCheckFailedException)) throw error
      const counted = await this.db.send(
        new UpdateCommand({ ...key, UpdateExpression: 'ADD tries :one', ExpressionAttributeValues: { ':one': 1 }, ReturnValues: 'UPDATED_NEW' }),
      )
      if (counted.Attributes!.tries > fileLimits.triesPerHour) throw new ApiError(403, 'too_many_tries')
    }
  }

  private async row(account: string, id: string): Promise<Record<string, any>> {
    const found = await this.db.send(new GetCommand({ TableName: this.table, Key: this.fileKey(account, id), ConsistentRead: true }))
    if (found.Item === undefined) throw new ApiError(404, 'not_found')
    return found.Item
  }

  private rows(account: string) {
    return this.query({
      KeyConditionExpression: 'pk = :pk AND begins_with(sk, :file)',
      ExpressionAttributeValues: { ':pk': `DATA#${account}`, ':file': 'file#' },
    })
  }

  private async query(input: { KeyConditionExpression: string; ExpressionAttributeValues: Record<string, unknown> }): Promise<Record<string, any>[]> {
    const rows: Record<string, any>[] = []
    let start: Record<string, unknown> | undefined
    do {
      const page = await this.db.send(new QueryCommand({ TableName: this.table, ConsistentRead: true, ExclusiveStartKey: start, ...input }))
      rows.push(...(page.Items ?? []))
      start = page.LastEvaluatedKey
    } while (start !== undefined)
    return rows
  }

  private accountKey = (account: string) => ({ pk: `DATA#${account}`, sk: 'account' })
  private fileKey = (account: string, id: string) => ({ pk: `DATA#${account}`, sk: `file#${id}` })
}

/** Why each part of a transaction failed. */
function reasons(error: unknown): (string | undefined)[] {
  if (!(error instanceof TransactionCanceledException)) throw error
  const codes = (error.CancellationReasons ?? []).map((reason) => reason.Code)
  if (codes.some((code) => /Throttling|ProvisionedThroughput|TransactionConflict/.test(code ?? ''))) throw new ApiError(503, 'busy')
  return codes
}
