// Roadmap item S-014 — Robolectric JVM tests for
// `ChallengeApprovalActivity`. Pins the DoD bullets from
// `specs/unlock-proximity/ROADMAP.md` Step S-014 verbatim:
//
//   1. `launches_over_keyguard` — boots the activity via
//      `Robolectric.buildActivity(...).create().start().resume()` and
//      asserts the package-internal `lastShowWhenLockedFlag` and
//      `lastTurnScreenOnFlag` recording fields both observe `true`
//      after `onCreate`.
//   2. `cancel_writes_denied_frame` — injects a recording
//      `CancelSink` seam on the companion object, calls
//      `activity.onCancelClicked()`, and asserts the sink received
//      exactly one call with `peerId` matching the fixture and bytes
//      equal to `DENIED_FRAME_BYTES`.
//   3. `hostname_shown_in_prompt` — reads the package-internal
//      `lastPromptText` recording field and asserts it equals
//      `"alex-desktop is requesting sudo (peer_id DD:EE:FF)"`.
//
// Journey: specs/journeys/JOURNEY-S-014-challenge-approval-activity.md
package com.sy.syauth.android.bg

import android.content.Intent
import android.os.Looper
import org.robolectric.Shadows.shadowOf
import android.content.pm.ActivityInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val FIXTURE_HOSTNAME: String = "alex-desktop"
private const val FIXTURE_PEER_ID: String = "AA:BB:CC:DD:EE:FF"
private const val FIXTURE_CHALLENGE_LEN: Int = 33
private const val EXPECTED_PROMPT_TEXT: String =
    "alex-desktop is requesting sudo (peer_id DD:EE:FF)"

private class RecordingCancelSink : CancelSink {
    val calls: MutableList<Pair<String, ByteArray>> = mutableListOf()
    override fun onCancel(peerId: String, deniedFrameBytes: ByteArray) {
        calls += peerId to deniedFrameBytes
    }
}

private fun fixtureIntent(): Intent {
    val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    return Intent(context, ChallengeApprovalActivity::class.java).apply {
        putExtra(EXTRA_PEER_ID, FIXTURE_PEER_ID)
        putExtra(EXTRA_HOSTNAME, FIXTURE_HOSTNAME)
        putExtra(EXTRA_CHALLENGE_BYTES, ByteArray(FIXTURE_CHALLENGE_LEN) { it.toByte() })
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChallengeApprovalActivityTest {

    @Before
    fun setup() {
        ChallengeApprovalActivity.biometricGate = object : BiometricGate {
            override fun cancel() = Unit
            override fun authenticate(keystoreAlias: String, challengeBytes: ByteArray, callback: BiometricGateCallback) = Unit
        }
    }

    @Test
    fun late_cancellation_cannot_close_a_newer_request_in_the_same_activity() {
        val controller = Robolectric.buildActivity(ChallengeApprovalActivity::class.java, fixtureIntent())
            .create().start().resume()
        val newer = fixtureIntent().putExtra(EXTRA_CHALLENGE_BYTES, ByteArray(FIXTURE_CHALLENGE_LEN) { (it + 10).toByte() })
        controller.newIntent(newer)
        SyauthCompanionService.cancelledApproval.value = FIXTURE_PEER_ID to ByteArray(16) { (it + 1).toByte() }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("old cancellation cannot close the new approval", !controller.get().isFinishing)
        SyauthCompanionService.cancelledApproval.value = FIXTURE_PEER_ID to ByteArray(16) { (it + 11).toByte() }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(controller.get().isFinishing)
        controller.pause().stop().destroy()
    }

    @After
    fun cleanup() {
        ChallengeApprovalActivity.resetSeams()
        SyauthCompanionService.cancelledApproval.value = null
    }

    @Test
    fun launches_over_keyguard() {
        val controller = Robolectric.buildActivity(
            ChallengeApprovalActivity::class.java,
            fixtureIntent(),
        ).create().start().resume()
        val activity = controller.get()

        assertTrue("setShowWhenLocked(true) called", activity.lastShowWhenLockedFlag)
        assertTrue("setTurnScreenOn(true) called", activity.lastTurnScreenOnFlag)
        val info = activity.packageManager.getActivityInfo(activity.componentName, 0)
        assertTrue("completed prompts are removed from Recents", info.flags and ActivityInfo.FLAG_AUTO_REMOVE_FROM_RECENTS != 0)
        assertTrue("pending prompts remain visible in Recents", info.flags and ActivityInfo.FLAG_EXCLUDE_FROM_RECENTS == 0)
        assertTrue("switching apps preserves pending prompts", info.flags and ActivityInfo.FLAG_NO_HISTORY == 0)
    }

    @Test
    fun cancel_writes_denied_frame() {
        val sink = RecordingCancelSink()
        ChallengeApprovalActivity.cancelSink = sink
        val controller = Robolectric.buildActivity(
            ChallengeApprovalActivity::class.java,
            fixtureIntent(),
        ).create().start().resume()
        val activity = controller.get()

        activity.onCancelClicked()

        assertEquals(1, sink.calls.size)
        assertEquals(FIXTURE_PEER_ID, sink.calls[0].first)
        assertArrayEquals(DENIED_FRAME_BYTES, sink.calls[0].second)
        assertTrue("activity is finishing after cancel", activity.isFinishing)
    }

    @Test
    fun hostname_shown_in_prompt() {
        val controller = Robolectric.buildActivity(
            ChallengeApprovalActivity::class.java,
            fixtureIntent(),
        ).create().start().resume()
        val activity = controller.get()

        assertEquals(EXPECTED_PROMPT_TEXT, activity.lastPromptText)
    }

    @Test
    fun signed_request_context_is_shown_in_screen_and_prompt() {
        val payload = "syauth-ctx/1\nservice=sudo\nuser=alice\ntty=/dev/pts/3\ncommand=sudo pacman -Syu".toByteArray()
        val intent = fixtureIntent().putExtra(EXTRA_CHALLENGE_BYTES, ByteArray(17) + payload)
        val activity = Robolectric.buildActivity(ChallengeApprovalActivity::class.java, intent)
            .create().start().resume().get()

        assertEquals("alex-desktop: sudo for alice\nsudo pacman -Syu\non /dev/pts/3", activity.lastPromptText)
        val info = activity.buildPromptInfoForTest()
        assertEquals("alex-desktop: sudo for alice", info.subtitle)
        assertEquals("sudo pacman -Syu\non /dev/pts/3", info.description)
        assertTrue("face approval needs an explicit tap after reading the request", info.isConfirmationRequired)
    }
}
