package com.control.os.intelligence

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.control.os.memory.AutomationRuleEntity
import com.control.os.memory.MemoryEngine
import java.util.concurrent.TimeUnit

/**
 * WorkManager-backed Automation Engine for scheduled & event-driven workflows.
 */
class AutomationEngine(
    private val context: Context?,
    private val memoryEngine: MemoryEngine?
) {
    fun scheduleOneTimeCommand(tag: String, command: String, delayMinutes: Long): Boolean {
        val ctx = context ?: return false
        val data = Data.Builder().putString("command", command).build()
        val req = OneTimeWorkRequestBuilder<ControlAutomationWorker>()
            .setInitialDelay(delayMinutes.coerceAtLeast(1), TimeUnit.MINUTES)
            .setInputData(data)
            .addTag(tag)
            .build()
        WorkManager.getInstance(ctx).enqueue(req)
        return true
    }

    fun schedulePeriodicCommand(uniqueName: String, command: String, intervalMinutes: Long): Boolean {
        val ctx = context ?: return false
        val data = Data.Builder().putString("command", command).build()
        val req = PeriodicWorkRequestBuilder<ControlAutomationWorker>(
            intervalMinutes.coerceAtLeast(15), TimeUnit.MINUTES
        ).setInputData(data).build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
            uniqueName,
            ExistingPeriodicWorkPolicy.UPDATE,
            req
        )
        return true
    }

    fun cancelScheduled(uniqueName: String) {
        val ctx = context ?: return
        WorkManager.getInstance(ctx).cancelUniqueWork(uniqueName)
    }

    fun matchingRulesForTrigger(triggerType: String): List<AutomationRuleEntity> =
        memoryEngine?.listAutomationRules().orEmpty()
            .filter { it.enabled && it.triggerType.equals(triggerType, ignoreCase = true) }
}

class ControlAutomationWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val command = inputData.getString("command") ?: return Result.success()
        onScheduledCommand?.invoke(command)
        return Result.success()
    }

    companion object {
        @Volatile
        var onScheduledCommand: (suspend (String) -> Unit)? = null
    }
}
