import { defineBackend } from '@aws-amplify/backend'
import { RemovalPolicy } from 'aws-cdk-lib'
import { AttributeType, BillingMode, ProjectionType, Table, TableEncryption } from 'aws-cdk-lib/aws-dynamodb'
import { BlockPublicAccess, Bucket, BucketEncryption } from 'aws-cdk-lib/aws-s3'
import { FunctionUrlAuthType, HttpMethod, type Function } from 'aws-cdk-lib/aws-lambda'
import { api, cleanUp } from './sync/resource.js'

const backend = defineBackend({ api, cleanUp })
const functions = [backend.api.resources.lambda as Function, backend.cleanUp.resources.lambda as Function]

// Fixed capacity below the 25 units that stay free, so the table can slow down but never cost more.
const table = new Table(functions[0].stack, 'SyncTable', {
  partitionKey: { name: 'pk', type: AttributeType.STRING },
  sortKey: { name: 'sk', type: AttributeType.STRING },
  billingMode: BillingMode.PROVISIONED,
  readCapacity: 20,
  writeCapacity: 20,
  encryption: TableEncryption.DEFAULT,
  timeToLiveAttribute: 'expires',
  // Removing the app from Amplify keeps what people wrote.
  removalPolicy: RemovalPolicy.RETAIN,
  deletionProtection: true,
})
table.addLocalSecondaryIndex({
  indexName: 'changes',
  sortKey: { name: 'seq', type: AttributeType.NUMBER },
  projectionType: ProjectionType.KEYS_ONLY,
})

const bucket = new Bucket(functions[0].stack, 'DeveloperFiles', {
  blockPublicAccess: BlockPublicAccess.BLOCK_ALL,
  encryption: BucketEncryption.S3_MANAGED,
  enforceSSL: true,
  removalPolicy: RemovalPolicy.RETAIN,
})

for (const lambda of functions) {
  bucket.grantReadWrite(lambda)
  lambda.addEnvironment('BUCKET_NAME', bucket.bucketName)
  table.grantReadWriteData(lambda)
  lambda.addEnvironment('TABLE_NAME', table.tableName)
}

const url = functions[0].addFunctionUrl({
  authType: FunctionUrlAuthType.NONE,
  // For the page that deletes an account. Requests carry a token and no cookies.
  cors: { allowedOrigins: ['*'], allowedMethods: [HttpMethod.POST, HttpMethod.DELETE], allowedHeaders: ['authorization', 'content-type'] },
})

backend.addOutput({ custom: { syncUrl: url.url, googleWebClientId: process.env.GOOGLE_CLIENT_IDS!.split(',')[0].trim() } })
