package com.foxhole.guard.router

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouterUpdateNoticePolicyTest {
    private val pair = "pair-" + "4".repeat(32)
    private val status = parseRouterUpdateStatus(UpdateDocuments.status())
    private val now = requireNotNull(status.lastCheckedAtUnixMs)

    @Test fun notificationRequiresIdleManualVerifiedCandidateFromThisRouter() {
        val target = requireNotNull(status.noticeTarget(pair, now))
        assertEquals(status.routerId, target.routerId)
        assertEquals(pair, target.pairingId)
        assertEquals(status.availableVersion, target.version)
        for (unavailable in listOf(
            status.copy(busy = true),
            status.copy(supported = false),
            status.copy(autoUpdate = status.autoUpdate.copy(enabled = true)),
            status.copy(lastCheckedAtUnixMs = null),
            status.copy(lastCheckedAtUnixMs = 0),
            status.copy(lastCheckedAtUnixMs = now + 1),
            status.copy(availability = RouterUpdateAvailability.CURRENT),
            status.copy(failureReason = RouterUpdateFailureReason.NO_SPACE)
        ))
            assertNull(unavailable.noticeTarget(pair, now))
        assertNull(status.noticeTarget(pair, now + ROUTER_UPDATE_DAY))
        assertNotEquals(target, status.copy(coreCohortSha256 = "a".repeat(64)).noticeTarget(pair, now))
    }

    @Test fun backgroundCheckIsBoundedEvenAfterFailureOrClockChange() {
        val later = now + ROUTER_UPDATE_DAY
        assertTrue(status.shouldCheckForNotice(later, 0))
        assertFalse(status.shouldCheckForNotice(now, 0))
        assertFalse(status.shouldCheckForNotice(later, later - 1))
        assertFalse(status.shouldCheckForNotice(later, later + 1))
        assertFalse(status.copy(deviceDownloadRequired = true).shouldCheckForNotice(later, 0))
        assertFalse(status.copy(autoUpdate = status.autoUpdate.copy(enabled = true)).shouldCheckForNotice(later, 0))
    }

    @Test fun installedVersionAndEntireModuleInventoryMustMatchTheConfirmedSucceededApply() {
        val plan = parseRouterUpdatePlan(UpdateDocuments.plan(), status)
        val job = parseRouterUpdateJob(UpdateDocuments.job(state = "SUCCEEDED"), status.routerId)
        val ref = RouterUpdateJobRef(
            job.jobId,
            plan.planId,
            RouterUpdateOperation.APPLY,
            job.progress.state,
            job.progress.step,
            100
        )
        val installed = status.copy(
            availability = RouterUpdateAvailability.NOT_CHECKED,
            currentVersion = plan.toVersion,
            availableVersion = null,
            lastOwnJob = ref
        )
        val observed = RouterUpdateControlState(
            true,
            installed,
            job = job,
            confirmedPlan = plan,
            expectedInventoryHash = status.installedModules.inventoryHash(plan.expectedModules())
        )
        assertTrue(observed.applied)
        assertTrue(
            observed.copy(
                status = installed.copy(
                    availability = RouterUpdateAvailability.CURRENT,
                    availableVersion = plan.toVersion
                )
            ).applied
        )
        assertFalse(observed.copy(confirmedPlan = null).applied)
        assertFalse(
            observed.copy(
                status = installed.copy(lastOwnJob = ref.copy(jobId = "update-job-" + "b".repeat(32)))
            ).applied
        )
        assertFalse(
            observed.copy(job = job.copy(progress = job.progress.copy(operation = RouterUpdateOperation.CHECK))).applied
        )
        assertFalse(observed.copy(status = installed.copy(currentVersion = plan.fromVersion)).applied)
        assertFalse(observed.copy(status = installed.copy(installedModules = emptyList())).applied)
        assertFalse(observed.copy(status = installed.copy(routerId = "b".repeat(64))).applied)
        assertFalse(observed.copy(status = installed.copy(revision = job.revision - 1)).applied)
        assertFalse(observed.copy(reconnecting = true).applied)
    }

    @Test fun moduleOnlyApplyRequiresTheInstalledTargetModuleEvenWhenTheBaseVersionIsUnchanged() {
        val before = status.copy(availableVersion = status.currentVersion)
        val plan = parseRouterUpdatePlan(UpdateDocuments.plan(baseChange = false), before)
        val change = plan.expectedModules().single()
        val expected = before.installedModules.inventoryHash(plan.expectedModules())
        assertNotEquals(expected, before.installedModules.inventoryHash())
        assertEquals(expected, before.installedModules.map { it.copy(version = change.toVersion) }.inventoryHash())
        assertNotEquals(
            expected,
            before.installedModules.map {
                it.copy(version = change.toVersion, storage = RouterEngineStorage.RAM)
            }.inventoryHash()
        )
    }
}
