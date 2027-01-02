import { DynamoDBClient } from '@aws-sdk/client-dynamodb'
import type { Context } from 'aws-lambda'
import { createServices } from './services.js'

const { service } = createServices(new DynamoDBClient({ maxAttempts: 10 }))

/** Deletes what is left of deleted accounts and of uploads that were given up. */
export const handler = (_event: unknown, context: Context) => service.cleanUp(Date.now() + context.getRemainingTimeInMillis() - 15_000)
