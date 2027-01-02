import { DeleteObjectCommand, GetObjectCommand, HeadObjectCommand, PutObjectCommand, S3Client } from '@aws-sdk/client-s3'
import { getSignedUrl } from '@aws-sdk/s3-request-presigner'

/** Keeps the contents of files. The devices send and get them through links, because Lambda takes at most 6 MB. */
export interface FileStore {
  /** @param bytes the link works for exactly this size. */
  uploadUrl(key: string, bytes: number, seconds: number): Promise<string>
  downloadUrl(key: string, seconds: number): Promise<string>
  /** Undefined when there is no such file. */
  size(key: string): Promise<number | undefined>
  delete(key: string): Promise<void>
}

export class BucketStore implements FileStore {
  constructor(
    private readonly bucket: string,
    // Otherwise the checksum of an empty file becomes part of every upload link.
    private readonly client = new S3Client({ requestChecksumCalculation: 'WHEN_REQUIRED' }),
  ) {}

  uploadUrl(key: string, bytes: number, seconds: number) {
    const put = new PutObjectCommand({ Bucket: this.bucket, Key: key, ContentLength: bytes })
    return getSignedUrl(this.client, put, { expiresIn: seconds, signableHeaders: new Set(['host', 'content-length']) })
  }

  downloadUrl(key: string, seconds: number) {
    return getSignedUrl(this.client, new GetObjectCommand({ Bucket: this.bucket, Key: key }), { expiresIn: seconds })
  }

  async size(key: string) {
    try {
      return (await this.client.send(new HeadObjectCommand({ Bucket: this.bucket, Key: key }))).ContentLength
    } catch (error) {
      if ((error as Error).name === 'NotFound') return undefined
      throw error
    }
  }

  async delete(key: string) {
    await this.client.send(new DeleteObjectCommand({ Bucket: this.bucket, Key: key }))
  }
}
