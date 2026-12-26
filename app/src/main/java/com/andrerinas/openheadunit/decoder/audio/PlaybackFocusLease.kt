package com.andrerinas.openheadunit.decoder.audio

/** Session and registration ownership are checked at the same lock as focus activity/retirement. */
internal class PlaybackFocusLease {
    data class Request(val version: Long, val sinceMs: Long)
    data class Activity(val owner: Any, val revision: Long)
    private val owners = HashMap<Int, Any>()
    private val active = HashMap<Int, Activity>()
    private var revision = 0L
    private var pending: Request? = null
    private var ready = false
    private var closed = false
    private var transientlySuspended = false
    private var suspendedSinceMs = 0L
    private var transientResumeHoldUntilMs = 0L

    /** Replacement retires only the old registration's demand, without announcing new audio. */
    @Synchronized fun register(channel: Int, owner: Any): Long? {
        if (closed) return null
        if (owners.put(channel, owner) === owner) return null
        return endActivity(channel)
    }
    @Synchronized fun retire(channel: Int, owner: Any): Long? {
        if (owners[channel] !== owner) return null
        owners.remove(channel)
        return endActivity(channel)
    }
    private fun endActivity(channel: Int): Long? {
        if (active.remove(channel) == null) return null
        revision++
        if (active.isNotEmpty()) return null
        pending = null; ready = false
        transientlySuspended = false; suspendedSinceMs = 0L; transientResumeHoldUntilMs = 0L
        return revision
    }
    @Synchronized fun ownerFor(channel: Int): Any? = if (closed) null else owners[channel]
    @Synchronized fun activity(
        channel: Int,
        owner: Any,
        nowMs: Long,
        forceAcquire: Boolean = false,
        isMediaChannel: Boolean = true,
        recoverSuspended: Boolean = false,
    ): Request? {
        if (closed || owners[channel] !== owner) return null
        active[channel] = Activity(owner, ++revision)
        if (transientlySuspended) {
            // Focus is paused underneath a transient owner (e.g. an active phone call).
            // Ordinary packet activity does not grab focus mid-call; an explicit media Start or
            // retry-timeout probe may re-request focus and end suspension only if granted.
            if (!recoverSuspended || pending != null) return null
            suspendedSinceMs = nowMs
            return Request(revision, nowMs).also { pending = it }
        }
        if (isMediaChannel) transientResumeHoldUntilMs = 0L
        if (pending != null || (!forceAcquire && ready)) return null
        ready = false
        return Request(revision, nowMs).also { pending = it }
    }
    @Synchronized fun accepts(request: Request): Boolean = !closed && pending == request
    @Synchronized fun complete(request: Request, granted: Boolean = true): Boolean {
        if (!accepts(request)) return false
        pending = null
        if (transientlySuspended) {
            if (granted) {
                transientlySuspended = false
                suspendedSinceMs = 0L
                transientResumeHoldUntilMs = 0L
                ready = true
            }
            return true
        }
        // Denied focus deliberately permits playback as before; do not strand a prompt.
        ready = true
        return true
    }
    /**
     * Pauses media rendering while Android's focus stack holds our slot underneath a transient
     * interrupter (such as an incoming ringtone or HFP call). Keeps the lease open so focus is
     * not abandoned mid-call.
     */
    @Synchronized fun suspendTransient(nowMs: Long = 0L): Boolean {
        if (closed || active.isEmpty()) return false
        if (!transientlySuspended) {
            transientlySuspended = true
            suspendedSinceMs = nowMs
        }
        transientResumeHoldUntilMs = 0L
        return true
    }
    @Synchronized fun shouldProbeSuspended(
        nowMs: Long,
        retryMs: Long = PlaybackFocusPolicy.TRANSIENT_SUSPEND_RETRY_MS,
    ): Boolean = !closed && transientlySuspended && pending == null &&
        nowMs - suspendedSinceMs >= retryMs
    /**
     * Resumes rendering after Android delivers AUDIOFOCUS_GAIN at the end of a transient
     * interruption, optionally holding focus for [holdMs] so the phone has time to send a new
     * Media Start without dropping focus to zero in between.
     */
    @Synchronized fun resumeTransient(nowMs: Long, holdMs: Long = 0L): Boolean {
        if (closed || !transientlySuspended) return false
        transientlySuspended = false
        suspendedSinceMs = 0L
        transientResumeHoldUntilMs = if (holdMs > 0L) nowMs + holdMs else 0L
        pending = null
        ready = true
        return true
    }
    @Synchronized fun clearTransientState() {
        transientlySuspended = false
        suspendedSinceMs = 0L
        transientResumeHoldUntilMs = 0L
    }
    @Synchronized fun isTransientlySuspended(): Boolean = !closed && transientlySuspended
    @Synchronized fun isHeldForTransientResume(nowMs: Long): Boolean =
        !closed && (transientlySuspended || nowMs < transientResumeHoldUntilMs)
    @Synchronized fun canRender(nowMs: Long, isMediaChannel: Boolean = true): Boolean {
        if (closed || active.isEmpty()) return false
        if (transientlySuspended && isMediaChannel) return false
        val request = pending
        if (!ready && request != null && nowMs - request.sinceMs >= 500) {
            // A blocked main/Binder must not permanently mute audio. Invalidate a late acquire.
            pending = null
            ready = true
        }
        return ready
    }
    @Synchronized fun snapshot(): Map<Int, Activity> = HashMap(active)
    /** Returns true only for the final still-current registration and activity revision. */
    @Synchronized fun release(channel: Int, expected: Activity): Boolean {
        if (active[channel] != expected) return false
        active.remove(channel)
        if (active.isNotEmpty()) return false
        pending = null; ready = false
        transientlySuspended = false; suspendedSinceMs = 0L; transientResumeHoldUntilMs = 0L
        return true
    }
    @Synchronized fun isOpen(): Boolean = !closed
    @Synchronized fun clear(): Long {
        active.clear(); pending = null; ready = false
        transientlySuspended = false; suspendedSinceMs = 0L; transientResumeHoldUntilMs = 0L
        return ++revision
    }
    @Synchronized fun acceptsRelease(version: Long): Boolean =
        !closed && active.isEmpty() && revision == version
    @Synchronized fun close() { clear(); owners.clear(); closed = true }
}
