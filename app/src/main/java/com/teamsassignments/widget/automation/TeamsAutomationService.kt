package com.teamsassignments.widget.automation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import com.teamsassignments.widget.automation.AndroidTeamsDevice.TeamsView
import com.teamsassignments.widget.data.Assignment
import com.teamsassignments.widget.data.AssignmentStore
import com.teamsassignments.widget.data.DueDateParser
import com.teamsassignments.widget.data.SyncLog
import com.teamsassignments.widget.data.SyncStatus
import com.teamsassignments.widget.widget.WidgetUpdater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Clock

/**
 * Drives Teams for the widget. It only receives events from Teams at all (see
 * `res/xml/automation_service_config.xml`). While a run is in progress they pace the run; the
 * rest of the time they only prompt a look at Teams, which reads Assignments when that's what
 * the user has open and presses nothing (see [TeamsObserver]).
 */
class TeamsAutomationService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    @Volatile
    private var cancelRequested = false

    private lateinit var device: AndroidTeamsDevice
    private lateinit var banner: OverlayBanner
    private lateinit var portrait: PortraitLock
    private lateinit var touch: TouchLock
    private lateinit var dumper: ScreenDumper
    private val store by lazy { AssignmentStore.get(this) }
    private val log by lazy { SyncLog.get(this) }

    /** Only used on the main thread, like everything below it. */
    private val observer = TeamsObserver()
    private var watching: Job? = null
    private var teamsChanged = false

    /** Whether Teams has opened another screen since the last look. */
    private var teamsScreenChanged = false
    private val pacer = LookPacer()

    val isBusy: Boolean get() = job?.isActive == true
    val isDumperArmed: Boolean get() = ::dumper.isInitialized && dumper.isArmed

    override fun onServiceConnected() {
        super.onServiceConnected()
        touch = TouchLock(this, log::add, cancelBounds = { banner.actionBounds() }, pressCancel = { banner.pressAction(it) }, onCancel = { banner.clickAction() })
        device = AndroidTeamsDevice(this, touch)
        banner = OverlayBanner(this)
        portrait = PortraitLock(this, log::add)
        dumper = ScreenDumper(this, device, log, scope)
        instance = this
        _connected.value = true
        log.add("Service connected")
        scope.launch {
            // A run can't survive the service being unbound, so a Running status here is stale.
            if (store.state.value.status is SyncStatus.Running) store.markFailed(AssignmentStore.INTERRUPTED)
            WidgetUpdater.update(this@TeamsAutomationService)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (isBusy) {
            device.onEvent()
        } else {
            teamsChanged = true
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) teamsScreenChanged = true
            if (watching?.isActive != true) watching = scope.launch { watchTeams() }
        }
    }

    override fun onInterrupt() = Unit

    /** The touchscreen, only while [TouchLock] holds it. */
    override fun onMotionEvent(event: MotionEvent) = touch.onMotionEvent(event)

    override fun onUnbind(intent: Intent?): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        scope.cancel()
        super.onDestroy()
    }

    private fun disconnect() {
        if (instance !== this) return
        instance = null
        _connected.value = false
        cancelRequested = true
        job?.cancel()
        stopWatching()
        if (::banner.isInitialized) banner.hide()
        if (::portrait.isInitialized) portrait.release()
        if (::touch.isInitialized) touch.release()
        if (::dumper.isInitialized) dumper.disarm()
        log.add("Service disconnected")
        // The widget shows "finish setup" once the service is off. This scope is ending, so use another.
        CoroutineScope(Dispatchers.Default).launch { WidgetUpdater.update(applicationContext) }
    }

    /**
     * Starts a sync unless one is already running. [full] rereads every assignment's details; an
     * [automatic] one, which the user didn't just ask for, rereads them less often (see
     * [SyncStateMachine.MANUAL_DETAIL_REUSE_MS]). Afterwards Teams is closed and the phone goes
     * back to where it was (see [LeaveTeams]): to [returnTo] if given, the home screen if
     * [fromHome] (the widget's ↻, whose own invisible screen is in front as this is called),
     * otherwise the app in front now; and if that is Teams, Teams stays on Assignments.
     */
    fun startSync(full: Boolean = false, returnTo: Intent? = null, automatic: Boolean = false, fromHome: Boolean = false): Boolean {
        if (isBusy) return false
        cancelRequested = false
        dumper.disarm()
        stopWatching()
        val origin = when {
            returnTo != null -> Origin.App(packageName, appLabel(packageName)) { reopen(returnTo) }
            fromHome -> Origin.Home
            else -> originOf(device.appPackage())
        }
        job = scope.launch {
            whileDriving { runSync(full, origin, automatic) }
            lookAfterwards()
        }
        return true
    }

    private fun originOf(app: String?): Origin = when (app) {
        null, homePackage() -> Origin.Home
        TeamsSelectors.TEAMS_PACKAGE -> Origin.Teams
        else -> Origin.App(app, appLabel(app)) { packageManager.getLaunchIntentForPackage(app)?.let(::reopen) ?: false }
    }

    /** The name an app goes by on its Recents card; needs the `<queries>` entries in the manifest. */
    private fun appLabel(app: String): String? = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(app, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun homePackage(): String? =
        packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName

    private fun reopen(intent: Intent): Boolean = try {
        startActivity(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    }

    /** Opens the saved assignment with [key] in Teams. False if busy or unknown. */
    fun openAssignment(key: String): Boolean {
        if (isBusy) return false
        val target = store.state.value.assignments.firstOrNull { it.key == key } ?: return false
        cancelRequested = false
        dumper.disarm()
        stopWatching()
        job = scope.launch {
            banner.show("Opening assignment…", "Cancel", showSpinner = true) { cancelRequested = true }
            val navigate = NavigateStateMachine(
                device = device,
                now = SystemClock::elapsedRealtime,
                log = log::add,
                isCancelled = { cancelRequested },
            )
            // A reason worth showing for not finding it, which the user can put right.
            var stopped: String? = null
            val opened = try {
                holdScreen()
                // Off the main thread: every step reads Teams' whole accessibility tree over IPC.
                withContext(Dispatchers.Default) { navigate.run(target, store.state.value.assignments) }
            } catch (e: SyncAbort) {
                log.add("Opening stopped: ${e.reason}")
                if (e.reason == SyncAbort.NARROWED) stopped = e.reason
                if (e.byUser) null else false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A row tap must never take the app down (and the sync service with it).
                Log.e(SyncLog.TAG, "Opening an assignment crashed", e)
                log.add("Opening crashed: $e")
                false
            } finally {
                releaseScreen()
                withContext(NonCancellable) {
                    banner.hide()
                    log.persist()
                }
            }
            if (opened == false && navigate.notListed) {
                // Both open tabs read in full, and it's on neither: as a sync would, drop it. Not
                // remembered as handed in, so were that wrong, the next look at its list restores it.
                store.markHandedIn(target.key, remembered = false)
                log.add("\"${target.title}\" taken as handed in")
                log.persist()
                WidgetUpdater.update(this@TeamsAutomationService)
                banner.showMessage("Taken as handed in: “${target.title}” is on neither Forthcoming nor Past due")
            } else if (opened == false) {
                banner.showMessage(stopped?.let { "Couldn't open “${target.title}”: $it" } ?: "Couldn't find “${target.title}” in Teams")
            }
            lookAfterwards()
        }
        return true
    }

    /**
     * Hands in the saved assignment with [key] on Teams. Only called once the user has confirmed
     * on the widget (see `ui/HandInActivity`). False if busy or unknown.
     */
    fun handIn(key: String): Boolean {
        if (isBusy) return false
        val target = store.state.value.assignments.firstOrNull { it.key == key } ?: return false
        cancelRequested = false
        dumper.disarm()
        stopWatching()
        job = scope.launch {
            whileDriving { runHandIn(target) }
            lookAfterwards()
        }
        return true
    }

    /**
     * Runs [block] with the screen held while the service drives Teams (see [holdScreen]): the
     * whole of a sync, leaving Teams included, or of a hand-in.
     */
    private suspend fun whileDriving(block: suspend () -> Unit) {
        try {
            holdScreen()
            block()
        } finally {
            releaseScreen()
        }
    }

    /**
     * The screen in portrait ([PortraitLock]), then touches kept off all but the pill's Cancel
     * ([TouchLock]): while it turns nothing is tapped yet, so a finger is no harm, and Cancel may
     * not show yet. Runs never nest (each start is refused while [isBusy]), so one release ends it.
     */
    private suspend fun holdScreen() {
        portrait.lock()
        touch.lock()
    }

    private fun releaseScreen() {
        portrait.release()
        touch.release()
    }

    fun armDumper() {
        if (!isBusy) dumper.arm()
    }

    fun disarmDumper() = dumper.disarm()

    private suspend fun runSync(full: Boolean, origin: Origin, automatic: Boolean) {
        log.add(
            when {
                full -> "── Full sync ──"
                automatic -> "── Automatic sync ──"
                else -> "── Sync ──"
            },
        )
        banner.show("Syncing assignments…", "Cancel", showSpinner = true) { cancelRequested = true }
        store.markRunning(0, 0)
        WidgetUpdater.update(this)

        // Leave Teams afterwards, unless the user has already gone to another app.
        var leaveTeams = true
        try {
            val machine = SyncStateMachine(
                device = device,
                parser = DueDateParser(Clock.systemDefaultZone()),
                wallClock = System::currentTimeMillis,
                onProgress = { done, total ->
                    withContext(Dispatchers.Main.immediate) { banner.update("Syncing assignments $done/$total") }
                    store.markRunning(done, total)
                    WidgetUpdater.update(this)
                },
                now = SystemClock::elapsedRealtime,
                log = log::add,
                isCancelled = { cancelRequested },
                detailReuseMs = if (automatic) SyncStateMachine.DETAIL_REUSE_MS else SyncStateMachine.MANUAL_DETAIL_REUSE_MS,
            )
            // Off the main thread: every step reads Teams' whole accessibility tree over IPC.
            val result = withContext(Dispatchers.Default) { machine.run(store.state.value.assignments, full) }
            store.saveSuccess(result)
            log.add("Saved ${result.size} assignments")
        } catch (e: SyncAbort) {
            log.add("Sync stopped: ${e.reason}")
            if (e.byUser) {
                store.markStopped(cancelled = e.reason == SyncAbort.CANCELLED)
            } else {
                dumper.saveFailureDump()
                store.markFailed(e.reason)
            }
            if (e.reason == SyncAbort.LEFT_TEAMS) leaveTeams = false
        } catch (e: CancellationException) {
            withContext(NonCancellable) { store.markFailed(AssignmentStore.INTERRUPTED) }
            throw e
        } catch (e: Exception) {
            Log.e(SyncLog.TAG, "Sync crashed", e)
            log.add("Sync crashed: $e")
            dumper.saveFailureDump() // the failures most in need of a capture
            store.markFailed("Unexpected error")
        } finally {
            withContext(NonCancellable) {
                banner.hide()
                log.persist()
                WidgetUpdater.update(this@TeamsAutomationService)
            }
        }
        if (leaveTeams && device.foregroundPackage() == TeamsSelectors.TEAMS_PACKAGE) {
            val teamsLabel = appLabel(TeamsSelectors.TEAMS_PACKAGE) ?: TeamsSelectors.TEAMS_LABEL
            val leave = LeaveTeams(device, SystemClock::elapsedRealtime, log::add, teamsLabel, homePackage())
            try {
                // Off the main thread: each look at Recents reads its whole tree over IPC.
                withContext(Dispatchers.Default) { leave.run(origin) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(SyncLog.TAG, "Leaving Teams crashed", e)
                log.add("Leaving Teams crashed: $e")
                device.home()
            } finally {
                withContext(NonCancellable) { log.persist() }
            }
        }
    }

    /**
     * The messages lead with the outcome, and go on the pill ([OverlayBanner.showMessage]): from
     * here, in the background, a toast would be dropped.
     */
    private suspend fun runHandIn(target: Assignment) {
        log.add("── Hand in ──")
        banner.show("Handing in…", "Cancel", showSpinner = true) { cancelRequested = true }
        val name = "“${target.title}”"
        var pressed = false
        var backToWidget = false
        val message = try {
            // Off the main thread: every step reads Teams' whole accessibility tree over IPC.
            val result = withContext(Dispatchers.Default) {
                HandInStateMachine(
                    device = device,
                    now = SystemClock::elapsedRealtime,
                    log = log::add,
                    isCancelled = { cancelRequested },
                    onPressing = {
                        // On the main thread, where Cancel is handled: either it was tapped already, or
                        // the pill loses its button now, and nothing can call the hand-in off after.
                        withContext(Dispatchers.Main.immediate) {
                            if (cancelRequested) {
                                false
                            } else {
                                pressed = true
                                banner.show("Handing in…", "", showSpinner = true) {}
                                true
                            }
                        }
                    },
                ).run(target, store.state.value.assignments)
            }
            log.add("Hand-in result: $result")
            when (result) {
                HandInResult.HandedIn, HandInResult.AlreadyHandedIn -> {
                    store.markHandedIn(target.key)
                    backToWidget = true
                    if (result == HandInResult.HandedIn) "Handed in $name" else "$name was already handed in"
                }
                // Both open tabs read in full, and it's on neither: as a sync would, drop it. Not
                // remembered as handed in, so were that wrong, the next look at its list restores it.
                HandInResult.NotListed -> {
                    store.markHandedIn(target.key, remembered = false)
                    backToWidget = true
                    "Nothing pressed: $name is on neither Forthcoming nor Past due, so it's taken as handed in."
                }
                // It couldn't all be read in full; a sync (↻) settles it.
                HandInResult.NotFound -> "Nothing handed in: couldn't find $name on Teams' Forthcoming or Past due list. ↻ updates the widget."
                HandInResult.Mismatch -> {
                    dumper.saveFailureDump()
                    "Nothing handed in: the screen Teams opened wasn't exactly $name."
                }
                HandInResult.NoButton -> {
                    dumper.saveFailureDump()
                    "Nothing handed in: Teams showed no Hand in button for $name."
                }
                HandInResult.Unconfirmed -> {
                    dumper.saveFailureDump()
                    "Hand in pressed, but Teams didn't confirm it. Check $name in Teams."
                }
            }
        } catch (e: SyncAbort) {
            // Every abort comes before Hand in is pressed: the workflow reports a stop after it as Unconfirmed.
            log.add("Hand-in stopped: ${e.reason}")
            if (!e.byUser) dumper.saveFailureDump()
            if (e.reason == SyncAbort.CANCELLED) "Hand-in cancelled. Nothing was handed in." else "Nothing handed in: ${e.reason}"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A hand-in must never take the app down (and the sync service with it).
            Log.e(SyncLog.TAG, "Handing in crashed", e)
            log.add("Hand-in crashed: $e")
            dumper.saveFailureDump()
            if (pressed) "Hand in pressed, but then something went wrong. Check $name in Teams." else "Nothing handed in: something went wrong."
        } finally {
            withContext(NonCancellable) {
                banner.hide()
                log.persist()
                WidgetUpdater.update(this@TeamsAutomationService)
            }
        }
        // Back to the widget, which no longer lists it. Otherwise Teams stays open on what happened.
        if (backToWidget && device.foregroundPackage() == TeamsSelectors.TEAMS_PACKAGE) device.home()
        banner.showMessage(message)
    }

    /**
     * Keeps the list up to date from what the user looks at in Teams Assignments, pressing
     * nothing (see [TeamsObserver]). It looks shortly after Teams changes, and when [LookPacer]
     * says a look is owed, as it is while the screen is still settling; changes that arrive
     * meanwhile are caught by the next look.
     */
    private suspend fun watchTeams() {
        delay(LOOK_DELAY_MS)
        while (teamsChanged || pacer.owed) {
            teamsChanged = false
            if (isBusy) return
            lookAtTeams()
            delay(LOOK_INTERVAL_MS)
        }
    }

    private suspend fun lookAtTeams() {
        // Elsewhere in Teams, in a chat say, things change all the time: see LookPacer.
        val now = SystemClock.elapsedRealtime()
        if (!pacer.shouldLook(now, teamsScreenChanged)) return
        teamsScreenChanged = false
        var view = TeamsView.Other
        val root = withContext(Dispatchers.Default) {
            try {
                // That check is cheap; copying the whole window is only worth it where Assignments may be.
                view = device.teamsView()
                if (view == TeamsView.Other) null else device.teamsSnapshot()
            } catch (e: Exception) {
                Log.w(SyncLog.TAG, "Couldn't read Teams", e)
                null
            }
        }
        if (isBusy) return
        // A page that doesn't name Assignments counts if it's an assignment's own screen, or any
        // Assignments list, a class team's tab say: TeamsObserver works out whose list it is (the
        // app's own, one class's, or not known yet, which it leaves till it is).
        val onAssignments = view == TeamsView.Assignments || (root != null && (TeamsScreens.isDetail(root) || TeamsScreens.isList(root)))
        if (root == null || !onAssignments) {
            // Assignments whose tree couldn't be copied (changing underneath, say) is tried again
            // shortly, as is a page that may yet load as an assignment's. Anywhere but on
            // Assignments, what was seen of it no longer holds.
            when (view) {
                TeamsView.Assignments -> pacer.looked(LookPacer.Outcome.Failed, now)
                TeamsView.WebModule -> pacer.looked(LookPacer.Outcome.Unsure, now)
                TeamsView.Other -> pacer.looked(LookPacer.Outcome.Elsewhere, now)
            }
            if (view != TeamsView.Assignments) observer.reset()
            return
        }
        // A sync owns the list while one runs: the store would refuse what's seen, and the observer
        // would have spent the sighting.
        if (store.state.value.status is SyncStatus.Running) {
            pacer.looked(LookPacer.Outcome.Read, now)
            return
        }
        val sighting = observer.look(root, SystemClock.elapsedRealtime(), System.currentTimeMillis(), store.state.value.assignments)
        pacer.looked(LookPacer.Outcome.Read, now, settling = observer.settling)
        if (sighting == null) return
        var changes = emptyList<String>()
        var notes = emptyList<String>()
        var listsSeen = false
        var seenOpen = emptyList<String>()
        val wallClock = System.currentTimeMillis()
        store.applyObserved { saved, handedInLately ->
            val merged = TeamsObserver.merge(sighting, saved, DueDateParser(Clock.systemDefaultZone()), wallClock, handedInLately)
            changes = merged.changes
            notes = merged.notes
            listsSeen = merged.listsSeenAt != null
            seenOpen = merged.seenOpen
            AssignmentStore.Observed(merged.assignments, merged.handedIn, merged.listsSeenAt)
        }
        observer.sawOpen(seenOpen, wallClock)
        (changes + notes).forEach { log.add("Seen in Teams: $it") }
        // Seeing both lists in full moves the widget's "Updated" time, even with nothing changed.
        if (changes.isEmpty() && !listsSeen) {
            if (notes.isNotEmpty()) log.persist()
            return
        }
        log.persist()
        WidgetUpdater.update(this)
    }

    /**
     * After a workflow: looks at wherever it left Teams, such as the assignment a row tap opened.
     * Its events went to the workflow, and the user may just read the screen, prompting no more.
     */
    private fun lookAfterwards() {
        teamsChanged = true
        if (watching?.isActive != true) watching = scope.launch { watchTeams() }
    }

    /** Stops looking at Teams, for when a workflow is about to drive it. */
    private fun stopWatching() {
        watching?.cancel()
        watching = null
        pacer.reset()
        observer.reset()
    }

    companion object {
        /** How long after a change in Teams to take a look, so a burst of changes is seen once. */
        private const val LOOK_DELAY_MS = 500L

        /** Between looks while Teams keeps changing; longer than [TeamsObserver]'s settle time. */
        private const val LOOK_INTERVAL_MS = 700L

        @Volatile
        var instance: TeamsAutomationService? = null
            private set

        private val _connected = MutableStateFlow(false)

        /** Whether the system has the service bound right now. */
        val connected: StateFlow<Boolean> = _connected.asStateFlow()

        /** Whether the service is switched on in Accessibility settings. */
        fun isEnabled(context: Context): Boolean {
            val manager = context.getSystemService(AccessibilityManager::class.java) ?: return false
            return manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any {
                val info = it.resolveInfo.serviceInfo
                info.packageName == context.packageName && info.name == TeamsAutomationService::class.java.name
            }
        }

        /**
         * The running service, waiting briefly when it is enabled but not bound yet: a widget tap
         * can start the app's process a moment before the system reconnects the service.
         */
        suspend fun awaitInstance(context: Context, timeoutMs: Long = 2_000): TeamsAutomationService? {
            instance?.let { return it }
            if (!isEnabled(context)) return null
            val deadline = SystemClock.elapsedRealtime() + timeoutMs
            while (instance == null && SystemClock.elapsedRealtime() < deadline) delay(50)
            return instance
        }
    }
}
