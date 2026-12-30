package dev.freedive

import android.content.Context
import android.os.Build
import androidx.core.content.edit

internal var Context.classicPlanner: Boolean
    get() = getSharedPreferences("control_options", Context.MODE_PRIVATE).getBoolean("classic_planner", false)
    set(value) {
        if (value != classicPlanner) ModelSession.current?.let { ControlService.connected?.revokeSession(it) }
        getSharedPreferences("control_options", Context.MODE_PRIVATE).edit { putBoolean("classic_planner", value) }
    }

internal var Context.followUpVoiceEnabled: Boolean
    get() = getSharedPreferences("control_options", Context.MODE_PRIVATE).getBoolean("follow_up_voice", false)
    set(value) {
        if (value) earlyPlanning = false
        getSharedPreferences("control_options", Context.MODE_PRIVATE).edit { putBoolean("follow_up_voice", value) }
    }

internal val PlannerConfig.supportsVision: Boolean
    get() = Build.VERSION.SDK_INT >= 34 && isValid && imageSupport != ImageSupport.UNSUPPORTED

internal val PlannerConfig.isRealtime: Boolean
    get() = isValid && account == null && provider.isRealtime(model)

internal val PlannerConfig.supportsLiveVideo: Boolean
    get() = (provider == ModelProvider.OPENAI || provider == ModelProvider.GEMINI) &&
        account == null && isValid && !isRealtime

// A key on Gemini can predict while he is still speaking; the account route is OpenAI's.
internal val PlannerConfig.supportsEarlyPlanning: Boolean
    get() = isValid && when (provider) {
        ModelProvider.CHATGPT -> account != null
        ModelProvider.GEMINI -> account == null && token.isNotEmpty()
        else -> false
    }

// A different account can use the same model ID. Keep consent in this session.
internal enum class ScreenAccess { GOAL, CONTROLS, IMAGES }

internal var Context.agentScreenAccess: Boolean
    get() = (ModelSession.current?.access ?: ScreenAccess.GOAL) != ScreenAccess.GOAL
    set(value) {
        val session = ModelSession.current ?: return
        session.access = if (value) ScreenAccess.CONTROLS else ScreenAccess.GOAL
        // Screen access is the switch that makes a prediction possible at all, and he wants it on.
        if (value) session.earlyPlanning = planWhileListening && !followUpVoiceEnabled
        if (!value) {
            session.earlyPlanning = false
            session.live = false
            session.cancelRealtime()
        }
    }

internal var Context.planWhileListening: Boolean
    get() = getSharedPreferences("control_options", Context.MODE_PRIVATE)
        .getBoolean("plan_while_listening", true)
    set(value) {
        getSharedPreferences("control_options", Context.MODE_PRIVATE).edit { putBoolean("plan_while_listening", value) }
    }

internal var Context.earlyPlanning: Boolean
    get() = ModelSession.current?.earlyPlanning == true && quickNavigation
    set(value) {
        planWhileListening = value
        ModelSession.current?.earlyPlanning = value && quickNavigation && !followUpVoiceEnabled
    }

internal var Context.agentLive: Boolean
    get() = ModelSession.current?.let { it.live && it.access != ScreenAccess.GOAL && it.config.isRealtime } == true
    set(value) {
        val session = ModelSession.current ?: return
        if (!value && session.live) session.cancelRealtime()
        session.live = value && session.access != ScreenAccess.GOAL && session.config.isRealtime
    }

internal var Context.agentVision: Boolean
    get() = ModelSession.current?.access == ScreenAccess.IMAGES
    set(value) {
        val session = ModelSession.current ?: return
        if (session.access == ScreenAccess.GOAL) return
        if (!value && session.access == ScreenAccess.IMAGES) session.cancelRealtime()
        session.access = if (value && session.config.supportsVision) ScreenAccess.IMAGES else ScreenAccess.CONTROLS
    }
