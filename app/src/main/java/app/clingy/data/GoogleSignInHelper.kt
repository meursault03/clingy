package app.clingy.data

import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential

suspend fun requestGoogleIdToken(context: Context): String? {
    val clientIdRes = context.resources.getIdentifier(
        "default_web_client_id",
        "string",
        context.packageName
    )
    if (clientIdRes == 0) return null
    val serverClientId = context.getString(clientIdRes)
    if (serverClientId.isBlank()) return null
    val option = GetGoogleIdOption.Builder()
        .setFilterByAuthorizedAccounts(false)
        .setServerClientId(serverClientId)
        .build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(option)
        .build()
    return runCatching {
        val response = CredentialManager.create(context).getCredential(context, request)
        GoogleIdTokenCredential.createFrom(response.credential.data).idToken
    }.getOrNull()
}
