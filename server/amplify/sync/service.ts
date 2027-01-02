import { createHash, randomBytes, randomUUID } from 'node:crypto'
import { ConditionalCheckFailedException, TransactionCanceledException, type DynamoDBClient } from '@aws-sdk/client-dynamodb'
import { BatchWriteCommand, DeleteCommand, DynamoDBDocumentClient, GetCommand, PutCommand, QueryCommand, TransactWriteCommand, UpdateCommand } from '@aws-sdk/lib-dynamodb'
import { ApiError } from './errors.js'
import type { FileService } from './files.js'

/*
 * One table holds everything:
 *
 *   pk             sk                what
 *   GOOGLE#<sub>   user              the account of a Google user
 *   SESSION#<hash> session           who a session token belongs to, until `expires`
 *   DATA#<account> account           `last` change number, `bytes` and `items` in use, and the locked `key`
 *   DATA#<account> item#<kind>#<id>  one synced item, with the number of its last change in `seq`
 *   DELETED        <account>         an account whose items still have to be deleted
 *
 * The devices encrypt every item, and its name. `key` opens them, but only together with the user's passphrase, which
 * never gets here.
 *
 * files.ts adds the rows for the files of developers.
 *
 * The index `changes` sorts the items of an account by `seq`. Only items have one.
 */

export const limits = {
  /** Compressed bytes of one item. DynamoDB takes 400 KB. */
  itemBytes: 350_000,
  accountBytes: 20_000_000,
  /** What changes of old items may take on top. A full account can still move notes to the trash, which marks them. */
  spareBytes: 1_000_000,
  spareGrowth: 1_000,
  accountItems: 5_000,
  changesPerRequest: 25,
  /** Compressed bytes of one answer. Lambda sends at most 6 MB, and base64 adds a third. */
  answerBytes: 3_000_000,
  answerItems: 100,
  /** Characters of the locked key. */
  keyLength: 2_000,
  sessionSeconds: 90 * 24 * 3600,
}

export interface Change {
  kind: string
  id: string
  /** Version the change is based on. 0 for an item the server has not seen. */
  base: number
  /** Null deletes the item. */
  data: Uint8Array | null
}

export interface Item {
  kind: string
  id: string
  version: number
  data: Uint8Array | null
}

export type ChangeStatus = 'saved' | 'conflict' | 'too_large' | 'full'

export interface ChangeResult {
  kind: string
  id: string
  status: ChangeStatus
  version?: number
}

export interface SyncAnswer {
  results: ChangeResult[]
  items: Item[]
  cursor: number
  more: boolean
}

interface Account {
  last: number
  bytes: number
  items: number
  key?: string
  developer?: string
}

const itemKey = (kind: string, id: string) => `item#${kind}#${id}`
const hash = (token: string) => createHash('sha256').update(token).digest('hex')

export class SyncService {
  private readonly db: DynamoDBDocumentClient

  constructor(
    client: DynamoDBClient,
    private readonly table: string,
    private readonly files: FileService,
    private readonly now: () => number = Date.now,
  ) {
    this.db = DynamoDBDocumentClient.from(client)
  }

  /** Creates the account on the first sign-in. The token is only returned here, and stored as a hash. */
  async signIn(googleId: string): Promise<{ token: string; account: string; key: string | null; developer: boolean }> {
    const account = (await this.findAccount(googleId)) ?? (await this.createAccount(googleId))
    const token = randomBytes(32).toString('base64url')
    await this.db.send(
      new PutCommand({
        TableName: this.table,
        Item: { pk: `SESSION#${hash(token)}`, sk: 'session', account, googleId, expires: this.seconds() + limits.sessionSeconds },
      }),
    )
    const row = await this.account(account)
    return { token, account, key: row?.key ?? null, developer: this.files.isDeveloper(row?.developer) }
  }

  /**
   * Keeps the locked key of the account. Changing the passphrase locks the same key again.
   *
   * @param old what the device replaces. Null for the first key.
   * @returns the key from now on, which is another one when a different device was faster.
   */
  async setKey(token: string, key: string, old: string | null): Promise<string> {
    const { account } = await this.session(token)
    try {
      await this.db.send(
        new UpdateCommand({
          TableName: this.table,
          Key: { pk: `DATA#${account}`, sk: 'account' },
          UpdateExpression: 'SET #key = :key',
          ConditionExpression: old === null ? 'attribute_exists(pk) AND attribute_not_exists(#key)' : '#key = :old',
          ExpressionAttributeNames: { '#key': 'key' },
          ExpressionAttributeValues: { ':key': key, ...(old === null ? {} : { ':old': old }) },
        }),
      )
      return key
    } catch (error) {
      const now = error instanceof ConditionalCheckFailedException ? (await this.account(account))?.key : undefined
      if (now === undefined) throw error
      return now
    }
  }

  async signOut(token: string): Promise<void> {
    await this.db.send(new DeleteCommand({ TableName: this.table, Key: { pk: `SESSION#${hash(token)}`, sk: 'session' } }))
  }

  async sync(token: string, cursor: number, changes: Change[]): Promise<SyncAnswer> {
    const { account } = await this.session(token)
    const results: ChangeResult[] = []
    const own = new Set<number>()
    for (const change of changes) {
      const result = await this.write(account, change)
      if (result.version !== undefined) own.add(result.version)
      results.push(result)
    }
    return { results, ...(await this.read(account, cursor, own)) }
  }

  /** Cuts off every session at once. Items that take too long to delete are left for [cleanUp]. */
  async deleteAccount(token: string, deadline: number): Promise<void> {
    const { account, googleId } = await this.session(token)
    await this.db.send(
      new TransactWriteCommand({
        TransactItems: [
          { Put: { TableName: this.table, Item: { pk: 'DELETED', sk: account } } },
          { Delete: { TableName: this.table, Key: { pk: `DATA#${account}`, sk: 'account' } } },
          { Delete: { TableName: this.table, Key: { pk: `GOOGLE#${googleId}`, sk: 'user' } } },
        ],
      }),
    )
    try {
      await this.signOut(token)
      await this.deleteItems(account, deadline)
    } catch (error) {
      // The account is gone already, and the clean-up gets the rest.
      console.error('Left for the clean-up:', (error as Error).name)
    }
  }

  async cleanUp(deadline: number): Promise<void> {
    const deleted = await this.db.send(
      new QueryCommand({ TableName: this.table, KeyConditionExpression: 'pk = :pk', ExpressionAttributeValues: { ':pk': 'DELETED' } }),
    )
    for (const { sk } of deleted.Items ?? []) await this.deleteItems(sk, deadline)
    await this.files.cleanUp(deadline)
  }

  private async findAccount(googleId: string): Promise<string | undefined> {
    const found = await this.db.send(new GetCommand({ TableName: this.table, Key: { pk: `GOOGLE#${googleId}`, sk: 'user' }, ConsistentRead: true }))
    return found.Item?.account
  }

  private async createAccount(googleId: string): Promise<string> {
    const account = randomUUID()
    try {
      await this.db.send(
        new TransactWriteCommand({
          TransactItems: [
            { Put: { TableName: this.table, Item: { pk: `GOOGLE#${googleId}`, sk: 'user', account }, ConditionExpression: 'attribute_not_exists(pk)' } },
            { Put: { TableName: this.table, Item: { pk: `DATA#${account}`, sk: 'account', last: 0, bytes: 0, items: 0 } } },
          ],
        }),
      )
      return account
    } catch (error) {
      // Another device signed in for the first time at the same moment.
      const other = error instanceof TransactionCanceledException ? await this.findAccount(googleId) : undefined
      if (other === undefined) throw error
      return other
    }
  }

  async session(token: string): Promise<{ account: string; googleId: string }> {
    const key = { pk: `SESSION#${hash(token)}`, sk: 'session' }
    const { Item: session } = await this.db.send(new GetCommand({ TableName: this.table, Key: key, ConsistentRead: true }))
    const left = (session?.expires ?? 0) - this.seconds()
    if (session === undefined || left <= 0 || (await this.account(session.account)) === undefined) throw new ApiError(401, 'signed_out')
    // Whoever uses the app stays signed in. One write a day is enough for that.
    if (left < limits.sessionSeconds - 24 * 3600) {
      await this.db.send(new PutCommand({ TableName: this.table, Item: { ...session, expires: this.seconds() + limits.sessionSeconds } }))
    }
    return { account: session.account, googleId: session.googleId }
  }

  private async account(account: string): Promise<Account | undefined> {
    const found = await this.db.send(new GetCommand({ TableName: this.table, Key: { pk: `DATA#${account}`, sk: 'account' }, ConsistentRead: true }))
    return found.Item as Account | undefined
  }

  /**
   * The change number and the item are written together, and only if both are as expected. So a device that has
   * read up to a number has seen every change before it.
   */
  private async write(account: string, change: Change): Promise<ChangeResult> {
    const { kind, id, base, data } = change
    const size = data?.byteLength ?? 0
    if (size > limits.itemBytes) return { kind, id, status: 'too_large' }
    const key = { pk: `DATA#${account}`, sk: itemKey(kind, id) }

    for (let attempt = 0; attempt < 8; attempt++) {
      if (attempt > 0) await new Promise((resolve) => setTimeout(resolve, 20 * attempt * (1 + Math.random())))
      const usage = await this.account(account)
      if (usage === undefined) throw new ApiError(401, 'signed_out')
      const { Item: old } = await this.db.send(new GetCommand({ TableName: this.table, Key: key, ConsistentRead: true }))
      if ((old?.seq ?? 0) !== base) return { kind, id, status: 'conflict' }

      const growth = size - (old?.data?.byteLength ?? 0)
      const added = old === undefined ? 1 : 0
      const room = limits.accountBytes + (added === 0 && growth <= limits.spareGrowth ? limits.spareBytes : 0)
      if (growth > 0 && usage.bytes + growth > room) return { kind, id, status: 'full' }
      if (added > 0 && usage.items + added > limits.accountItems) return { kind, id, status: 'full' }

      const version = usage.last + 1
      try {
        await this.db.send(
          new TransactWriteCommand({
            TransactItems: [
              {
                Update: {
                  TableName: this.table,
                  Key: { pk: key.pk, sk: 'account' },
                  UpdateExpression: 'SET #last = :next ADD #bytes :growth, #items :added',
                  ConditionExpression: '#last = :last',
                  ExpressionAttributeNames: { '#last': 'last', '#bytes': 'bytes', '#items': 'items' },
                  ExpressionAttributeValues: { ':next': version, ':last': usage.last, ':growth': growth, ':added': added },
                },
              },
              {
                Put: {
                  TableName: this.table,
                  Item: { ...key, seq: version, ...(data === null ? {} : { data }) },
                  ...(base === 0
                    ? { ConditionExpression: 'attribute_not_exists(pk)' }
                    : { ConditionExpression: 'seq = :base', ExpressionAttributeValues: { ':base': base } }),
                },
              },
            ],
          }),
        )
        return { kind, id, status: 'saved', version }
      } catch (error) {
        // Another device wrote first. The next round finds out whether it was this item.
        if (!(error instanceof TransactionCanceledException)) throw error
        if (error.CancellationReasons?.some((reason) => /Throttling|ProvisionedThroughput/.test(reason.Code ?? ''))) throw new ApiError(503, 'busy')
      }
    }
    throw new ApiError(503, 'busy')
  }

  /** @param own numbers of changes the asking device just made, which it need not get back. */
  private async read(account: string, cursor: number, own: Set<number>): Promise<Omit<SyncAnswer, 'results'>> {
    const pk = `DATA#${account}`
    const last = (await this.account(account))?.last ?? 0
    const items: Item[] = []
    let bytes = 0
    let position = cursor
    let start: Record<string, unknown> | undefined
    do {
      const page = await this.db.send(
        new QueryCommand({
          TableName: this.table,
          IndexName: 'changes',
          ConsistentRead: true,
          KeyConditionExpression: 'pk = :pk AND seq > :cursor',
          ExpressionAttributeValues: { ':pk': pk, ':cursor': cursor },
          ExclusiveStartKey: start,
        }),
      )
      for (const { sk, seq } of page.Items ?? []) {
        if (!own.has(seq)) {
          if (items.length >= limits.answerItems || bytes >= limits.answerBytes) return { items, cursor: position, more: true }
          const { Item: item } = await this.db.send(new GetCommand({ TableName: this.table, Key: { pk, sk }, ConsistentRead: true }))
          if (item === undefined) throw new ApiError(401, 'signed_out')
          const [, kind, ...id] = sk.split('#')
          items.push({ kind, id: id.join('#'), version: item.seq, data: item.data ?? null })
          bytes += item.data?.byteLength ?? 0
        }
        position = seq
      }
      start = page.LastEvaluatedKey
    } while (start !== undefined)
    return { items, cursor: Math.max(position, last), more: false }
  }

  private async deleteItems(account: string, deadline: number): Promise<void> {
    if (!(await this.files.deleteAll(account, deadline))) return
    const pk = `DATA#${account}`
    while (this.now() < deadline) {
      const page = await this.db.send(
        new QueryCommand({
          TableName: this.table,
          IndexName: 'changes',
          KeyConditionExpression: 'pk = :pk',
          ExpressionAttributeValues: { ':pk': pk },
          ConsistentRead: true,
          Limit: 25,
        }),
      )
      if (!page.Items?.length) {
        await this.db.send(new DeleteCommand({ TableName: this.table, Key: { pk: 'DELETED', sk: account } }))
        return
      }
      await this.db.send(
        new BatchWriteCommand({ RequestItems: { [this.table]: page.Items.map(({ sk }) => ({ DeleteRequest: { Key: { pk, sk } } })) } }),
      )
    }
  }

  private seconds() {
    return Math.floor(this.now() / 1000)
  }
}
