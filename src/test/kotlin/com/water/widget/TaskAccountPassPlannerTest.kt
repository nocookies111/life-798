package com.water.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskAccountPassPlannerTest {
    private val mission = PlannedMission("ad", "浏览", 10, 5, TaskPlatform.MAIN)
    private val key = TaskMissionKey(TaskPlatform.MAIN, "ad")

    private fun decide(count: Int, pass: Int = 1, limit: Int = 5) =
        TaskAccountPassPlanner.decideNextPass(
            completedPass = pass,
            beforeCounts = mapOf(key to 0),
            afterMissions = listOf(mission.copy(limit = limit)),
            afterMainCounts = mapOf("ad" to count),
            afterAppCounts = emptyMap(),
            summary = TaskPassExecutionSummary(setOf(key), emptySet()),
            existingBlockedKeys = emptySet()
        )

    @Test fun allCompletedTakesPriorityOverPassLimit() {
        val result = decide(5, pass = TaskAccountPassPlanner.MAX_PASSES)
        assertFalse(result.shouldContinue)
        assertEquals(TaskPassStopReason.ALL_COMPLETED, result.stopReason)
        assertEquals(0, result.unfinishedCount)
        assertTrue(result.nextWork.isEmpty())
    }

    @Test fun partialProgressSchedulesOnlyRemainingRounds() {
        val result = decide(2)
        assertTrue(result.shouldContinue)
        assertNull(result.stopReason)
        assertEquals(3, result.unfinishedCount)
        assertEquals(3, result.nextWork.size)
        assertTrue(result.blockedKeys.isEmpty())
    }

    @Test fun passSizeDoesNotTruncateUnfinishedCount() {
        val result = decide(30, limit = 65)
        assertTrue(result.shouldContinue)
        assertEquals(35, result.unfinishedCount)
        assertEquals(30, result.nextWork.size)
    }

    @Test fun noCreditStopsResubmission() {
        val result = decide(0)
        assertFalse(result.shouldContinue)
        assertEquals(TaskPassStopReason.STALLED_OR_BLOCKED, result.stopReason)
        assertEquals(setOf(key), result.blockedKeys)
        assertEquals(5, result.unfinishedCount)
        assertTrue(result.nextWork.isEmpty())
    }

    @Test fun permanentFailureOverridesProgressAndPreservesEarlierBlocks() {
        val previous = TaskMissionKey(TaskPlatform.APP, "old")
        val result = TaskAccountPassPlanner.decideNextPass(
            completedPass = 2,
            beforeCounts = mapOf(key to 0),
            afterMissions = listOf(
                mission,
                mission.copy(platform = TaskPlatform.APP, refId = "old"),
                mission.copy(refId = "next", limit = 1)
            ),
            afterMainCounts = mapOf("ad" to 1),
            afterAppCounts = emptyMap(),
            summary = TaskPassExecutionSummary(setOf(key), setOf(key)),
            existingBlockedKeys = setOf(previous)
        )
        assertTrue(result.shouldContinue)
        assertEquals(setOf(previous, key), result.blockedKeys)
        assertEquals(10, result.unfinishedCount)
        assertEquals("next", result.nextWork.single().refId)
    }

    @Test fun fourthPassStopsDespiteProgress() {
        val result = decide(2, pass = 4)
        assertFalse(result.shouldContinue)
        assertEquals(TaskPassStopReason.MAX_PASSES_REACHED, result.stopReason)
        assertEquals(3, result.unfinishedCount)
        assertTrue(result.nextWork.isEmpty())
    }

    @Test fun platformCountsAndBlocksAreIndependentForSameRefId() {
        val missions = listOf(mission, mission.copy(platform = TaskPlatform.APP))
        val appKey = TaskMissionKey(TaskPlatform.APP, "ad")
        val main = mapOf("ad" to 4)
        val app = mapOf("ad" to 2)
        assertEquals(
            mapOf(key to 4, appKey to 2),
            TaskAccountPassPlanner.countByKey(missions, main, app)
        )
        val work = TaskAccountPassPlanner.buildRunnableWork(missions, main, app)
        assertEquals(listOf(TaskPlatform.MAIN) + List(3) { TaskPlatform.APP }, work.map { it.platform })
        assertEquals(work.drop(1), TaskAccountPassPlanner.buildRunnableWork(missions, main, app, setOf(key)))
    }
}
