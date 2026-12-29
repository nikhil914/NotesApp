import { DynamoDBClient } from '@aws-sdk/client-dynamodb'
import { createApi } from './api.js'
import { googleCheck } from './google.js'
import { SyncService } from './service.js'

const clientIds = (process.env.GOOGLE_CLIENT_IDS ?? '').split(',').map((id) => id.trim()).filter(Boolean)

export const handler = createApi(new SyncService(new DynamoDBClient(), process.env.TABLE_NAME!), googleCheck(clientIds))
