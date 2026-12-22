// SPDX-FileCopyrightText: 2026 Beat
// SPDX-License-Identifier: GPL-3.0-or-later

package nextfleet.android

import android.app.Application
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import androidx.core.content.edit
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class NextFleetApp : Application() {
    val texts = Texts { id, args -> Language.wrap(this).getString(id, *args) }
    val api = Api(texts)
    val map = OpenStreetMap(texts)
    val repository by lazy { Repository(PrefsStore(this), api) { SendWorker.schedule(this) } }
}

/** Sendet wartende Einträge, sobald Netz da ist, auch wenn die App geschlossen ist. */
class SendWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val repository = (applicationContext as NextFleetApp).repository
        return when {
            repository.flush() -> Result.success()
            // Erst eine neue Anmeldung hilft, und die plant das Senden selbst.
            repository.state.value.signInExpired -> Result.success()
            else -> Result.retry()
        }
    }

    companion object {
        fun schedule(context: Context) {
            val work = OneTimeWorkRequestBuilder<SendWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("send", ExistingWorkPolicy.REPLACE, work)
        }
    }
}

class PrefsStore(context: Context) : Store {
    private val prefs = context.getSharedPreferences("nextfleet", Context.MODE_PRIVATE)

    override fun loadState(): AppState =
        prefs.getString("state", null)?.let { Api.JSON.decodeFromString(it) } ?: AppState()

    override fun saveState(state: AppState) =
        prefs.edit(commit = true) { putString("state", Api.JSON.encodeToString(state)) }

    override fun loadAccount(): Account? = prefs.getString("account", null)?.let {
        try {
            Api.JSON.decodeFromString<Account>(KeystoreBox.open(it))
        } catch (e: GeneralSecurityException) {
            Log.w("NextFleet", "Anmeldung nicht lesbar, neu anmelden", e)
            null
        }
    }

    override fun saveAccount(account: Account?) = prefs.edit(commit = true) {
        if (account == null) remove("account")
        else putString("account", KeystoreBox.seal(Api.JSON.encodeToString(account)))
    }
}

/** AES-GCM mit einem Schlüssel, der den Android Keystore nie verlässt. */
private object KeystoreBox {
    private const val ALIAS = "account"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12

    fun seal(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }

    fun open(sealed: String): String {
        val bytes = Base64.decode(sealed, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_BYTES))
        }
        return String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES))
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            generateKey()
        }
    }
}
