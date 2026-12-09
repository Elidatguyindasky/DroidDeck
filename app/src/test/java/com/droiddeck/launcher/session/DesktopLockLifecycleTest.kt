package com.droiddeck.launcher.session

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import com.droiddeck.launcher.input.SecondScreenMode
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class DesktopLockLifecycleTest {
    @Test fun invalidDesktopMetadataStillRequiresApproval() {
        for ((ui, url) in listOf("desktop" to "https://example.org", "bad-ui" to "", "" to "")) {
            assertTrue(DesktopLock.requiresUnlock(true, SessionService.MODE_DESKTOP, ui))
            assertNull(DesktopLock.handoff(SessionService.MODE_DESKTOP, ui, url))
        }
        assertFalse(DesktopLock.requiresUnlock(false, SessionService.MODE_DESKTOP, "desktop"))
        assertFalse(DesktopLock.requiresUnlock(true, SessionService.MODE_STEAM, "bigpicture"))
        assertNotNull(DesktopLock.handoff(SessionService.MODE_STEAM, "desktop", "steam://open/main"))
    }

    @Test fun handoffRetainsSourceAndIsConsumed() {
        val request = DesktopLock.Handoff(SessionService.MODE_DESKTOP, "desktop", "", "original")
        val intent = request.put(Intent())
        assertEquals(request, DesktopLock.handoff(intent))
        assertNull(DesktopLock.handoff(intent))
        assertTrue(DesktopLock.currentSession("original", "original", true))
        assertFalse(DesktopLock.currentSession("original", "replacement", true))
        assertFalse(DesktopLock.currentSession("original", "original", false))
        assertFalse(DesktopLock.currentSession(null, null, true))
    }

    @Test fun handoffsNotIssuedInThisProcessAreIgnored() {
        val forged = Intent()
            .putExtra(DesktopLock.EXTRA_UNLOCK_MODE, SessionService.MODE_STEAM)
            .putExtra(DesktopLock.EXTRA_UNLOCK_UI, "desktop")
            .putExtra(DesktopLock.EXTRA_UNLOCK_URL, "steam://open/main")
        assertNull(DesktopLock.handoff(forged))
        val issued = DesktopLock.Handoff(SessionService.MODE_STEAM, "desktop", "steam://open/main").put(Intent())
        val replayed = Intent(issued)
        assertNotNull(DesktopLock.handoff(issued))
        assertNull(DesktopLock.handoff(replayed))
    }

    @Test fun parkedRestoreIsReturnedOnceWithItsProgram() {
        val launch = Intent().putExtra(SessionService.EXTRA_MODE, SessionService.MODE_RUN)
            .putExtra(SessionService.EXTRA_PROGRAM, com.droiddeck.launcher.runtime.FlatpakManager.LAUNCHER)
            .putExtra(SessionService.EXTRA_PROGRAM_ARGS, arrayOf("org.example.App"))
        val marked = DesktopLock.park(launch, Intent())
        val copy = Intent(marked)
        val restored = DesktopLock.unpark(marked)
        assertEquals(listOf("org.example.App"), restored?.getStringArrayExtra(SessionService.EXTRA_PROGRAM_ARGS)?.toList())
        assertNull(DesktopLock.unpark(copy))
        assertNull(DesktopLock.unpark(Intent()))
    }

    @Test fun protectedLaunchesCoverDesktopAndUserAppsOnly() {
        val run = SessionService.MODE_RUN
        assertTrue(DesktopLock.protectedLaunch(true, SessionService.MODE_DESKTOP, null, null))
        assertTrue(DesktopLock.protectedLaunch(true, SessionService.MODE_STEAM, "desktop", null))
        assertTrue(DesktopLock.protectedLaunch(true, run, null, com.droiddeck.launcher.runtime.FlatpakManager.LAUNCHER))
        assertTrue(DesktopLock.protectedLaunch(true, run, null, com.droiddeck.launcher.runtime.UserApps.SCRIPT_LAUNCHER))
        assertTrue(DesktopLock.protectedLaunch(true, run, null, com.droiddeck.launcher.runtime.AppImageManager.LAUNCHER))
        assertFalse(DesktopLock.protectedLaunch(true, run, null, "/usr/bin/retroarch"))
        assertFalse(DesktopLock.protectedLaunch(true, SessionService.MODE_STEAM, null, null))
        assertFalse(DesktopLock.protectedLaunch(false, run, null, com.droiddeck.launcher.runtime.FlatpakManager.LAUNCHER))
    }

    @Test fun handoffCarriesItsApprovalRequest() {
        val intent = DesktopLock.Handoff(SessionService.MODE_DESKTOP, "desktop", "", request = "patch").put(Intent())
        assertEquals("patch", DesktopLock.handoff(intent)?.request)
        assertFalse(intent.hasExtra(DesktopLock.EXTRA_UNLOCK_REQUEST))
    }

    @Test fun listenersHearTheLockTurnOnAndOff() {
        val context = RuntimeEnvironment.getApplication()
        val heard = mutableListOf<Boolean>()
        val listener = { heard.add(DesktopLock.enabled(context)); Unit }
        DesktopLock.addListener(listener)
        try {
            assertTrue(DesktopLock.set(context, "2468"))
            assertTrue(DesktopLock.clear(context, "2468"))
        } finally {
            DesktopLock.removeListener(listener)
        }
        assertEquals(listOf(true, false), heard)
    }

    @Test fun unavailableDesktopFallsBackWithoutChangingSavedChoice() {
        val remembered = SecondScreenMode.DESKTOP.id
        assertEquals(SecondScreenMode.MENU, SecondScreenMode.opening(remembered, true, bottomDesktop = false))
        assertEquals(SecondScreenMode.MENU, SecondScreenMode.opening(remembered, false, bottomDesktop = false))
        assertEquals(SecondScreenMode.DESKTOP, SecondScreenMode.opening(remembered, true, bottomDesktop = true))
        assertEquals(SecondScreenMode.TERMINAL, SecondScreenMode.opening("terminal", true, bottomDesktop = false))
    }

    @Test fun failedWritesKeepLastSavedCredentialsAndSuccessfulClearDisablesLock() {
        val base = RuntimeEnvironment.getApplication() as Context
        val real = base.getSharedPreferences("desktop-lock-test-${System.nanoTime()}", Context.MODE_PRIVATE)
        var fail = false
        val preferences = object : SharedPreferences by real {
            override fun edit(): SharedPreferences.Editor {
                val editor = real.edit()
                return object : SharedPreferences.Editor by editor {
                    override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                        editor.putString(key, value)
                        return this
                    }
                    override fun commit(): Boolean {
                        val written = editor.commit()
                        return written && !fail
                    }
                }
            }
        }
        val context = object : ContextWrapper(base) {
            override fun getSharedPreferences(name: String, mode: Int) = preferences
        }
        assertFalse(DesktopLock.enabled(context))
        assertTrue(DesktopLock.set(context, "2468"))
        assertFalse(DesktopLock.clear(context, "1234"))
        fail = true
        assertThrows(java.io.IOException::class.java) { DesktopLock.clear(context, "2468") }
        assertTrue(DesktopLock.enabled(context))
        assertTrue(DesktopLock.matches(context, "2468"))
        assertThrows(java.io.IOException::class.java) { DesktopLock.set(context, "1357") }
        assertTrue(DesktopLock.matches(context, "2468"))
        assertFalse(DesktopLock.matches(context, "1357"))
        fail = false
        assertTrue(DesktopLock.clear(context, "2468"))
        assertFalse(DesktopLock.enabled(context))
        assertFalse(DesktopLock.matches(context, "2468"))
    }
}
