package com.water.widget

data class TaskMissionKey(val platform: TaskPlatform, val refId: String)

data class TaskPassExecutionSummary(
    val attemptedKeys: Set<TaskMissionKey>,
    val permanentlyFailedKeys: Set<TaskMissionKey>
)

enum class TaskPassStopReason { ALL_COMPLETED, STALLED_OR_BLOCKED, MAX_PASSES_REACHED }

data class TaskFollowUpDecision(
    val shouldContinue: Boolean,
    val nextWork: List<MissionWorkItem>,
    val blockedKeys: Set<TaskMissionKey>,
    val unfinishedCount: Int,
    val stopReason: TaskPassStopReason?
)

object TaskAccountPassPlanner {
    const val MAX_PASSES = 4

    fun countByKey(
        missions: List<PlannedMission>,
        mainCounts: Map<String, Int>,
        appCounts: Map<String, Int>
    ): Map<TaskMissionKey, Int> = missions.associate { mission ->
        val counts = if (mission.platform == TaskPlatform.MAIN) mainCounts else appCounts
        TaskMissionKey(mission.platform, mission.refId) to (counts[mission.refId] ?: 0)
    }

    fun buildRunnableWork(
        missions: List<PlannedMission>,
        mainCounts: Map<String, Int>,
        appCounts: Map<String, Int>,
        blockedKeys: Set<TaskMissionKey> = emptySet(),
        maxItems: Int = 30
    ): List<MissionWorkItem> {
        val work = mutableListOf<MissionWorkItem>()
        // buildWork 只按 refId 查次数，逐项委托以隔离不同平台的同名任务。
        for (mission in missions) {
            if (work.size >= maxItems) break
            if (TaskMissionKey(mission.platform, mission.refId) in blockedKeys) continue
            val counts = if (mission.platform == TaskPlatform.MAIN) mainCounts else appCounts
            work += TaskMissionPlanner.buildWork(listOf(mission), counts, maxItems - work.size)
        }
        return work
    }

    fun decideNextPass(
        completedPass: Int,
        beforeCounts: Map<TaskMissionKey, Int>,
        afterMissions: List<PlannedMission>,
        afterMainCounts: Map<String, Int>,
        afterAppCounts: Map<String, Int>,
        summary: TaskPassExecutionSummary,
        existingBlockedKeys: Set<TaskMissionKey>,
        maxPasses: Int = MAX_PASSES,
        maxItemsPerPass: Int = 30
    ): TaskFollowUpDecision {
        val afterCounts = countByKey(afterMissions, afterMainCounts, afterAppCounts)
        val stalledKeys = summary.attemptedKeys.filter { key ->
            (afterCounts[key] ?: 0) <= (beforeCounts[key] ?: 0)
        }
        val updatedBlocked = existingBlockedKeys + summary.permanentlyFailedKeys + stalledKeys
        val unfinishedCount = buildRunnableWork(
            afterMissions, afterMainCounts, afterAppCounts, maxItems = Int.MAX_VALUE
        ).size
        fun stop(reason: TaskPassStopReason) =
            TaskFollowUpDecision(false, emptyList(), updatedBlocked, unfinishedCount, reason)

        if (unfinishedCount == 0) return stop(TaskPassStopReason.ALL_COMPLETED)
        val nextWork = buildRunnableWork(
            afterMissions, afterMainCounts, afterAppCounts, updatedBlocked, maxItemsPerPass
        )
        if (nextWork.isEmpty()) return stop(TaskPassStopReason.STALLED_OR_BLOCKED)
        if (completedPass >= maxPasses) return stop(TaskPassStopReason.MAX_PASSES_REACHED)
        return TaskFollowUpDecision(true, nextWork, updatedBlocked, unfinishedCount, null)
    }
}
