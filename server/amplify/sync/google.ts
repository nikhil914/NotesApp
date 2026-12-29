import { createRemoteJWKSet, errors, jwtVerify, type JWTVerifyGetKey } from 'jose'
import { ApiError } from './errors.js'

export type GoogleCheck = (idToken: string) => Promise<string>

/** Checks who signed the token and who it is for, and returns the number of the Google account. */
export function googleCheck(clientIds: string[], keys: JWTVerifyGetKey = googleKeys()): GoogleCheck {
  return async (idToken) => {
    try {
      const { payload } = await jwtVerify(idToken, keys, {
        issuer: ['https://accounts.google.com', 'accounts.google.com'],
        audience: clientIds,
        algorithms: ['RS256'],
        requiredClaims: ['sub', 'exp'],
        clockTolerance: 60,
      })
      return payload.sub!
    } catch (error) {
      if (error instanceof errors.JWKSTimeout) throw new ApiError(503, 'busy')
      if (error instanceof errors.JOSEError) throw new ApiError(401, 'google_refused')
      throw error
    }
  }
}

const googleKeys = () => createRemoteJWKSet(new URL('https://www.googleapis.com/oauth2/v3/certs'))
