import { defineFunction } from '@aws-amplify/backend'

const clientIds = process.env.GOOGLE_CLIENT_IDS
if (!clientIds) throw new Error('Set GOOGLE_CLIENT_IDS to the web and desktop client IDs, separated by a comma.')

export const api = defineFunction({
  name: 'sync-api',
  entry: './handler.ts',
  runtime: 22,
  memoryMB: 256,
  timeoutSeconds: 20,
  logging: { retention: '1 month' },
  environment: { GOOGLE_CLIENT_IDS: clientIds },
  resourceGroupName: 'sync',
})

export const cleanUp = defineFunction({
  name: 'sync-clean-up',
  entry: './clean-up.ts',
  runtime: 22,
  memoryMB: 256,
  timeoutSeconds: 300,
  logging: { retention: '1 month' },
  schedule: 'every 1h',
  resourceGroupName: 'sync',
})
