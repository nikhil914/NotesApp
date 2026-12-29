import { DynamoDBClient } from '@aws-sdk/client-dynamodb'
import type { Context } from 'aws-lambda'
import { SyncService } from './service.js'

const service = new SyncService(new DynamoDBClient({ maxAttempts: 10 }), process.env.TABLE_NAME!)

/** Deletes what is left of deleted accounts. */
export const handler = (_event: unknown, context: Context) => service.cleanUp(Date.now() + context.getRemainingTimeInMillis() - 15_000)
