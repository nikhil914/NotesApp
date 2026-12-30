package dev.nikhil.notepad.sync

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** @param activity the one on screen, which the account picker opens on. */
class CredentialSignIn(
    private val context: Context,
    private val config: SyncConfig,
    private val log: SyncLog,
    private val activity: () -> Activity?,
) : GoogleSignIn {
    private val credentials = CredentialManager.create(context)

    override suspend fun signIn(): String? {
        val screen = activity() ?: throw problem("Google sign-in could not open. Try again.")
        val request = GetCredentialRequest(listOf(GetSignInWithGoogleOption.Builder(config.webClientId).build()))
        try {
            log.add("Google: asking for an account")
            val credential = whileOpen(screen) { credentials.getCredential(screen, request) }.credential
            log.add("Google: answered with ${credential.type}")
            if (credential is CustomCredential && credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                return GoogleIdTokenCredential.createFrom(credential.data).idToken.also { log.add("Google: token ${SyncLog.describeToken(it)}") }
            }
            throw problem("Google sent something else than an account.")
        } catch (error: CancellationException) {
            currentCoroutineContext().ensureActive()
            throw problem("Google sign-in was cut off. ${error.message}\n\n${AndroidSyncDetails.identity(context)}", error)
        } catch (error: GetCredentialCancellationException) {
            // Google says "cancelled" for a user who changed their mind and also for an app it does not know.
            throw problem(
                "You are not signed in. Google says: ${reason(error)}\n\nIf you did choose an account, Google does not know this copy of the app:\n${AndroidSyncDetails.identity(context)}",
                error,
            )
        } catch (error: NoCredentialException) {
            throw problem("Add a Google account in the settings of this device first.", error)
        } catch (error: GetCredentialException) {
            throw problem("Google sign-in did not work. Check that Google Play services are up to date.\n\nGoogle says: ${reason(error)}\n${AndroidSyncDetails.identity(context)}", error)
        } catch (error: GoogleIdTokenParsingException) {
            throw problem("Google sign-in did not work. Try again.", error)
        } catch (error: RuntimeException) {
            throw problem("Google sign-in did not work. ${error::class.java.simpleName}: ${error.message}", error)
        }
    }

    /**
     * Google's window can close without an answer, for example when the app is opened again from its icon.
     * An answer comes at once when there is one, so being back on [screen] for a while means that none will.
     */
    private suspend fun <T> whileOpen(screen: Activity, block: suspend () -> T): T {
        val isBack = MutableStateFlow(false)
        val watcher = object : Application.ActivityLifecycleCallbacks {
            // The screen can be a new activity by then.
            override fun onActivityResumed(activity: Activity) {
                if (activity.javaClass == screen.javaClass) isBack.value = true
            }

            override fun onActivityPaused(activity: Activity) {
                if (activity.javaClass == screen.javaClass) isBack.value = false
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        }
        screen.application.registerActivityLifecycleCallbacks(watcher)
        try {
            return coroutineScope {
                val watch = launch {
                    isBack.collectLatest {
                        if (!it) return@collectLatest
                        log.add("Google: the app is in front again, waiting for the answer")
                        delay(ANSWER_MILLIS)
                        throw problem("Google's window closed without an answer. Try again, and stay in that window until it closes by itself.\n\n${AndroidSyncDetails.identity(context)}")
                    }
                }
                block().also { watch.cancel() }
            }
        } finally {
            screen.application.unregisterActivityLifecycleCallbacks(watcher)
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

    private fun problem(message: String, cause: Throwable? = null): SyncException {
        val type = (cause as? GetCredentialException)?.let { "type ${it.type}, message ${it.errorMessage}" }.orEmpty()
        return SyncException(SyncException.Problem.Other, message, cause).also { log.add("Google: no account. $type", it) }
    }

    private companion object {
        const val ANSWER_MILLIS = 8_000L
    }
}
