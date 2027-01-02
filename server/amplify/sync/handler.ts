import { DynamoDBClient } from '@aws-sdk/client-dynamodb'
import { createApi } from './api.js'
import { googleCheck } from './google.js'
import { createServices } from './services.js'

const clientIds = (process.env.GOOGLE_CLIENT_IDS ?? '').split(',').map((id) => id.trim()).filter(Boolean)

const { service, files } = createServices(new DynamoDBClient())

export const handler = createApi(service, files, googleCheck(clientIds))
