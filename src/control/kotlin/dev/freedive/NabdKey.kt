package dev.freedive

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The one thing this build asks him for: a Gemini key, typed once.
 *
 * The key is sealed with an AES key that lives in this phone's keystore and never leaves it, so a
 * copy of the preference file on its own opens nothing. A key compiled in from the CI secret wins
 * when a build carries one; the stored key is the fallback for a build that carries none.
 */
internal object NabdKey {
    private const val STORE = "nabd_key"
    private const val FIELD = "gemini"
    private const val ASKED = "asked_for_key"
    private const val ALIAS = "nabd.gemini"
    private const val TRANSFORM = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    fun resolved(context: Context): String? =
        BuildConfig.GEMINI_API_KEY.trim().takeIf { it.isNotEmpty() } ?: saved(context)

    fun saved(context: Context): String? {
        val stored = context.getSharedPreferences(STORE, Context.MODE_PRIVATE).getString(FIELD, null)
            ?: return null
        return try {
            val raw = Base64.decode(stored, Base64.NO_WRAP)
            if (raw.size <= IV_BYTES) return null
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, secret() ?: return null, GCMParameterSpec(TAG_BITS, raw, 0, IV_BYTES))
            cipher.doFinal(raw, IV_BYTES, raw.size - IV_BYTES)
                .decodeToString(throwOnInvalidSequence = true)
                .takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    fun save(context: Context, key: String): Boolean {
        val clean = key.trim()
        if (clean.isEmpty()) return false
        return try {
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.ENCRYPT_MODE, secret() ?: return false)
            val sealed = cipher.iv + cipher.doFinal(clean.toByteArray())
            context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit(commit = true) {
                putString(FIELD, Base64.encodeToString(sealed, Base64.NO_WRAP))
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    /** The first launch asks once. Backing out does not make the app ask again on every start. */
    fun claimFirstAsk(context: Context): Boolean {
        val prefs = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        if (prefs.getBoolean(ASKED, false)) return false
        prefs.edit(commit = true) { putBoolean(ASKED, true) }
        return true
    }

    fun clear(context: Context) {
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit(commit = true) { remove(FIELD) }
    }

    private fun secret(): SecretKey? = try {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey ?: KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply {
                init(
                    KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build()
                )
            }
            .generateKey()
    } catch (_: Exception) {
        null
    }
}

/**
 * Which model the key talks to.
 *
 * The pinned ID is only a preference: every start checks the list Google is actually serving and
 * moves to the newest plain Flash when the pinned one is gone, so a retirement on their side can
 * never leave the app pointing at a model that no longer answers.
 */
internal object NabdModel {
    const val PREFERRED = "gemini-3.8-flash"
    private const val STORE = "nabd_key"
    private const val FIELD = "model"
    private val numbered = Regex("""gemini-(\d+)(?:\.(\d+))?-flash""")

    fun saved(context: Context): String? =
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE).getString(FIELD, null)?.takeIf { it.isNotBlank() }

    fun remember(context: Context, id: String) {
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit { putString(FIELD, id) }
    }

    /** The ID to use, remembered for the next start. The pinned one when the catalog still lists it. */
    fun choose(context: Context, models: List<ListedModel>): String =
        (pick(models) ?: PREFERRED).also { remember(context, it) }

    fun pick(models: List<ListedModel>): String? {
        val ids = models.map { it.id.removePrefix("models/") }
            .filter { it.isNotBlank() && ModelProvider.GEMINI.acceptsPlanner(it) }
        if (ids.isEmpty()) return null
        if (PREFERRED in ids) return PREFERRED
        val newest = ids.mapNotNull { id ->
            numbered.matchEntire(id)?.let { match ->
                Triple(
                    match.groupValues[1].toIntOrNull() ?: 0,
                    match.groupValues.getOrNull(2)?.takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0,
                    id
                )
            }
        }.maxWithOrNull(compareBy<Triple<Int, Int, String>>({ it.first }, { it.second }))
        newest?.let { return it.third }
        if ("gemini-flash-latest" in ids) return "gemini-flash-latest"
        return ids.firstOrNull { "flash" in it }
    }
}

/** The session the app runs on: one provider, one pinned model, one key. */
internal object NabdSession {
    fun create(context: Context, key: String, model: String): ModelSession =
        ModelSession(PlannerConfig(ModelProvider.GEMINI.url, model, key, provider = ModelProvider.GEMINI), null)

    /** Built once per process, from the key, before anything asks for a model. */
    fun ensure(context: Context): ModelSession? {
        ModelSession.current?.let { return it }
        val key = NabdKey.resolved(context) ?: return null
        val session = create(context, key, NabdModel.saved(context) ?: NabdModel.PREFERRED)
        if (!session.config.isValid) return null
        ModelSession.current = session
        follow(context, session, key)
        return session
    }

    /**
     * A catalog change on Google's side must not strand the pinned ID. The switch keeps whatever
     * screen access he already granted, so a renamed model never costs him his consent.
     */
    private fun follow(context: Context, session: ModelSession, key: String) {
        Thread {
            val config = PlannerConfig(ModelProvider.GEMINI.url, session.config.model, key, provider = ModelProvider.GEMINI)
            val catalog = PlannerClient(config).listModels()
            val best = NabdModel.pick(catalog.models) ?: return@Thread
            NabdModel.remember(context, best)
            if (best == session.config.model || ModelSession.current !== session) return@Thread
            val access = session.access
            val early = session.earlyPlanning
            val next = create(context, key, best)
            ModelSession.current = next
            next.access = access
            if (early) next.earlyPlanning = true
        }.apply { isDaemon = true }.start()
    }
}
