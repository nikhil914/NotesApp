package dev.nikhil.notepad.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.io.encoding.Base64

interface GoogleSignIn {
    /**
     * Lets the user pick a Google account.
     *
     * @return the ID token of the account, or null when the user changed their mind.
     * @throws SyncException with a message for the user.
     */
    suspend fun signIn(): String?

    /** Forgets the choice, so the next sign-in asks again. */
    suspend fun signOut()
}

/** The address in an ID token, only to show which account is in use. The server is the one that checks tokens. */
internal fun emailOf(idToken: String): String = try {
    val part = idToken.split('.')[1]
    val claims = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL).decode(part).decodeToString()
    Json.parseToJsonElement(claims).jsonObject["email"]?.jsonPrimitive?.content.orEmpty()
} catch (_: IllegalArgumentException) {
    ""
} catch (_: IndexOutOfBoundsException) {
    ""
}
