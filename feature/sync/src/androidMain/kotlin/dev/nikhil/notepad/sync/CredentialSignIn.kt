package dev.nikhil.notepad.sync

import android.app.Activity
import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException

/** @param activity the one on screen, which the account picker opens on. */
class CredentialSignIn(context: Context, private val config: SyncConfig, private val activity: () -> Activity?) : GoogleSignIn {
    private val credentials = CredentialManager.create(context)

    override suspend fun signIn(): String? {
        val screen = activity() ?: return null
        val request = GetCredentialRequest(listOf(GetSignInWithGoogleOption.Builder(config.webClientId).build()))
        try {
            val credential = credentials.getCredential(screen, request).credential
            if (credential is CustomCredential && credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                return GoogleIdTokenCredential.createFrom(credential.data).idToken
            }
            throw problem("Google sent something else than an account.")
        } catch (_: GetCredentialCancellationException) {
            return null
        } catch (error: NoCredentialException) {
            throw problem("Add a Google account in the settings of this device first.", error)
        } catch (error: GetCredentialException) {
            throw problem("Google sign-in did not work. Check that Google Play services are up to date.", error)
        } catch (error: GoogleIdTokenParsingException) {
            throw problem("Google sign-in did not work. Try again.", error)
        }
    }

    override suspend fun signOut() {
        try {
            credentials.clearCredentialState(ClearCredentialStateRequest())
        } catch (_: ClearCredentialException) {
            // The next sign-in shows the account picker anyway.
        }
    }

    private fun problem(message: String, cause: Throwable? = null) = SyncException(SyncException.Problem.Other, message, cause)
}
