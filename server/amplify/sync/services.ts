import type { DynamoDBClient } from '@aws-sdk/client-dynamodb'
import { FileService } from './files.js'
import { SyncService } from './service.js'
import { BucketStore } from './store.js'

/** What both functions work with. Amplify keeps the code in the environment up to date. */
export function createServices(client: DynamoDBClient) {
  const table = process.env.TABLE_NAME!
  const files = new FileService(client, table, new BucketStore(process.env.BUCKET_NAME!), () => process.env.DEVELOPER_CODE)
  return { files, service: new SyncService(client, table, files) }
}
