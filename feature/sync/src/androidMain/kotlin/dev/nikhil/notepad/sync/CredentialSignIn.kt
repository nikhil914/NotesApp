package dev.nikhil.notepad.sync

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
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
import kotlinx.coroutines.CancellationException
import java.security.MessageDigest

/** @param activity the one on screen, which the account picker opens on. */
class CredentialSignIn(private val context: Context, private val config: SyncConfig, private val activity: () -> Activity?) : GoogleSignIn {
    private val credentials = CredentialManager.create(context)

    override suspend fun signIn(): String? {
        val screen = activity() ?: throw problem("Google sign-in could not open. Try again.")
        val request = GetCredentialRequest(listOf(GetSignInWithGoogleOption.Builder(config.webClientId).build()))
        try {
            val credential = credentials.getCredential(screen, request).credential
            if (credential is CustomCredential && credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                return GoogleIdTokenCredential.createFrom(credential.data).idToken
            }
            throw problem("Google sent something else than an account.")
        } catch (error: CancellationException) {
            throw error
        } catch (error: GetCredentialCancellationException) {
            // Google says "cancelled" for a user who changed their mind and also for an app it does not know.
            throw problem(
                "You are not signed in. Google says: ${reason(error)}\n\nIf you did choose an account, Google does not know this copy of the app:\n${identity()}",
                error,
            )
        } catch (error: NoCredentialException) {
            throw problem("Add a Google account in the settings of this device first.", error)
        } catch (error: GetCredentialException) {
            throw problem("Google sign-in did not work. Check that Google Play services are up to date.\n\nGoogle says: ${reason(error)}\n${identity()}", error)
        } catch (error: GoogleIdTokenParsingException) {
            throw problem("Google sign-in did not work. Try again.", error)
        } catch (error: RuntimeException) {
            throw problem("Google sign-in did not work. ${error::class.java.simpleName}: ${error.message}", error)
        }
    }

    override suspend fun signOut() {
        try {
            credentials.clearCredentialState(ClearCredentialStateRequest())
        } catch (_: ClearCredentialException) {
            // The next sign-in shows the account picker anyway.
        }
    }

    private fun reason(error: GetCredentialException) = error.errorMessage?.toString()?.ifBlank { null } ?: error.type

    /** What an Android client in Google Cloud needs to match. Google Play signs with other keys than the ones a build is signed with. */
    private fun identity(): String {
        val prints = signatures().map { signature ->
            MessageDigest.getInstance("SHA-1").digest(signature.toByteArray()).joinToString(":") { "%02X".format(it) }
        }
        return (listOf(context.packageName) + prints.distinct().map { "SHA-1 $it" }).joinToString("\n")
    }

    @Suppress("DEPRECATION")
    private fun signatures(): List<Signature> {
        val packages = context.packageManager
        // The old way names the first key of an app whose key was changed, and the new way all of them.
        val first = packages.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures.orEmpty().toList()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return first
        val all = packages.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo ?: return first
        return first + all.signingCertificateHistory.orEmpty() + all.apkContentsSigners.orEmpty()
    }

    private fun problem(message: String, cause: Throwable? = null) = SyncException(SyncException.Problem.Other, message, cause)
}
