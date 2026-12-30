package dev.freedive

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.core.view.doOnLayout
import androidx.core.view.isGone
import androidx.core.view.isVisible
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

internal data class TokenRates(val input: BigDecimal, val output: BigDecimal) {
    fun estimate(context: Context) = context.getString(
        R.string.model_estimate, price(PlannerUsage(1000, 250)), PLANNER_MAX_TOKENS, AGENT_MAX_TOKENS, DRAW_MAX_TOKENS
    )

    fun price(usage: PlannerUsage): String {
        val value = (input * usage.promptTokens.toBigDecimal() + output * usage.completionTokens.toBigDecimal())
            .movePointLeft(6)
        return when {
            value.signum() == 0 -> "USD 0"
            value < BigDecimal("0.000001") -> "< USD 0.000001"
            else -> "USD " + value.setScale(6, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
        }
    }

    companion object {
        private val rate = Regex("""[0-9]{1,7}(?:[.,][0-9]{1,6})?""")
        fun parse(input: String, output: String): TokenRates? {
            fun number(text: String) = text.trim().takeIf(rate::matches)?.replace(',', '.')?.toBigDecimal()
            return TokenRates(number(input) ?: return null, number(output) ?: return null)
        }
    }
}

internal class ModelSession(
    val config: PlannerConfig,
    val rates: TokenRates?,
    private val transport: ModelTransport = ModelTransport()
) {
    @Volatile var access = if (config.phone && config.isValid) ScreenAccess.CONTROLS else ScreenAccess.GOAL
        set(value) {
            if (field != value) {
                PipLibrary.revoke()
                recognizeText = false
                LiveCallService.revoke(this)
                ControlService.connected?.revokeSession(this)
            }
            field = value
        }
    @Volatile var recognizeText = false
        set(value) {
            val enabled = value && current === this && access == ScreenAccess.IMAGES && config.supportsVision
            if (field != enabled) ControlService.connected?.revokeSession(this)
            field = enabled
        }
    @Volatile var live = false
    private var realtime: RealtimeChannel? = null
    private var prediction: PlannerClient? = null

    @Volatile var earlyPlanning = false
        @Synchronized set(value) {
            field = value && current === this && access != ScreenAccess.GOAL && config.supportsEarlyPlanning
            if (!field) {
                prediction?.cancel()
                prediction = null
            }
        }

    @Volatile var requests = 0
        private set

    fun newRequest() = PlannerClient(config, transport).also { requests++ }

    fun liveRequest(offer: String): okhttp3.Call {
        check(current === this && access != ScreenAccess.GOAL)
        return transport.call(config.liveOffer(offer), ModelProvider.OPENAI)
    }

    fun geminiLiveCreateRequest(): okhttp3.Call {
        check(current === this && access != ScreenAccess.GOAL)
        return transport.call(GeminiLive.create(config), ModelProvider.GEMINI)
    }

    fun geminiLiveOfferRequest(id: String, offer: String): okhttp3.Call {
        check(current === this && access != ScreenAccess.GOAL)
        return transport.call(GeminiLive.offer(config, id, offer), ModelProvider.GEMINI)
    }

    @Synchronized fun predictionClient(): PlannerClient? {
        if (current !== this || !earlyPlanning || access == ScreenAccess.GOAL) return null
        prediction?.cancel()
        return newRequest().also { prediction = it }
    }

    @Synchronized fun connectRealtime(): RealtimeChannel {
        check(current === this && config.isRealtime && config.isValid)
        realtime?.close()
        return RealtimeChannel(config).also { realtime = it }
    }

    @Synchronized fun cancelRealtime() {
        realtime?.close()
        realtime = null
    }

    companion object {
        @Volatile var current: ModelSession? = null
            @Synchronized set(value) {
                val previous = field
                if (previous === value) return
                PipLibrary.revoke()
                field = value
                if (previous != null) {
                    LiveCallService.revoke(previous)
                    ControlService.connected?.revokeSession(previous)
                }
                previous?.earlyPlanning = false
                previous?.recognizeText = false
                previous?.cancelRealtime()
                previous?.transport?.close()
            }
    }

    fun recipient(context: Context): String {
        if (config.provider == ModelProvider.CUSTOM) config.endpoint?.authority?.let { return it }
        return context.getString(config.provider.title)
    }

    fun description(context: Context) = when {
        config.phone -> context.getString(R.string.provider_phone)
        config.account != null -> context.getString(config.provider.title) + " · " + config.model
        else -> context.getString(R.string.control_model_ready, config.model, recipient(context))
    }

    fun quote(context: Context) = when {
        config.phone -> context.getString(R.string.phone_usage)
        config.provider == ModelProvider.CHATGPT -> context.getString(R.string.chatgpt_usage)
        rates == null -> context.getString(R.string.model_unknown)
        else -> rates.estimate(context)
    }

    fun usage(context: Context, usage: PlannerUsage?): String {
        if (config.provider == ModelProvider.CHATGPT) return context.getString(R.string.chatgpt_usage)
        if (config.phone) return context.getString(R.string.phone_usage)
        if (usage == null) return context.getString(R.string.model_no_usage)
        val cost = if (rates == null) context.getString(R.string.model_unknown)
            else context.getString(R.string.model_cost_result, rates.price(usage))
        return context.getString(R.string.model_usage, usage.promptTokens, usage.completionTokens, cost)
    }
}

internal fun PlannerResult.problem(): Int? =
    error?.messageId() ?: if (steps.isEmpty() && action == null) R.string.model_declined else null

private fun PlannerError.messageId(): Int = when (this) {
    PlannerError.REFUSED -> R.string.model_refused
    PlannerError.EXPIRED_IMAGE -> R.string.agent_focus
    PlannerError.INVALID_INPUT -> R.string.model_invalid
    PlannerError.CANCELLED -> R.string.model_cancelled
    PlannerError.TIMEOUT -> R.string.model_timeout
    PlannerError.NETWORK -> R.string.model_connection
    PlannerError.PHONE_UNAVAILABLE -> R.string.phone_unavailable
    PlannerError.HTTP -> R.string.model_http
    PlannerError.INVALID_REPLY -> R.string.model_format
    PlannerError.SIGN_IN -> R.string.sign_in_again
    PlannerError.KEY -> R.string.model_key_invalid
    PlannerError.LIMIT -> R.string.sign_in_limit
    PlannerError.TEMPORARY -> R.string.model_busy
    PlannerError.RESTRICTED -> R.string.model_restricted
    PlannerError.PROVIDER_REFUSED -> R.string.model_provider_refused
    PlannerError.INPUT_LIMIT -> R.string.model_input_limit
    PlannerError.OUTPUT_LIMIT -> R.string.model_output_limit
}

internal fun EditText.onEdit(changed: () -> Unit) {
    addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) = changed()
    })
}

/**
 * One setting: the key. The upstream picker behind this screen listed nine providers, a sign-in,
 * a key, a base URL, a model ID, a catalog and two token rates, and every launch started with no
 * model at all. This build has one provider, one pinned model and one field.
 */
class ModelSettings : PipSettingsPage() {
    private val worker = Executors.newSingleThreadExecutor()
    private var checking = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        ControlService.connected?.hide()
        when {
            intent.action != LiveSettings.CHOOSE_GEMINI -> ask()
            ModelSession.current != null -> finish()
            else -> live()
        }
    }

    private fun ask(problem: Int? = null, entered: String = "") {
        with(ControlViews(this)) {
            val stored = NabdKey.saved(this@ModelSettings) != null
            val built = BuildConfig.GEMINI_API_KEY.isNotBlank()
            val key = field(R.string.nabd_key_hint, R.id.model_token).apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                typeface = font
                setText(entered)
            }
            val status = label(size = 14).apply {
                id = R.id.model_status
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                if (problem != null) {
                    setTextColor(rose)
                    setText(problem)
                } else if (built || stored) {
                    text = getString(R.string.nabd_key_ready)
                }
            }
            val save = button(R.string.nabd_key_save, R.id.model_apply, mint)
            val forget = button(R.string.nabd_key_forget, R.id.model_reset, rose).apply {
                visibility = if (stored && !built) View.VISIBLE else View.GONE
                setOnClickListener {
                    NabdKey.clear(this@ModelSettings)
                    ModelSession.current = null
                    ask()
                }
            }
            save.setOnClickListener {
                if (checking) return@setOnClickListener
                val value = key.text.toString().trim()
                if (value.isEmpty()) {
                    status.setTextColor(rose)
                    status.setText(R.string.nabd_key_missing)
                    return@setOnClickListener
                }
                checking = true
                save.isEnabled = false
                status.setTextColor(muted)
                status.setText(R.string.nabd_key_checking)
                worker.execute {
                    val config = PlannerConfig(
                        ModelProvider.GEMINI.url, NabdModel.PREFERRED, value, provider = ModelProvider.GEMINI
                    )
                    val catalog = PlannerClient(config).listModels()
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        checking = false
                        save.isEnabled = true
                        if (catalog.error == PlannerError.KEY) {
                            status.setTextColor(rose)
                            status.setText(R.string.model_key_invalid)
                            return@runOnUiThread
                        }
                        if (!NabdKey.save(this@ModelSettings, value)) {
                            status.setTextColor(rose)
                            status.setText(R.string.nabd_key_failed)
                            return@runOnUiThread
                        }
                        val model = NabdModel.choose(this@ModelSettings, catalog.models)
                        ModelSession.current = NabdSession.create(this@ModelSettings, value, model)
                        finish()
                    }
                }
            }
            setContentView(page {
                header(R.string.control_name) { finish() }
                line(label(R.string.nabd_key_what, 16), 12)
                line(key, 10)
                line(label(R.string.nabd_key_where, 14), 18)
                line(save, 12)
                line(status, 10)
                line(forget, 8)
            })
        }
    }

    // Live video needs a Gemini session and nothing else from him; the key is already there.
    private fun live() {
        with(ControlViews(this)) {
            val key = NabdKey.resolved(this@ModelSettings)
            if (key == null) {
                ask()
                return
            }
            val status = label(R.string.nabd_key_checking, 16)
            setContentView(page {
                header(R.string.live_sessions) { finish() }
                line(status, 24)
            })
            worker.execute {
                val model = NabdModel.saved(this@ModelSettings) ?: NabdModel.PREFERRED
                val config = PlannerConfig(ModelProvider.GEMINI.url, model, key, provider = ModelProvider.GEMINI)
                val catalog = PlannerClient(config).listModels()
                val chosen = NabdModel.pick(catalog.models) ?: model
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (catalog.error == PlannerError.KEY) {
                        status.setTextColor(rose)
                        status.setText(R.string.model_key_invalid)
                        return@runOnUiThread
                    }
                    ModelSession.current = NabdSession.create(this@ModelSettings, key, chosen)
                    finish()
                }
            }
        }
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }
}
