package com.andrerinas.openheadunit.decoder.audio

import android.media.*
import android.os.Build
import android.os.SystemClock
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private fun field(o: Any, name: String): Any? = o.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(o)
private fun waitFor(message: String, condition: () -> Boolean) {
    val deadline = System.nanoTime() + 3_000_000_000L
    while (!condition()) { check(System.nanoTime() < deadline) { message }; Thread.sleep(2) }
}
private fun channel(m: AudioMixer) = (field(m, "channels") as Map<*, *>)[5] as AudioMixer.Channel
private fun wrapper(m: AudioMixer, aac: Boolean = true, rate: Int = 48000, channels: Int = 2) =
    AudioTrackWrapper(rate, 16, channels, aac, 1f, 2, 0, m, 5, true, false)
private fun finish(w: AudioTrackWrapper) { w.stopPlayback(); val t = field(w, "decodeThread") as Thread?; t?.join(3000); check(t?.isAlive != true) }
private fun pcm(frames: Int) = ByteArray(frames * 4) { if (it % 2 == 0) 64 else 0 }
private val fixtureOwner = Any()
private fun focusLease() = PlaybackFocusLease().apply {
    register(4, fixtureOwner); register(5, fixtureOwner)
}
private fun PlaybackFocusLease.activity(channel: Int, nowMs: Long) = activity(channel, fixtureOwner, nowMs)

fun main() {
    nativeMusicIntegration()
    timeStretchWorkerRegression()
    nativeFailureOwnershipRegression()
    for (sdk in listOf(16, 21, 22)) aacHealthySyncProgressRegression(sdk)
    aacHealthyProgressRegression()
    audioTrackBufferRegression()
    automaticPromptRecoveryRegression()
    silentRecoveryRegression(keepActive = false)
    silentRecoveryRegression(keepActive = true)
    bufferTuningRecoveryMarkerRegression()
    boundedPromptRecoveryRegression()
    pcmEndingRegression()
    pcmRenderDeadlineRegression()
    pcmRenderResumeRegression()
    audioSettingsRegression()
    audioLatencyPreferenceRegression()
    aacProgressOwnershipRegression(csdReplacement = true)
    aacProgressOwnershipRegression(csdReplacement = false)
    handoffRetirementBeforePublicationRegression()
    drainedProtocolReleaseRegression()
    drainPollRegression()
    protocolFocusHandoffClosureRegression()
    protocolPlaybackFocusRegression()
    duckForPromptsRegression()
    duckUpgradeAfterLossRegression()
    duckUpgradeLatchAndDenialRegression()
    staticSessionFocusRegression()
    protocolFocusIdentityRegression()
    externalFocusLossRegression()
    throwingSessionClosureRegression()
    protocolSessionClosureRegression()
    delayedSetupRegression(true)
    delayedSetupRegression(false)
    retiredSessionCommandsRegression()
    codecFramingRegression()
    retiredBeforeRegistrationRegression()
    priorityFallbackRegression()
    setupReplacementFocusRegression()
    sessionRecoveryRegression(reconnect = true)
    sessionRecoveryRegression(reconnect = false)
    ownerIsolationRegression()
    fatalOwnerRegression()
    rearmedDrainRegression(startDuringFailure = true)
    rearmedDrainRegression(startDuringFailure = false)
    terminalReplayFocusRegression()
    replayActivityRegression()
    focusPostingRegression()
    replayDrainRegression()
    closedTailRegression()
    val d = AudioDecoder()
    d.start(5, 3, 48000, 16, 2, true, 1f, 2, 0, true)
    val old = d.getTrack(5)!!
    val codec = field(old, "decoder") as MediaCodec
    val entered = CountDownLatch(1); val release = CountDownLatch(1)
    codec.stopHook = { entered.countDown(); release.await() }
    d.stop(5)
    check(entered.await(2, TimeUnit.SECONDS))
    d.start(5, 3, 48000, 16, 2, false, 1f, 2, 0, true)
    val fresh = d.getTrack(5)!!
    val mixer = field(d, "mixer") as AudioMixer
    val registration = channel(mixer)
    release.countDown(); (field(old, "decodeThread") as Thread).join(3000)
    check(channel(mixer) === registration && d.getTrack(5) === fresh)
    d.stop(); finish(fresh)
    println("PASS actual wrapper cleanup retains replacement registration")

    AudioTrack.failMinimum = true
    val createdBefore = AudioTrack.created.size
    val logsBefore = com.andrerinas.openheadunit.utils.AppLog.lines.size
    val startup = AudioDecoder()
    startup.start(5, 3, 48000, 16, 2, staticAudioFocus = false)
    val recovered = startup.getTrack(5)!!
    recovered.write(pcm(240), 0, 960)
    recovered.pauseForIdle()
    waitFor("first open failure") {
        com.andrerinas.openheadunit.utils.AppLog.lines.drop(logsBefore).any { "output reopen failed" in it }
    }
    check(startup.getTrack(5) === recovered)
    AudioTrack.failMinimum = false
    waitFor("scheduled reopen without another packet") { AudioTrack.created.size > createdBefore }
    val output = AudioTrack.created.last()
    waitFor("short prompt reaches recreated output") { output.samples.any { it.toInt() != 0 } }
    startup.stop(); finish(recovered)
    println("PASS retained short prompt and scheduled open retry without subsequent DATA")

    val bank = AudioMixer(audioLatencyMultiplier = 2)
    val aac = wrapper(bank)
    val aacCodec = field(aac, "decoder") as MediaCodec
    repeat(31) { aac.write(ByteArray(64), 0, 64) }
    waitFor("31 codec inputs") { aacCodec.queued == 31 }
    repeat(31) { aacCodec.emit(pcm(1024)) }
    check(bank.depthFramesFor(5) == 31 * 1024)
    finish(aac)
    println("PASS 31 decoded callbacks reach actual bank without a second writer queue")

    val direct = AudioMixer(audioLatencyMultiplier = 2)
    val speech = wrapper(direct, false, 16000, 1)
    speech.write(ByteArray(320), 0, 320); speech.pauseForIdle()
    check(direct.depthFramesFor(5) == 480)
    check(!channel(direct).buffer.isIdle())
    check(channel(direct).buffer.render(ShortArray(960), SystemClock.elapsedRealtime()))
    finish(speech)
    println("PASS direct 16k PCM precedes Stop and renders its short tail")

    for (sdk in listOf(17, 19, 21, 22)) {
        Build.VERSION.SDK_INT = sdk
        val legacy = wrapper(AudioMixer())
        val syncCodec = field(legacy, "decoder") as MediaCodec
        check(syncCodec.callback == null)
        legacy.write(ByteArray(64), 0, 64)
        waitFor("API $sdk synchronous input") { syncCodec.queued == 1 }
        finish(legacy)
    }
    Build.VERSION.SDK_INT = 33
    println("PASS API 17/19/21/22 AAC input uses the synchronous owner thread")

    // A short input must survive the old 200ms timeout even when Stop has arrived.
    MediaCodec.provideInputs = false
    val blockedBank = AudioMixer()
    val blocked = wrapper(blockedBank)
    val blockedCodec = field(blocked, "decoder") as MediaCodec
    blocked.write(ByteArray(64), 0, 64)
    blocked.pauseForIdle()
    Thread.sleep(300)
    check(blockedCodec.queued == 0)
    check(!blocked.isQuiescent(SystemClock.elapsedRealtime() + 2000))
    blockedCodec.callback!!.onInputBufferAvailable(blockedCodec, 0)
    waitFor("retained AAC input submission after timeout and Stop") { blockedCodec.queued == 1 }
    blockedCodec.emit(pcm(1024))
    check(blockedBank.depthFramesFor(5) == 1024)
    finish(blocked)
    MediaCodec.provideInputs = true
    println("PASS Stop does not discard an AU waiting beyond the old input timeout")

    // Bank consumption is not output completion while AudioTrack returns zero.
    AudioTrack.blockWrites = true
    val stalledMixer = AudioMixer()
    val stalled = wrapper(stalledMixer, false)
    stalledMixer.start()
    stalled.write(pcm(240), 0, 960)
    stalled.pauseForIdle()
    waitFor("mixer consumed bank") { channel(stalledMixer).buffer.depthFrames() == 0 }
    check(!stalled.isQuiescent(SystemClock.elapsedRealtime() + 500))
    AudioTrack.blockWrites = false
    waitFor("write plus estimated drain") { stalled.isQuiescent(SystemClock.elapsedRealtime()) }
    finish(stalled); stalledMixer.stop()
    println("PASS bank empty cannot release focus while the final mixed block awaits write")

    val lease = focusLease()
    val lateMixer = AudioMixer(canRender = { lease.canRender(SystemClock.elapsedRealtime()) })
    var acquire: PlaybackFocusLease.Request? = null
    val late = AudioTrackWrapper(48000, 16, 2, false, 1f, 2, 0, lateMixer, 5, false, false,
        onPcmActivity = { acquire = lease.activity(5, SystemClock.elapsedRealtime()) })
    lateMixer.start()
    late.pauseForIdle()
    late.write(pcm(240), 0, 960)
    Thread.sleep(40)
    check(lateMixer.depthFramesFor(5) == 240)
    check(lease.complete(acquire!!))
    late.pauseForIdle()
    waitFor("late PCM rendered after focus result") { lateMixer.depthFramesFor(5) == 0 }
    finish(late); lateMixer.stop()
    println("PASS late PCM stays banked until the focus reacquisition result")

    AudioTrack.failMinimum = true
    val terminalLease = focusLease()
    terminalLease.complete(terminalLease.activity(5, SystemClock.elapsedRealtime())!!)
    val terminalMixer = AudioMixer(canRender = { terminalLease.canRender(SystemClock.elapsedRealtime()) })
    val terminal = wrapper(terminalMixer, false)
    terminalMixer.start()
    terminal.write(pcm(240), 0, 960)
    terminal.pauseForIdle()
    waitFor("exhausted output parks retained PCM without holding focus forever") {
        terminal.isQuiescent(SystemClock.elapsedRealtime())
    }
    terminalLease.release(5, terminalLease.snapshot().getValue(5))
    AudioTrack.failMinimum = false
    val terminalCreated = AudioTrack.created.size
    terminal.preparePlayback()
    val reacquire = terminalLease.activity(5, SystemClock.elapsedRealtime())!!
    Thread.sleep(40)
    check(AudioTrack.created.size == terminalCreated)
    terminalLease.complete(reacquire)
    waitFor("terminal output resumes its retained block after focus") {
        AudioTrack.created.size > terminalCreated && AudioTrack.created.last().samples.any { it.toInt() != 0 }
    }
    finish(terminal); terminalMixer.stop()
    println("PASS terminal parking releases focus and gates retained PCM on a fresh Start")

    val lockedBank = AudioMixer()
    val locked = wrapper(lockedBank)
    val lockedCodec = field(locked, "decoder") as MediaCodec
    val callback = Thread { lockedCodec.emit(pcm(1024)) }
    val retire = Thread {
        locked.javaClass.getDeclaredMethod("releaseDecoder").apply { isAccessible = true }.invoke(locked)
    }
    synchronized(channel(lockedBank)) {
        callback.start()
        waitFor("callback waiting for bank") { callback.state == Thread.State.BLOCKED }
        retire.start()
        waitFor("retirement waiting for handoff") { retire.state == Thread.State.BLOCKED }
        check(field(locked, "decoder") === lockedCodec)
    }
    callback.join(3000); retire.join(3000)
    check(field(locked, "decoder") == null && lockedBank.depthFramesFor(5) == 1024)
    finish(locked)
    println("PASS codec retirement waits for an already accepted bounded PCM handoff")
}

private fun priorityFallbackRegression() {
    val denied = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    val d = AudioDecoder()
    var track: AudioTrackWrapper? = null
    android.os.Process.hook = { name ->
        if (name.startsWith("AudioMixer-") || name.startsWith("AacDecode-") || name == "AacCodecThread") {
            denied.add(name)
            throw SecurityException("test scheduler denies requested priority")
        }
    }
    try {
        val createdBefore = AudioTrack.created.size
        d.start(5, 3, 48000, 16, 2, isAac = true, staticAudioFocus = false)
        track = (field(d, "audioTracks") as Map<*, *>)[5] as AudioTrackWrapper
        val codec = field(track, "decoder") as MediaCodec
        track.write(ByteArray(64), 0, 64)
        waitFor("priority denial must not stop AAC input") { codec.queued == 1 }
        codec.emit(pcm(240))
        track.pauseForIdle()
        waitFor("priority denial must not stop mixed PCM output") {
            AudioTrack.created.drop(createdBefore).any { output -> output.samples.any { it.toInt() != 0 } }
        }
        check(denied.containsAll(listOf("AudioMixer-3", "AacDecode-5", "AacCodecThread")))
    } finally {
        android.os.Process.hook = null
        d.stop()
        track?.let(::finish)
    }
    println("PASS denied audio thread priority still decodes and plays a short AAC prompt")
}

private fun setupReplacementFocusRegression() {
    val handler = android.os.Handler
    handler.reset()
    val decoder = AudioDecoder()
    val manager = AudioManager()
    val audio = com.andrerinas.openheadunit.aap.AapAudio(decoder, manager,
        com.andrerinas.openheadunit.utils.Settings())
    val entered = CountDownLatch(1); val unblock = CountDownLatch(1)
    android.os.Process.hook = { name -> if (name.startsWith("AudioMixer")) { entered.countDown(); unblock.await() } }
    var replacement: AudioTrackWrapper? = null
    try {
        audio.noteSinkCodec(5, com.andrerinas.openheadunit.aap.protocol.proto.Media.MediaCodecType.MEDIA_CODEC_AUDIO_PCM_VALUE)
        audio.precreateAudioTrack(5)
        check(entered.await(1, TimeUnit.SECONDS))
        audio.preparePlayback(5); handler.runAll()
        check(manager.focus.size == 1)
        val old = decoder.getTrack(5)!!
        val oldMixer = field(old, "mixer") as AudioMixer
        // 80 mono source frames become 240 mixer frames: the final block can leave the bank
        // completely while the output still owns its unaccepted tail.
        val prompt = pcm(40)
        old.write(prompt, 0, prompt.size); old.pauseForIdle()
        val blockedOutput = object : PcmOutput {
            override val name = "Blocked tail"
            override val capacityFrames = 19200
            override var bufferFrames = 960
            override val burstFrames = 480
            override val underruns = 0
            override fun start() {}
            override fun pause() {}
            override fun close() {}
            override fun setBufferFrames(frames: Int): Int { bufferFrames = frames; return frames }
            override fun write(data: ShortArray, offset: Int, count: Int) = 0
        }
        val output = RecoveringPcmOutput(blockedOutput, { blockedOutput }, SystemClock::elapsedRealtime, {})
        oldMixer.javaClass.getDeclaredField("output").apply { isAccessible = true }.set(oldMixer, output)
        android.os.Process.hook = null; unblock.countDown()
        waitFor("old tail is still waiting on output") {
            channel(oldMixer).buffer.depthFrames() == 0 && channel(oldMixer).writePending
        }
        audio.noteSinkCodec(5, com.andrerinas.openheadunit.aap.protocol.proto.Media.MediaCodecType.MEDIA_CODEC_AUDIO_AAC_LC_VALUE)
        audio.precreateAudioTrack(5)
        replacement = decoder.getTrack(5)!!
        check(replacement !== old && replacement.builtCodec().isAac)
        SystemClock.offsetMs += 2000
        repeat(5) {
            val due = handler.delayed.toList()
            handler.delayed.clear()
            due.forEach { it.run() }
            handler.runAll()
        }
        check(manager.focus.isEmpty()) {
            "Setup-only replacement inherited the retired owner's focus without Start or DATA"
        }
    } finally {
        SystemClock.offsetMs = 0; android.os.Process.hook = null; unblock.countDown()
        audio.releaseAllFocus(); handler.runAll(); decoder.stop()
        replacement?.let { finish(it) }; handler.reset()
    }
    println("PASS Setup-only codec replacement releases the retired playback lease")
}

private fun sessionRecoveryRegression(reconnect: Boolean) {
    val handler = android.os.Handler
    handler.reset()
    val decoder = AudioDecoder()
    val oldManager = AudioManager()
    val oldAudio = com.andrerinas.openheadunit.aap.AapAudio(decoder, oldManager,
        com.andrerinas.openheadunit.utils.Settings())
    val oldCanRender = decoder.playbackCallbacks.canRender
    val preemptRecovery = java.util.concurrent.atomic.AtomicBoolean()
    val enteredRecovery = CountDownLatch(1); val resumeRecovery = CountDownLatch(1)
    val instrumentedCallbacks = decoder.playbackCallbacks.copy(canRender = {
        if (preemptRecovery.compareAndSet(true, false)) {
            enteredRecovery.countDown()
            // Model CPU preemption, which is not cancelled by requestStop's interrupt.
            while (true) {
                try { resumeRecovery.await(); break } catch (_: InterruptedException) {}
            }
        }
        oldCanRender()
    })
    // Install the scheduling hook before any owner exists, preserving the AapAudio session.
    decoder.captureSession().javaClass.getDeclaredField("callbacks").apply { isAccessible = true }
        .set(decoder.captureSession(), instrumentedCallbacks)
    val enteredOwner = CountDownLatch(1); val resumeOwner = CountDownLatch(1)
    android.os.Process.hook = { name -> if (name.startsWith("AudioMixer")) { enteredOwner.countDown(); resumeOwner.await() } }
    decoder.start(5, 3, 48000, 16, 2)
    val oldTrack = decoder.getTrack(5)!!
    val oldMixer = field(oldTrack, "mixer") as AudioMixer
    check(enteredOwner.await(1, TimeUnit.SECONDS))
    oldAudio.preparePlayback(5); handler.runAll()
    oldTrack.write(pcm(240), 0, 960); oldTrack.pauseForIdle()
    val first = ReplayDrainDevice(true).apply {
        beforeFailure = {
            oldAudio.pauseAllAudio()
            preemptRecovery.set(true)
        }
    }
    val output = RecoveringPcmOutput(first, { ReplayDrainDevice(false) }, SystemClock::elapsedRealtime, {})
    oldMixer.javaClass.getDeclaredField("output").apply { isAccessible = true }.set(oldMixer, output)
    android.os.Process.hook = null; resumeOwner.countDown()
    var newAudio: com.andrerinas.openheadunit.aap.AapAudio? = null
    try {
        check(enteredRecovery.await(2, TimeUnit.SECONDS))
        val manager = if (reconnect) AudioManager() else oldManager
        if (reconnect) {
            oldAudio.releaseAllFocus()
            decoder.stop()
            newAudio = com.andrerinas.openheadunit.aap.AapAudio(decoder, manager,
                com.andrerinas.openheadunit.utils.Settings())
            decoder.start(5, 3, 48000, 16, 2)
        } else {
            newAudio = oldAudio
            oldAudio.noteSinkCodec(5, com.andrerinas.openheadunit.aap.protocol.proto.Media.MediaCodecType.MEDIA_CODEC_AUDIO_AAC_LC_VALUE)
            oldAudio.precreateAudioTrack(5)
        } // Setup only: no Start or DATA in the replacement.
        resumeRecovery.countDown()
        (field(oldMixer, "mixThread") as Thread).join(3000)
        check(!(field(oldMixer, "mixThread") as Thread).isAlive)
        handler.runAll()
        repeat(10) {
            val due = handler.delayed.toList()
            handler.delayed.clear()
            due.forEach { it.run() }
            handler.runAll()
        }
        check(manager.focus.isEmpty()) { "Retired mixer acquired the new session's focus without Start or DATA" }
        check((field(newAudio, "playbackLease") as PlaybackFocusLease).snapshot().isEmpty())
        check(!decoder.playbackCallbacks.canRender())
    } finally {
        resumeRecovery.countDown(); decoder.stop(); newAudio?.releaseAllFocus()
        handler.runAll(); handler.reset()
    }
    println("PASS retired recovery owner cannot acquire focus after ${if (reconnect) "reconnection" else "same-session codec replacement"}")
}

private fun ownerIsolationRegression() {
    val handler = android.os.Handler
    handler.reset()
    val decoder = AudioDecoder()
    val manager = AudioManager()
    val audio = com.andrerinas.openheadunit.aap.AapAudio(decoder, manager,
        com.andrerinas.openheadunit.utils.Settings())
    try {
        decoder.start(5, 3, 48000, 16, 2)
        decoder.start(6, 3, 48000, 16, 2)
        audio.preparePlayback(5); audio.preparePlayback(6); handler.runAll()
        val oldOwner = decoder.getTrack(5)!!.playbackOwner
        val callbacks = decoder.playbackCallbacks
        audio.noteSinkCodec(5, com.andrerinas.openheadunit.aap.protocol.proto.Media.MediaCodecType.MEDIA_CODEC_AUDIO_AAC_LC_VALUE)
        audio.precreateAudioTrack(5); handler.runAll()
        check(manager.focus.size == 1)
        val lease = field(audio, "playbackLease") as PlaybackFocusLease
        check(lease.snapshot().keys == setOf(6))
        println("PASS retiring one registration keeps another channel's focus demand")
        val newOwner = decoder.getTrack(5)!!.playbackOwner
        audio.preparePlayback(5); handler.runAll()
        callbacks.retired(5, oldOwner) // An old cleanup arrives after the new Start.
        handler.runAll()
        check(lease.snapshot().getValue(5).owner === newOwner && manager.focus.size == 1)
        check(decoder.isQuiescent(5, oldOwner, SystemClock.elapsedRealtime()))
        check(!decoder.isQuiescent(5, newOwner, SystemClock.elapsedRealtime()))
        decoder.stop(5); handler.runAll()
        check(lease.snapshot().keys == setOf(6) && manager.focus.size == 1)
        decoder.stop(6); handler.runAll()
        check(lease.snapshot().isEmpty() && manager.focus.isEmpty())
        println("PASS late retirement and old drain snapshots cannot cancel a replacement's Start")
    } finally { decoder.stop(); audio.releaseAllFocus(); handler.runAll(); handler.reset() }
}

private fun fatalOwnerRegression() {
    val handler = android.os.Handler
    handler.reset()
    val decoder = AudioDecoder()
    val manager = AudioManager()
    val audio = com.andrerinas.openheadunit.aap.AapAudio(decoder, manager,
        com.andrerinas.openheadunit.utils.Settings())
    val entered = CountDownLatch(1); val unblock = CountDownLatch(1)
    android.os.Process.hook = { name -> if (name.startsWith("AudioMixer")) { entered.countDown(); unblock.await() } }
    try {
        decoder.start(5, 3, 48000, 16, 2)
        check(entered.await(1, TimeUnit.SECONDS))
        audio.preparePlayback(5); handler.runAll()
        val track = decoder.getTrack(5)!!
        val mixer = field(track, "mixer") as AudioMixer
        val dead = FixedWriteDevice(-2)
        val output = RecoveringPcmOutput(dead, { dead }, SystemClock::elapsedRealtime, {})
        mixer.javaClass.getDeclaredField("output").apply { isAccessible = true }.set(mixer, output)
        track.write(pcm(240), 0, 960)
        android.os.Process.hook = null; unblock.countDown()
        waitFor("fatal owner closes its output") { dead.closed }
        handler.runAll()
        check(manager.focus.isEmpty() && (field(audio, "playbackLease") as PlaybackFocusLease).snapshot().isEmpty())
    } finally {
        android.os.Process.hook = null; unblock.countDown()
        decoder.stop(); audio.releaseAllFocus(); handler.runAll(); handler.reset()
    }
    println("PASS fatal output owner retires its demand even without protocol Stop")
}

private class FixedWriteDevice(private val result: Int) : PcmOutput {
    override val name = "Controlled write"
    override val capacityFrames = 19200
    override var bufferFrames = 960
    override val burstFrames = 480
    override val underruns = 0
    @Volatile var closed = false
    override fun start() {}
    override fun pause() {}
    override fun close() { closed = true }
    override fun setBufferFrames(frames: Int): Int { bufferFrames = frames; return frames }
    override fun write(data: ShortArray, offset: Int, count: Int) = if (result >= 0) minOf(count, result) else result
}

private fun rearmedDrainRegression(startDuringFailure: Boolean) {
    val entered = CountDownLatch(1); val unblock = CountDownLatch(1)
    android.os.Process.hook = { name -> if (name.startsWith("AudioMixer")) { entered.countDown(); unblock.await() } }
    val mixer = AudioMixer()
    val track = wrapper(mixer, false)
    track.write(pcm(240), 0, 960); track.pauseForIdle()
    mixer.start(); check(entered.await(1, TimeUnit.SECONDS))
    val resumed = CountDownLatch(1)
    val replacement = object : PcmOutput {
        override val name = "Slow resumed output"
        override val capacityFrames = 19200
        override var bufferFrames = 960
        override val burstFrames = 480
        override val underruns = 0
        override fun start() {}
        override fun pause() {}
        override fun close() {}
        override fun setBufferFrames(frames: Int): Int { bufferFrames = frames; return frames }
        override fun write(data: ShortArray, offset: Int, count: Int): Int {
            resumed.countDown()
            Thread.sleep(10)
            return minOf(count, 2)
        }
    }
    var attempts = 0
    val output = RecoveringPcmOutput(ReplayDrainDevice(true).apply { heardReal = true }, {
        when (++attempts) {
            1 -> error("route not ready")
            2 -> {
                // Start arrives after the final attempt captured its previous version.
                if (startDuringFailure) { track.preparePlayback(); track.pauseForIdle() }
                error("last old attempt failed")
            }
            else -> replacement
        }
    }, SystemClock::elapsedRealtime, {})
    mixer.javaClass.getDeclaredField("output").apply { isAccessible = true }.set(mixer, output)
    android.os.Process.hook = null; unblock.countDown()
    try {
        if (!startDuringFailure) {
            waitFor("final failure is published") { output.isParked }
            track.preparePlayback(); track.pauseForIdle()
        }
        check(resumed.await(2, TimeUnit.SECONDS))
        Thread.sleep(1200)
        check(!track.isQuiescent(SystemClock.elapsedRealtime())) {
            "A superseded terminal failure released focus while resumed PCM was still pending"
        }
    } finally { finish(track); mixer.stop() }
    println("PASS Start ${if (startDuringFailure) "before" else "after"} final failure cannot park a resumed pending block")
}


private fun focusPostingRegression() {
    val handler = android.os.Handler
    handler.reset()
    for (sdk in listOf(16, 33)) {
        Build.VERSION.SDK_INT = sdk
        val manager = AudioManager()
        val decoder = AudioDecoder()
        val audio = com.andrerinas.openheadunit.aap.AapAudio(decoder, manager,
            com.andrerinas.openheadunit.utils.Settings())
        decoder.start(5, 3, 48000, 16, 2)
        audio.preparePlayback(5)
        handler.runAll()
        check(manager.focus.size == 1)
        handler.beforePost = {
            handler.beforePost = null
            // Insert a new activity exactly between clear() and the old release's post().
            audio.preparePlayback(5)
        }
        audio.pauseAllAudio()
        handler.runAll()
        check(manager.focus.size == 1 && decoder.playbackCallbacks.canRender())
        audio.releaseAllFocus(); handler.runAll(); check(manager.focus.isEmpty())
        decoder.stop()
        handler.reset()
    }
    Build.VERSION.SDK_INT = 33
    println("PASS actual AapAudio sleep release cannot cancel a newer lease on API 16 or 33")

    val manager = AudioManager()
    val audio = com.andrerinas.openheadunit.aap.AapAudio(AudioDecoder(), manager,
        com.andrerinas.openheadunit.utils.Settings())
    val listener = AudioManager.OnAudioFocusChangeListener {}
    val transportFinished = CountDownLatch(1)
    val entered = CountDownLatch(1)
    val unblock = CountDownLatch(1)
    manager.onRequest = { entered.countDown(); unblock.await() }
    val transport = Thread({
        audio.postProtocolFocusChange(3, 1, listener)
        transportFinished.countDown() // next transport dispatch can execute before Binder returns
    }, "Aap::Poll")
    transport.start()
    check(transportFinished.await(1, TimeUnit.SECONDS))
    val main = Thread({ handler.runAll() }, "focus-main")
    main.start(); check(entered.await(1, TimeUnit.SECONDS))
    audio.releaseAllFocus()
    unblock.countDown(); main.join(2000)
    check(!main.isAlive && manager.focus.isEmpty())
    check(manager.requestThreads == listOf("focus-main"))
    handler.reset()

    val neverCalled = AudioManager()
    val closed = com.andrerinas.openheadunit.aap.AapAudio(AudioDecoder(), neverCalled,
        com.andrerinas.openheadunit.utils.Settings())
    closed.postProtocolFocusChange(3, 1, listener)
    closed.releaseAllFocus()
    handler.runAll()
    check(neverCalled.requestThreads.isEmpty())
    handler.reset()
    println("PASS protocol focus leaves transport free and invalidates queued or in-flight acquisition at teardown")
}

private fun externalFocusLossRegression() {
    val handler = android.os.Handler
    handler.reset()
    val originalSdk = Build.VERSION.SDK_INT
    try {
        for (sdk in listOf(16, 33)) {
            Build.VERSION.SDK_INT = sdk
            val manager = AudioManager()
            val decoder = AudioDecoder()
            var lossNotified = 0
            val audio = com.andrerinas.openheadunit.aap.AapAudio(
                decoder, manager, com.andrerinas.openheadunit.utils.Settings(),
                onSystemAudioFocusLost = { lossNotified++ }
            )
            try {
                decoder.start(6, 3, 48000, 16, 2)
                audio.preparePlayback(6)
                handler.runAll()
                check(manager.focus.size == 1 && lossNotified == 0)

                // External source (e.g. car FM radio) takes permanent focus and abandons it.
                val external = AudioManager.OnAudioFocusChangeListener {}
                manager.requestAudioFocus(external, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
                manager.abandonAudioFocus(external)
                handler.runAll()
                check(manager.focus.isEmpty() && lossNotified == 1)

                // In-flight packet activity before phone pauses must not steal focus back.
                val owner = decoder.getTrack(6)!!.playbackOwner
                decoder.playbackCallbacks.activity(6, owner)
                handler.runAll()
                check(manager.focus.isEmpty() && lossNotified == 1)

                // Next explicit Media Start re-acquires system focus cleanly.
                audio.preparePlayback(6)
                handler.runAll()
                check(manager.focus.size == 1 && lossNotified == 1)
            } finally {
                audio.releaseAllFocus(); handler.runAll(); decoder.stop(); handler.reset()
            }
        }
    } finally {
        Build.VERSION.SDK_INT = originalSdk
    }
    println("PASS external permanent focus loss notifies phone, ignores in-flight activity, and re-acquires on Start (API 16 & 33)")
}

private fun closedTailRegression() {
    val mixer = AudioMixer()
    val track = wrapper(mixer)
    val codec = field(track, "decoder") as MediaCodec
    track.write(ByteArray(64), 0, 64)
    waitFor("first held AAC AU") { codec.queued == 1 && field(track, "submitInFlight") == false }
    track.pauseForIdle()
    SystemClock.offsetMs += 2000
    track.preparePlayback()
    Thread.sleep(80)
    check(field(track, "decoder") === codec)
    track.write(ByteArray(64), 0, 64)
    waitFor("second AU advances retained codec") { codec.queued == 2 }
    codec.emit(pcm(2048))
    check(mixer.depthFramesFor(5) == 2048)
    finish(track); SystemClock.offsetMs = 0
    println("PASS quiet closed AAC tail survives Start until new input can advance it")
}

private class ReplayDrainDevice(private val failInDrain: Boolean) : PcmOutput {
    override val name = "Replay test"
    override val capacityFrames = 19200
    override var bufferFrames = 960
    override val burstFrames = 480
    override val underruns = 0
    var heardReal = false
    var beforeFailure: (() -> Unit)? = null
    @Volatile var replayAt = -1L
    @Volatile var pauseAt = -1L
    override fun start() {}
    override fun pause() { pauseAt = SystemClock.elapsedRealtime() }
    override fun close() {}
    override fun setBufferFrames(frames: Int): Int { bufferFrames = frames; return frames }
    override fun closeForRecovery() = ShortArray(80) { 600 }
    override fun write(data: ShortArray, offset: Int, count: Int): Int {
        val real = (offset until offset + count).any { data[it].toInt() != 0 }
        if (failInDrain && heardReal && !real) {
            beforeFailure?.invoke(); beforeFailure = null
            return -6
        }
        heardReal = heardReal || real
        if (!failInDrain && real) replayAt = SystemClock.elapsedRealtime()
        Thread.sleep(5)
        return count
    }
}

private fun replayDrainRegression() {
    val entered = CountDownLatch(1)
    val unblock = CountDownLatch(1)
    android.os.Process.hook = { name -> if (name.startsWith("AudioMixer")) { entered.countDown(); unblock.await() } }
    val mixer = AudioMixer()
    val track = wrapper(mixer, false)
    track.write(pcm(240), 0, 960); track.pauseForIdle()
    mixer.start(); check(entered.await(1, TimeUnit.SECONDS))
    val replacement = ReplayDrainDevice(false)
    var attempts = 0
    val output = RecoveringPcmOutput(ReplayDrainDevice(true), {
        if (++attempts == 1) error("route not ready")
        replacement
    }, SystemClock::elapsedRealtime, {})
    mixer.javaClass.getDeclaredField("output").apply { isAccessible = true }.set(mixer, output)
    android.os.Process.hook = null; unblock.countDown()
    waitFor("recovery prefix reaches replacement during idle drain") { replacement.replayAt >= 0 }
    check(!track.isQuiescent(SystemClock.elapsedRealtime()))
    waitFor("replacement completes a fresh drain before pause") { replacement.pauseAt >= 0 }
    val drainMs = replacement.bufferFrames * 1000L / 48000 + 20
    check(replacement.pauseAt - replacement.replayAt >= drainMs) {
        "paused ${replacement.pauseAt - replacement.replayAt}ms after replay; needed $drainMs"
    }
    finish(track); mixer.stop()
    println("PASS recovery during silence drain restarts pause and focus drain deadlines")
}


private fun terminalReplayFocusRegression() {
    val lease = focusLease()
    lease.complete(lease.activity(5, SystemClock.elapsedRealtime())!!)
    val entered = CountDownLatch(1); val unblock = CountDownLatch(1)
    android.os.Process.hook = { name -> if (name.startsWith("AudioMixer")) { entered.countDown(); unblock.await() } }
    val mixer = AudioMixer(canRender = { lease.canRender(SystemClock.elapsedRealtime()) })
    val track = wrapper(mixer, false)
    track.write(pcm(240), 0, 960); track.pauseForIdle()
    mixer.start(); check(entered.await(1, TimeUnit.SECONDS))
    val replacement = ReplayDrainDevice(false)
    val working = java.util.concurrent.atomic.AtomicBoolean()
    val output = RecoveringPcmOutput(ReplayDrainDevice(true), {
        check(working.get()) { "route unavailable" }
        replacement
    }, SystemClock::elapsedRealtime, {})
    mixer.javaClass.getDeclaredField("output").apply { isAccessible = true }.set(mixer, output)
    android.os.Process.hook = null; unblock.countDown()
    try {
        waitFor("terminal replay is parked") { track.isQuiescent(SystemClock.elapsedRealtime()) }
        lease.release(5, lease.snapshot().getValue(5))
        working.set(true)
        track.preparePlayback()
        // AapAudio can be preempted between rearming the owner and recording new focus activity.
        Thread.sleep(40)
        check(replacement.replayAt < 0) { "Recovered speech played before the new focus lease existed" }
        lease.complete(lease.activity(5, SystemClock.elapsedRealtime())!!)
        waitFor("recovered speech after the new focus result") { replacement.replayAt >= 0 }
    } finally { finish(track); mixer.stop() }
    println("PASS terminal recovery of an idle-cycle prefix waits for the new focus lease")
}


private fun replayActivityRegression() {
    val lease = focusLease()
    val request = java.util.concurrent.atomic.AtomicReference<PlaybackFocusLease.Request>()
    val decoder = AudioDecoder()
    decoder.playbackCallbacks = AudioDecoder.PlaybackCallbacks(
        canRender = { lease.canRender(SystemClock.elapsedRealtime()) },
        registered = { id, owner -> lease.register(id, owner); Unit },
        retired = { id, owner -> lease.retire(id, owner); Unit },
        activity = { id, owner -> lease.activity(id, owner, SystemClock.elapsedRealtime())?.let { request.set(it) }; Unit }
    )
    val entered = CountDownLatch(1); val unblock = CountDownLatch(1)
    android.os.Process.hook = { name -> if (name.startsWith("AudioMixer")) { entered.countDown(); unblock.await() } }
    decoder.start(5, 3, 48000, 16, 2)
    val track = decoder.getTrack(5)!!
    val mixer = field(track, "mixer") as AudioMixer
    check(entered.await(1, TimeUnit.SECONDS))
    track.write(pcm(240), 0, 960); track.pauseForIdle()
    lease.complete(request.getAndSet(null))
    val first = ReplayDrainDevice(true).apply {
        beforeFailure = { lease.release(5, lease.snapshot().getValue(5)) }
    }
    val replacement = ReplayDrainDevice(false)
    val output = RecoveringPcmOutput(first, { replacement }, SystemClock::elapsedRealtime, {})
    mixer.javaClass.getDeclaredField("output").apply { isAccessible = true }.set(mixer, output)
    android.os.Process.hook = null; unblock.countDown()
    try {
        waitFor("software replay renews activity after focus was released") { request.get() != null }
        check(replacement.replayAt < 0)
        lease.complete(request.get())
        waitFor("replay follows reacquisition without another packet") { replacement.replayAt >= 0 }
    } finally { decoder.stop(); mixer.stop() }
    println("PASS recovered PCM renews focus activity without requiring another DATA or Start")
}

private fun retiredBeforeRegistrationRegression() {
    val handler = android.os.Handler
    handler.reset()
    val decoder = AudioDecoder()
    val manager = AudioManager()
    val audio = com.andrerinas.openheadunit.aap.AapAudio(decoder, manager,
        com.andrerinas.openheadunit.utils.Settings())
    val entered = CountDownLatch(1); val unblock = CountDownLatch(1)
    val dead = FixedWriteDevice(-2)
    var candidateMixer: AudioMixer? = null
    android.os.Process.hook = { name -> if (name.startsWith("AudioMixer")) { entered.countDown(); unblock.await() } }
    MediaCodec.startHook = {
        check(entered.await(1, TimeUnit.SECONDS))
        val mixer = field(decoder, "mixer") as AudioMixer
        candidateMixer = mixer
        val output = RecoveringPcmOutput(dead, { dead }, SystemClock::elapsedRealtime, {})
        mixer.javaClass.getDeclaredField("output").apply { isAccessible = true }.set(mixer, output)
        mixer.prepareChannel(channel(mixer))
        android.os.Process.hook = null; unblock.countDown()
        waitFor("initial output failure before lease registration") { dead.closed }
        check(!mixer.isRunning())
    }
    try {
        // A codec setup pauses construction before registered(), after its bank already exists.
        decoder.start(5, 3, 48000, 16, 2, isAac = true, staticAudioFocus = true)
        MediaCodec.startHook = null
        audio.preparePlayback(5); handler.runAll()
        repeat(10) { handler.delayed.poll()?.run(); handler.runAll() }
        val lease = field(audio, "playbackLease") as PlaybackFocusLease
        check(manager.focus.isEmpty() && lease.snapshot().isEmpty()) { "retired initial owner acquired focus" }
        check((field(decoder, "audioTracks") as Map<*, *>).isEmpty()) { "dead initial candidate was published" }
        check(candidateMixer?.isRunning() == false)
        decoder.start(5, 3, 48000, 16, 2, staticAudioFocus = false)
        audio.preparePlayback(5); handler.runAll()
        val fresh = decoder.getTrack(5)!!
        fresh.write(pcm(240), 0, 960); fresh.pauseForIdle()
        check(manager.focus.size == 1)
        waitFor("normal owner can play after rejected initial candidate") {
            AudioTrack.created.any { output -> output.samples.any { it.toInt() != 0 } }
        }
    } finally {
        MediaCodec.startHook = null
        android.os.Process.hook = null; unblock.countDown()
        decoder.stop(); audio.releaseAllFocus(); handler.runAll(); handler.reset()
    }
    println("PASS retirement before registration rejects the dead candidate and permits a fresh owner")
}

private fun aacProgressOwnershipRegression(csdReplacement: Boolean) {
    val handler = android.os.Handler
    handler.reset()
    val decoder = AudioDecoder()
    val audio = com.andrerinas.openheadunit.aap.AapAudio(decoder, AudioManager(),
        com.andrerinas.openheadunit.utils.Settings().apply { staticAudioFocus = true })
    val entered = CountDownLatch(1); val resume = CountDownLatch(1)
    val mode = if (csdReplacement) "CSD" else "watchdog"
    val callbackName = "old-progress-$mode"
    var callback: Thread? = null
    try {
        audio.noteSinkCodec(5, 2); audio.precreateAudioTrack(5); audio.preparePlayback(5)
        val track = decoder.getTrack(5)!!
        val old = field(track, "decoder") as MediaCodec
        fun data() {
            check(audio.process(com.andrerinas.openheadunit.aap.AapMessage(5,
                com.andrerinas.openheadunit.aap.protocol.proto.Media.MsgType.MEDIA_MESSAGE_DATA_VALUE,
                ByteArray(72))))
        }
        data()
        waitFor("original codec accepted input") { old.queued == 1 && field(track, "submitInFlight") == false }
        SystemClock.hook = {
            // The output bytes are already copied; progress has not yet been published.
            if (Thread.currentThread().name == callbackName) {
                entered.countDown(); resume.await()
            }
        }
        old.currentOutput = java.nio.ByteBuffer.wrap(pcm(240))
        callback = Thread({ old.callback!!.onOutputBufferAvailable(old, 0,
            MediaCodec.BufferInfo().apply { size = 960; presentationTimeUs = 77_000L }) }, callbackName)
        callback.start(); check(entered.await(2, TimeUnit.SECONDS))
        if (csdReplacement) {
            check(audio.process(com.andrerinas.openheadunit.aap.AapMessage(5,
                com.andrerinas.openheadunit.aap.protocol.proto.Media.MsgType.MEDIA_MESSAGE_CODEC_CONFIG_VALUE,
                byteArrayOf(0x14, 0x08, 0)))) // Same 16 kHz mono format, distinct padded CSD.
            data()
        } else {
            SystemClock.offsetMs += 1500
        }
        waitFor("replacement codec started after $mode") {
            (field(track, "decoder") as? MediaCodec)?.let { it !== old && it.callback != null } == true
        }
        val fresh = field(track, "decoder") as MediaCodec
        if (!csdReplacement) data()
        waitFor("replacement codec accepted input") { fresh.queued == 1 && field(track, "submitInFlight") == false }
        val watchdog = field(track, "progressWatchdog")!!
        val waitingSince = field(watchdog, "outputWaitingSince")
        check((waitingSince as Long) >= 0)
        val healthyUs = field(field(track, "aacRecovery")!!, "healthyOutputUs")
        val copiedMs = field(track, "lastOutputCopiedMs")
        val ptsUs = field(track, "lastOutputPtsUs")
        resume.countDown(); callback.join(3000); check(!callback.isAlive)
        check(field(field(track, "aacRecovery")!!, "healthyOutputUs") == healthyUs) {
            "$mode: retired output replenished replacement recovery budget"
        }
        check(field(watchdog, "outputWaitingSince") == waitingSince) {
            "$mode: retired codec output erased the replacement's watchdog"
        }
        check(field(track, "lastOutputCopiedMs") == copiedMs && field(track, "lastOutputPtsUs") == ptsUs) {
            "$mode: retired codec output changed replacement progress metadata"
        }
        check((field(track, "mixerChannel") as AudioMixer.Channel).buffer.depthFrames() == 0) {
            "$mode: retired codec PCM entered the replacement's bank"
        }
        SystemClock.hook = null
        SystemClock.offsetMs += 1500
        waitFor("replacement still recovers without more DATA or Stop") { field(track, "decoder") !== fresh }
        println("PASS old AAC progress cannot erase new codec watchdog or metadata after $mode replacement")
    } finally {
        resume.countDown(); callback?.join(3000); SystemClock.hook = null
        audio.releaseAllFocus(); handler.runAll(); decoder.stop(); handler.reset(); SystemClock.offsetMs = 0
    }
}

private fun codecFramingRegression() {
    val handler = android.os.Handler
    handler.reset()
    val decoder = AudioDecoder()
    val audio = com.andrerinas.openheadunit.aap.AapAudio(decoder, AudioManager(),
        com.andrerinas.openheadunit.utils.Settings())
    try {
        audio.noteSinkCodec(5, 4); audio.precreateAudioTrack(5)
        val adts = decoder.getTrack(5)!!
        val originalCodec = field(adts, "decoder") as MediaCodec
        check(originalCodec.outputFormat.getInteger(MediaFormat.KEY_IS_ADTS) == 1)
        audio.noteSinkCodec(5, 4); audio.precreateAudioTrack(5)
        check(decoder.getTrack(5) === adts && field(adts, "decoder") === originalCodec)
        println("PASS negotiated ADTS reaches MediaCodec and repeated ADTS Setup keeps its owner")
        originalCodec.callback!!.onError(originalCodec, MediaCodec.CodecException())
        waitFor("ADTS recovery creates a new codec") {
            (field(adts, "decoder") as? MediaCodec)?.let {
                it !== originalCodec && it.outputFormat.containsKey(MediaFormat.KEY_IS_ADTS)
            } == true
        }
        val recovered = field(adts, "decoder") as MediaCodec
        check(recovered.outputFormat.getInteger(MediaFormat.KEY_IS_ADTS) == 1)
        val createdBefore = AudioTrack.created.size
        audio.preparePlayback(5); handler.runAll()
        adts.write(ByteArray(64), 0, 64)
        waitFor("ADTS input after codec recovery") { recovered.queued == 1 }
        recovered.emit(pcm(240)); adts.pauseForIdle()
        waitFor("decoded ADTS output reaches the bank and device double") {
            AudioTrack.created.drop(createdBefore).any { output -> output.samples.any { it.toInt() != 0 } }
        }
        println("PASS codec recovery preserves ADTS framing and decoded PCM reaches playback")
        audio.noteSinkCodec(5, 2); audio.precreateAudioTrack(5)
        val raw = decoder.getTrack(5)!!
        check(raw !== adts && raw.builtCodec() == AudioSinkCodec.AAC_LC)
        check(!(field(raw, "decoder") as MediaCodec).outputFormat.containsKey(MediaFormat.KEY_IS_ADTS))
        audio.noteSinkCodec(5, 4); audio.precreateAudioTrack(5)
        val framed = decoder.getTrack(5)!!
        check(framed !== raw && framed.builtCodec() == AudioSinkCodec.AAC_LC_ADTS)
        check((field(framed, "decoder") as MediaCodec).outputFormat.getInteger(MediaFormat.KEY_IS_ADTS) == 1)
        println("PASS AAC raw and ADTS Setup transitions rebuild in both directions")
    } finally {
        decoder.stop(); audio.releaseAllFocus(); handler.runAll(); handler.reset()
    }
}

private fun delayedSetupRegression(beforeNewSession: Boolean) {
    val handler = android.os.Handler
    handler.reset()
    val decoder = AudioDecoder()
    val old = com.andrerinas.openheadunit.aap.AapAudio(decoder, AudioManager(),
        com.andrerinas.openheadunit.utils.Settings())
    old.noteSinkCodec(5, 1)
    val entered = CountDownLatch(1); val resume = CountDownLatch(1)
    val name = "LateSetup-$beforeNewSession"
    com.andrerinas.openheadunit.utils.AppLog.hook = { line ->
        if (Thread.currentThread().name == name && line.startsWith("AudioDecoder.start:")) {
            entered.countDown(); resume.await()
        }
    }
    val delayed = Thread({ old.precreateAudioTrack(5) }, name)
    var freshAudio: com.andrerinas.openheadunit.aap.AapAudio? = null
    try {
        delayed.start(); check(entered.await(1, TimeUnit.SECONDS))
        old.releaseAllFocus(); decoder.stop(); handler.runAll()
        if (beforeNewSession) {
            resume.countDown(); delayed.join(3000); check(!delayed.isAlive)
            check((field(decoder, "audioTracks") as Map<*, *>).isEmpty()) { "closed session published a delayed owner" }
        }
        val manager = AudioManager()
        freshAudio = com.andrerinas.openheadunit.aap.AapAudio(decoder, manager,
            com.andrerinas.openheadunit.utils.Settings())
        val createdBefore = AudioTrack.created.size
        freshAudio.noteSinkCodec(5, if (beforeNewSession) 1 else 2)
        freshAudio.precreateAudioTrack(5)
        val track = decoder.getTrack(5)!!
        freshAudio.preparePlayback(5); handler.runAll()
        if (!beforeNewSession) {
            resume.countDown(); delayed.join(3000); check(!delayed.isAlive)
            check(decoder.getTrack(5) === track && field(track, "isAac") == true) { "old Setup replaced the new AAC owner" }
        }
        if (beforeNewSession) track.write(pcm(240), 0, 960) else {
            val codec = field(track, "decoder") as MediaCodec
            track.write(ByteArray(64), 0, 64)
            waitFor("fresh AAC input after late Setup") { codec.queued == 1 }
            codec.emit(pcm(240))
        }
        track.pauseForIdle()
        waitFor("fresh session PCM renders after late Setup") {
            AudioTrack.created.drop(createdBefore).any { output -> output.samples.any { it.toInt() != 0 } }
        }
    } finally {
        resume.countDown(); delayed.join(3000)
        com.andrerinas.openheadunit.utils.AppLog.hook = null
        old.releaseAllFocus(); freshAudio?.releaseAllFocus(); decoder.stop(); handler.runAll(); handler.reset()
    }
    println("PASS delayed old Setup ${if(beforeNewSession) "before" else "after"} reconnection cannot publish or replace the fresh owner")
}

private fun retiredSessionCommandsRegression() {
    val handler = android.os.Handler
    handler.reset()
    val decoder = AudioDecoder()
    val old = com.andrerinas.openheadunit.aap.AapAudio(decoder, AudioManager(),
        com.andrerinas.openheadunit.utils.Settings().apply { guidanceVolumeOffset = 100 })
    val oldSession = decoder.captureSession()
    old.releaseAllFocus()
    val manager = AudioManager()
    val fresh = com.andrerinas.openheadunit.aap.AapAudio(decoder, manager,
        com.andrerinas.openheadunit.utils.Settings())
    try {
        fresh.noteSinkCodec(5, 2); fresh.precreateAudioTrack(5)
        val track = decoder.getTrack(5)!!
        val config = field(track, "incomingAacConfig")
        fresh.preparePlayback(5); handler.runAll()
        old.preparePlayback(5); old.stopAudio(5); old.pauseAllAudio(); old.restartAudio(); old.updateGains()
        old.noteSinkCodec(5, 1); old.precreateAudioTrack(5)
        old.process(com.andrerinas.openheadunit.aap.AapMessage(5, 1, byteArrayOf(0x11, 0x90.toByte(), 0)))
        old.process(com.andrerinas.openheadunit.aap.AapMessage(5, 0, ByteArray(72)))
        decoder.stop(5, oldSession); decoder.stop(oldSession)
        handler.runAll()
        check(decoder.getTrack(5) === track && field(track, "inputClosed") == false)
        check(field(track, "incomingAacConfig") === config && manager.focus.size == 1)
        check((field(track, "mixerChannel") as AudioMixer.Channel).gain == 1f)
        Thread.sleep(30)
        check((field(track, "decoder") as MediaCodec).queued == 0)
        old.releaseAllFocus(); handler.runAll()
        check(decoder.getTrack(5) === track && manager.focus.size == 1)
    } finally { fresh.releaseAllFocus(); decoder.stop(); handler.runAll(); handler.reset() }
    println("PASS retired session Start Stop DATA CSD gain sleep restart and late teardown leave the fresh owner intact")
}

private fun handoffRetirementBeforePublicationRegression() {
    val handler = android.os.Handler
    for (api in listOf(16, 33)) {
        android.os.Build.VERSION.SDK_INT = api; handler.reset()
        val decoder = AudioDecoder(); val manager = AudioManager()
        val audio = com.andrerinas.openheadunit.aap.AapAudio(decoder, manager,
            com.andrerinas.openheadunit.utils.Settings())
        audio.noteSinkCodec(5, 1); audio.precreateAudioTrack(5)
        audio.postProtocolFocusChange(3, 1, AudioManager.OnAudioFocusChangeListener {}); handler.runAll()
        // RELEASE runs before the queued initial playback acquire, while that Start has demand.
        audio.postProtocolFocusChange(3, 4, AudioManager.OnAudioFocusChangeListener {})
        audio.preparePlayback(5)
        val entered = CountDownLatch(1); val resume = CountDownLatch(1)
        val calls = java.util.concurrent.atomic.AtomicInteger()
        SystemClock.hook = {
            if (Thread.currentThread().name == "handoff-before-publication" && calls.incrementAndGet() == 2) {
                entered.countDown(); resume.await()
            }
        }
        val main = Thread({ handler.runAll() }, "handoff-before-publication").also { it.start() }
        try {
            check(entered.await(2, TimeUnit.SECONDS))
            check(field(audio, "playbackFocusRequest") == null && field(audio, "legacyPlaybackFocusListener") == null)
            audio.noteSinkCodec(5, 2); audio.precreateAudioTrack(5)
            check((field(audio, "playbackLease") as PlaybackFocusLease).snapshot().isEmpty())
            resume.countDown(); main.join(3000); check(!main.isAlive)
            handler.runAll(); check(manager.focus.isEmpty()) { "retired handoff stranded newly published focus" }
            SystemClock.hook = null
            val track = decoder.getTrack(5)!!
            audio.preparePlayback(5); handler.runAll()
            check(manager.focus.size == 1 && decoder.getTrack(5) === track)
        } finally {
            resume.countDown(); main.join(3000); SystemClock.hook = null
            audio.releaseAllFocus(); handler.runAll(); decoder.stop(); handler.reset()
        }
        println("PASS retirement before handoff resource publication releases current focus and permits fresh Start on API $api")
    }
    android.os.Build.VERSION.SDK_INT = 33
}

private fun drainedProtocolReleaseRegression() {
    val handler = android.os.Handler
    for (api in listOf(16, 33)) {
        android.os.Build.VERSION.SDK_INT = api; handler.reset()
        val decoder = AudioDecoder(); val manager = AudioManager()
        val audio = com.andrerinas.openheadunit.aap.AapAudio(decoder, manager,
            com.andrerinas.openheadunit.utils.Settings())
        try {
            audio.noteSinkCodec(5, 1); audio.precreateAudioTrack(5); audio.preparePlayback(5); handler.runAll()
            audio.postProtocolFocusChange(3, 1, AudioManager.OnAudioFocusChangeListener {}); handler.runAll()
            val stopped = decoder.getTrack(5)!!
            stopped.pauseForIdle()
            waitFor("empty Stop completes warmup/output drain") {
                decoder.isQuiescent(5, stopped.playbackOwner, SystemClock.elapsedRealtime())
            }
            val requests = manager.requestThreads.size
            audio.postProtocolFocusChange(3, 4, AudioManager.OnAudioFocusChangeListener {}); handler.runAll()
            check(manager.requestThreads.size == requests && manager.focus.isEmpty())
            check((field(audio, "playbackLease") as PlaybackFocusLease).snapshot().isEmpty())
            audio.preparePlayback(5); handler.runAll()
            check(manager.focus.size == 1) { "drained protocol release prevented fresh Start focus" }
        } finally { audio.releaseAllFocus(); handler.runAll(); decoder.stop(); handler.reset() }
        println("PASS drained Stop avoids protocol handoff acquisition and rearms fresh Start on API $api")
    }
    android.os.Build.VERSION.SDK_INT = 33
}

private fun drainPollRegression() {
    val handler = android.os.Handler
    val originalClock = SystemClock.offsetMs
    for (api in listOf(16, 33)) {
        android.os.Build.VERSION.SDK_INT = api; handler.reset()
        val decoder = AudioDecoder(); val manager = AudioManager()
        val audio = com.andrerinas.openheadunit.aap.AapAudio(decoder, manager,
            com.andrerinas.openheadunit.utils.Settings())
        try {
            audio.noteSinkCodec(5, 1); audio.precreateAudioTrack(5)
            // Each Start or DATA packet announces playback once more.
            repeat(5) { audio.preparePlayback(5) }
            handler.runAll()
            check(manager.focus.size == 1)
            val track = decoder.getTrack(5)!!
            track.write(pcm(240), 0, 960)
            check(handler.delayedMs.isNotEmpty() && handler.delayedMs.all { it == 500L }) {
                "open input queued a poll other than 500 ms: ${handler.delayedMs.toList()}"
            }
            SystemClock.offsetMs += 2000
            repeat(3) {
                val due = handler.delayed.toList(); handler.delayed.clear(); handler.delayedMs.clear()
                due.forEach { it.run() }; handler.runAll()
                check(handler.delayedMs.all { it == 500L }) { "open input left the slow poll: ${handler.delayedMs.toList()}" }
            }
            check(manager.focus.size == 1) { "a slow poll released focus of an open input" }
            handler.delayedMs.clear()
            audio.stopAudio(5); handler.runAll()
            check(handler.delayedMs.contains(50L)) { "Stop queued no 50 ms poll: ${handler.delayedMs.toList()}" }
            SystemClock.offsetMs += 2000
            waitFor("drained focus release after Stop") {
                handler.delayed.poll()?.run(); handler.runAll(); manager.focus.isEmpty()
            }
        } finally { audio.releaseAllFocus(); handler.runAll(); decoder.stop(); handler.reset(); SystemClock.offsetMs = originalClock }
        println("PASS open input keeps only the slow drain poll; Stop restores the 50 ms poll on API $api")
    }
    android.os.Build.VERSION.SDK_INT = 33
}

private fun protocolFocusHandoffClosureRegression() {
    val handler = android.os.Handler
    for (api in listOf(16, 33)) {
        android.os.Build.VERSION.SDK_INT = api; handler.reset()
        val decoder = AudioDecoder(); val manager = AudioManager()
        val old = com.andrerinas.openheadunit.aap.AapAudio(decoder, manager,
            com.andrerinas.openheadunit.utils.Settings())
        old.noteSinkCodec(5, 1); old.precreateAudioTrack(5); old.preparePlayback(5); handler.runAll()
        old.postProtocolFocusChange(3, 1, AudioManager.OnAudioFocusChangeListener {}); handler.runAll()
        val entered = CountDownLatch(1); val resume = CountDownLatch(1)
        manager.onRequest = { entered.countDown(); resume.await() }
        old.postProtocolFocusChange(3, 4, AudioManager.OnAudioFocusChangeListener {})
        val main = Thread({ handler.runAll() }, "handoff-main").also { it.start() }
        check(entered.await(1, TimeUnit.SECONDS))
        val fresh = com.andrerinas.openheadunit.aap.AapAudio(decoder, manager,
            com.andrerinas.openheadunit.utils.Settings())
        try {
            fresh.noteSinkCodec(5, 1); fresh.precreateAudioTrack(5); fresh.preparePlayback(5)
            val track = decoder.getTrack(5)!!
            manager.onRequest = null; resume.countDown(); main.join(3000); check(!main.isAlive)
            handler.runAll()
            check(manager.focus.size == 1 && manager.focus.single() === field(fresh, "playbackFocusListener"))
            old.releaseAllFocus(); handler.runAll()
            check(manager.focus.size == 1 && decoder.getTrack(5) === track)
        } finally {
            manager.onRequest = null; resume.countDown(); main.join(3000)
            old.releaseAllFocus(); fresh.releaseAllFocus(); handler.runAll(); decoder.stop(); handler.reset()
        }
        println("PASS protocol handoff in flight retires with its session and preserves the fresh owner on API $api")
    }
    android.os.Build.VERSION.SDK_INT = 33
}

private fun protocolPlaybackFocusRegression() {
    val handler = android.os.Handler
    val originalClock = SystemClock.offsetMs
    for (api in listOf(16, 33)) {
        for ((type, mode) in listOf(1 to PlaybackFocusPolicy.Mode.ALWAYS,
                2 to PlaybackFocusPolicy.Mode.ALWAYS, 1 to PlaybackFocusPolicy.Mode.NEVER)) {
            android.os.Build.VERSION.SDK_INT = api; handler.reset(); AudioTrack.blockWrites = true
            val decoder = AudioDecoder(); val manager = AudioManager()
            val audio = com.andrerinas.openheadunit.aap.AapAudio(decoder, manager,
                com.andrerinas.openheadunit.utils.Settings().apply { playbackFocusMode = mode })
            val createdBefore = AudioTrack.created.size
            try {
                audio.noteSinkCodec(5, 1); audio.precreateAudioTrack(5); audio.preparePlayback(5)
                handler.runAll()
                val track = decoder.getTrack(5)!!
                val playbackClient = field(audio, "playbackFocusListener")!!
                track.write(pcm(240), 0, 960); track.pauseForIdle()
                if (audio.shouldHonourProtocolFocusRequest(false)) {
                    audio.postProtocolFocusChange(3, type, AudioManager.OnAudioFocusChangeListener {})
                }
                handler.runAll()
                if (mode == PlaybackFocusPolicy.Mode.ALWAYS && type == 1) {
                    check(!manager.focus.contains(playbackClient)) { "permanent GAIN model did not evict playback" }
                }
                manager.onAbandon = {
                    if (mode == PlaybackFocusPolicy.Mode.ALWAYS) check(manager.focus.contains(playbackClient)) {
                        "protocol release left pending PCM without playback focus on API $api"
                    }
                }
                audio.postProtocolFocusChange(3, 4, AudioManager.OnAudioFocusChangeListener {})
                handler.runAll(); manager.onAbandon = null
                if (mode == PlaybackFocusPolicy.Mode.ALWAYS) {
                    check(manager.focus.size == 1 && manager.focus.contains(playbackClient))
                } else check(manager.focus.isEmpty()) { "NEVER acquired focus at protocol release" }
                AudioTrack.blockWrites = false
                waitFor("retained PCM after protocol release") {
                    AudioTrack.created.drop(createdBefore).any { it.samples.any { sample -> sample.toInt() != 0 } }
                }
                waitFor("final PCM write completion") {
                    (field(track, "mixerChannel") as AudioMixer.Channel).writePending == false
                }
                SystemClock.offsetMs = originalClock + 2000
                waitFor("ordinary drained focus release") {
                    handler.delayed.poll()?.run(); handler.runAll(); manager.focus.isEmpty()
                }
            } finally {
                manager.onAbandon = null; AudioTrack.blockWrites = false
                audio.releaseAllFocus(); handler.runAll(); decoder.stop(); handler.reset()
                SystemClock.offsetMs = originalClock
            }
            println("PASS protocol $type release preserves pending PCM and respects $mode focus on API $api")
        }
    }
    android.os.Build.VERSION.SDK_INT = 33
}

private fun duckForPromptsRegression() {
    val handler = android.os.Handler
    val mayDuck = AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
    val full = AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
    for (api in listOf(16, 33)) for (mode in listOf(PlaybackFocusPolicy.Mode.AUTO, PlaybackFocusPolicy.Mode.ALWAYS))
        for (duck in listOf(false, true)) {
            android.os.Build.VERSION.SDK_INT = api; handler.reset()
            val decoder = AudioDecoder(); val manager = AudioManager()
            val audio = com.andrerinas.openheadunit.aap.AapAudio(decoder, manager,
                com.andrerinas.openheadunit.utils.Settings().apply { playbackFocusMode = mode }, duckForPrompts = { duck })
            try {
                decoder.start(4, 3, 48000, 16, 2); decoder.start(6, 3, 48000, 16, 2)
                audio.preparePlayback(4); handler.runAll()
                check(manager.gains.toList() == listOf(if (duck) mayDuck else full)) { "prompt gain ${manager.gains}" }
                repeat(5) { audio.preparePlayback(6) }
                handler.runAll()
                check(manager.gains.toList() == if (duck) listOf(mayDuck, full) else listOf(full)) {
                    "media upgrade ${manager.gains} duck=$duck mode=$mode api=$api"
                }
                decoder.stop(6); handler.runAll()
                check(manager.gains.size == (if (duck) 2 else 1) && manager.focus.size == 1) { "downgrade or early release" }
                decoder.stop(4); handler.runAll()
                waitFor("focus released after the drain") {
                    handler.delayed.poll()?.run(); handler.runAll(); manager.focus.isEmpty()
                }
            } finally {
                audio.releaseAllFocus(); handler.runAll(); decoder.stop(); handler.reset()
            }
            println("PASS duckForPrompts=$duck upgrades once and releases on $mode API $api")
        }
    android.os.Build.VERSION.SDK_INT = 33
}

private fun duckUpgradeAfterLossRegression() {
    val handler = android.os.Handler
    android.os.Build.VERSION.SDK_INT = 33; handler.reset()
    val decoder = AudioDecoder(); val manager = AudioManager()
    val audio = com.andrerinas.openheadunit.aap.AapAudio(decoder, manager,
        com.andrerinas.openheadunit.utils.Settings().apply {
            playbackFocusMode = PlaybackFocusPolicy.Mode.ALWAYS }, duckForPrompts = { true })
    try {
        decoder.start(4, 3, 48000, 16, 2); decoder.start(6, 3, 48000, 16, 2)
        audio.preparePlayback(4); handler.runAll()
        audio.preparePlayback(6) // queues the upgrade
        (field(audio, "playbackFocusListener") as AudioManager.OnAudioFocusChangeListener)
            .onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        handler.runAll()
        check(manager.gains.toList() == listOf(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)) {
            "upgrade after loss: ${manager.gains}"
        }
    } finally { audio.releaseAllFocus(); handler.runAll(); decoder.stop(); handler.reset() }
    println("PASS a queued upgrade does nothing after AUDIOFOCUS_LOSS")
}

private fun duckUpgradeLatchAndDenialRegression() {
    val handler = android.os.Handler
    val originalClock = SystemClock.offsetMs
    android.os.Build.VERSION.SDK_INT = 33
    for (denied in listOf(false, true)) {
        handler.reset()
        val decoder = AudioDecoder(); val manager = AudioManager()
        val audio = com.andrerinas.openheadunit.aap.AapAudio(decoder, manager,
            com.andrerinas.openheadunit.utils.Settings().apply {
                playbackFocusMode = PlaybackFocusPolicy.Mode.AUTO }, duckForPrompts = { true })
        try {
            if (denied) manager.denyGain = { it == AudioManager.AUDIOFOCUS_GAIN_TRANSIENT }
            decoder.start(4, 3, 48000, 16, 2); decoder.start(6, 3, 48000, 16, 2)
            audio.preparePlayback(4); handler.runAll()
            SystemClock.offsetMs = originalClock + 10_000 // the prompt began long before the media
            repeat(20) { audio.preparePlayback(6); handler.runAll() }
            check(manager.gains.toList() == listOf(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)) { "upgrade attempts ${manager.gains} denied=$denied" }
            audio.stopAudio(6)
            check(field(audio, "selfDefeatingStops") == (if (denied) 0 else 1)) {
                "stop count ${field(audio, "selfDefeatingStops")} denied=$denied"
            }
        } finally {
            manager.denyGain = null; SystemClock.offsetMs = originalClock
            audio.releaseAllFocus(); handler.runAll(); decoder.stop(); handler.reset()
        }
        println("PASS late upgrade denied=$denied: one attempt per lease, stop counted when granted")
    }
}

private fun staticSessionFocusRegression() {
    val handler = android.os.Handler
    for (api in listOf(16, 19, 25, 33)) {
        android.os.Build.VERSION.SDK_INT = api; handler.reset()
        val manager = AudioManager()
        val decoder = AudioDecoder()
        val settings = com.andrerinas.openheadunit.utils.Settings().apply { staticAudioFocus = true }
        val connecting = com.andrerinas.openheadunit.aap.AapAudio(decoder, manager, settings)
        check(manager.focus.isEmpty()) // No service-owned focus before the handshake is ready.
        connecting.releaseAllFocus(); handler.runAll(); check(manager.focus.isEmpty())
        val old = com.andrerinas.openheadunit.aap.AapAudio(decoder, manager, settings)
        old.postProtocolFocusChange(3, 1, AudioManager.OnAudioFocusChangeListener {})
        handler.runAll(); check(manager.focus.size == 1)
        old.releaseAllFocus(); handler.runAll(); check(manager.focus.isEmpty())
        settings.staticAudioFocus = false
        settings.playbackFocusMode = PlaybackFocusPolicy.Mode.NEVER
        val fresh = com.andrerinas.openheadunit.aap.AapAudio(decoder, manager, settings)
        fresh.noteSinkCodec(5, 1); fresh.precreateAudioTrack(5)
        fresh.preparePlayback(5); handler.runAll()
        check(manager.focus.isEmpty() && decoder.playbackCallbacks.canRender())
        old.releaseAllFocus(); handler.runAll(); check(manager.focus.isEmpty())
        fresh.releaseAllFocus(); decoder.stop(); handler.runAll(); handler.reset()
        println("PASS static focus is session-owned before/after handshake and cannot survive a NEVER reconnect on API $api")
    }
    android.os.Build.VERSION.SDK_INT = 33
}

private fun protocolFocusIdentityRegression() {
    val handler = android.os.Handler
    for (api in listOf(16, 33)) {
        android.os.Build.VERSION.SDK_INT = api; handler.reset()
        val decoder = AudioDecoder(); val manager = AudioManager()
        val old = com.andrerinas.openheadunit.aap.AapAudio(decoder, manager,
            com.andrerinas.openheadunit.utils.Settings())
        var notified = -1
        repeat(2) { number ->
            old.postProtocolFocusChange(3, 2, AudioManager.OnAudioFocusChangeListener { notified = number })
        }
        handler.runAll()
        check(manager.focus.size == 1) { "transient protocol requests accumulated clients on API $api" }
        (manager.focus.single() as AudioManager.OnAudioFocusChangeListener).onAudioFocusChange(1)
        check(notified == 1)
        old.postProtocolFocusChange(3, 4, AudioManager.OnAudioFocusChangeListener {})
        handler.runAll(); check(manager.focus.isEmpty())
        // Even the same caller callback must produce distinct session-owned system clients.
        val sharedCallback = AudioManager.OnAudioFocusChangeListener {}
        old.postProtocolFocusChange(3, 2, sharedCallback); handler.runAll()
        val oldClient = manager.focus.single() as AudioManager.OnAudioFocusChangeListener
        val oldRequest = field(old, "audioFocusRequest") as android.media.AudioFocusRequest?
        val fresh = com.andrerinas.openheadunit.aap.AapAudio(decoder, manager,
            com.andrerinas.openheadunit.utils.Settings())
        try {
            fresh.postProtocolFocusChange(3, 2, sharedCallback); handler.runAll()
            check(manager.focus.size == 1 && manager.focus.single() !== oldClient)
            if (api >= 26) manager.abandonAudioFocusRequest(oldRequest!!) else manager.abandonAudioFocus(oldClient)
            check(manager.focus.size == 1) { "old system client release removed the fresh focus on API $api" }
            old.releaseAllFocus(); handler.runAll(); check(manager.focus.size == 1)
        } finally {
            old.releaseAllFocus(); fresh.releaseAllFocus(); handler.runAll(); decoder.stop(); handler.reset()
        }
        check(manager.focus.isEmpty())
        println("PASS protocol focus replaces its listener-owned client and isolates sessions on API $api")
    }
    android.os.Build.VERSION.SDK_INT = 33
}

private fun throwingSessionClosureRegression() {
    val decoder = AudioDecoder(); var notifications = 0
    val old = decoder.openSession(AudioDecoder.PlaybackCallbacks(onSessionClosed = {
        notifications++; error("deliberate session notification failure")
    }))
    decoder.start(5, 3, 48000, 16, 2, staticAudioFocus = true, session = old)
    val retired = decoder.getTrack(5, old)!!
    val fresh = decoder.openSession(AudioDecoder.PlaybackCallbacks())
    try {
        check(old.closed && notifications == 1 && field(retired, "isRunning") == false)
        check(decoder.getTrack(5, fresh) == null)
        decoder.closeSession(old); check(notifications == 1)
        decoder.start(5, 3, 48000, 16, 2, staticAudioFocus = true, session = fresh)
        check(decoder.getTrack(5, fresh) != null)
    } finally { decoder.closeSession(fresh); finish(retired) }
    println("PASS throwing session-close notification runs once and still retires tracks before fresh playback")
}

private fun protocolSessionClosureRegression() {
    val handler = android.os.Handler
    for (inFlight in listOf(false, true)) {
        handler.reset()
        val decoder = AudioDecoder()
        val manager = AudioManager()
        val old = com.andrerinas.openheadunit.aap.AapAudio(decoder, manager,
            com.andrerinas.openheadunit.utils.Settings())
        val entered = CountDownLatch(1); val resume = CountDownLatch(1)
        if (inFlight) manager.onRequest = { entered.countDown(); resume.await() }
        old.postProtocolFocusChange(3, 1, AudioManager.OnAudioFocusChangeListener {})
        val main = if (inFlight) Thread({ handler.runAll() }, "protocol-main").also { it.start() } else null
        if (inFlight) check(entered.await(1, TimeUnit.SECONDS))
        val fresh = com.andrerinas.openheadunit.aap.AapAudio(decoder, manager,
            com.andrerinas.openheadunit.utils.Settings())
        try {
            fresh.noteSinkCodec(5, 1); fresh.precreateAudioTrack(5)
            manager.onRequest = null; resume.countDown(); main?.join(3000)
            check(main?.isAlive != true)
            handler.runAll()
            check(manager.focus.isEmpty()) { "old protocol focus survived decoder session replacement" }
            fresh.preparePlayback(5); handler.runAll()
            val owner = decoder.getTrack(5)!!
            check(manager.focus.size == 1)
            old.releaseAllFocus(); handler.runAll()
            check(manager.focus.size == 1 && decoder.getTrack(5) === owner)
        } finally {
            manager.onRequest = null; resume.countDown(); main?.join(3000)
            old.releaseAllFocus(); fresh.releaseAllFocus(); handler.runAll(); decoder.stop(); handler.reset()
        }
        println("PASS ${if(inFlight) "in-flight" else "queued"} old protocol focus retires with its decoder session and preserves the fresh focus")
    }
}

/** Exercise the real Setup-to-bank path; direct buffer tests cannot catch per-channel caps. */
private fun audioLatencyPreferenceRegression() {
    val handler = android.os.Handler
    for (sdk in listOf(16, 33)) for (multiplier in listOf(1, 2, 4, 8, 16))
        for (codec in listOf(1, 2)) for (shared in listOf(false, true)) {
        Build.VERSION.SDK_INT = sdk
        handler.reset()
        val settings = com.andrerinas.openheadunit.utils.Settings().apply {
            audioLatencyMultiplier = multiplier
            staticAudioFocus = shared
            separateAudioStreams = !shared
            mediaAudioStream = 3
            guidanceAudioStream = 0
            systemAudioStream = 5
        }
        val decoder = AudioDecoder()
        val audio = com.andrerinas.openheadunit.aap.AapAudio(decoder, AudioManager(), settings)
        val renderGate = CountDownLatch(1)
        val previousPriorityHook = android.os.Process.hook
        android.os.Process.hook = { name ->
            previousPriorityHook?.invoke(name)
            if (name.startsWith("AudioMixer")) renderGate.await()
        }
        try {
            for (id in listOf(4, 5, 6)) {
                audio.noteSinkCodec(id, codec)
                audio.precreateAudioTrack(id)
                val track = checkNotNull(decoder.getTrack(id))
                val bank = (field(track, "mixerChannel") as AudioMixer.Channel).buffer
                val startupFloorMs = if (id == 6) 120L else 60L
                val requested = maxOf(startupFloorMs, AudioJitterBufferPolicy.targetMsFor(multiplier)) * 48
                check(bank.targetFrames().toLong() == requested) {
                    "sdk=$sdk channel=$id codec=$codec multiplier=$multiplier target=${bank.targetFrames()} requested=$requested"
                }
                if (codec == 1) {
                    // A 320-frame packet must retain its duration after the real advertised
                    // mono 16 kHz prompt / stereo 48 kHz music format reaches the converter.
                    val media = id == com.andrerinas.openheadunit.aap.protocol.Channel.ID_AUD
                    val input = ByteArray(320 * (if (media) 2 else 1) * 2) {
                        if (it % 2 == 0) 64 else 0
                    }
                    track.write(input, 0, input.size)
                    check(bank.depthFrames() == if (media) 320 else 960) {
                        "channel=$id source duration changed: bank=${bank.depthFrames()}"
                    }
                }
            }
        } finally {
            android.os.Process.hook = previousPriorityHook
            renderGate.countDown()
            audio.releaseAllFocus(); decoder.stop(); handler.runAll(); handler.reset()
        }
    }
    println("PASS all audio sinks honor each selected reserve through AapAudio Setup for PCM and AAC with shared and separate outputs on API 16/33")
}

/** Saving preferences must not combine new focus/codec choices with old output ownership. */
private fun audioSettingsRegression() {
    val handler = android.os.Handler
    val changes = listOf<Pair<String, (com.andrerinas.openheadunit.utils.Settings) -> Unit>>(
        "static focus" to { it.staticAudioFocus = true },
        "focus policy" to { it.playbackFocusMode = PlaybackFocusPolicy.Mode.NEVER },
        "separate streams" to { it.separateAudioStreams = true },
        "media route" to { it.mediaAudioStream = 4 },
        "guidance route" to { it.guidanceAudioStream = 3 },
        "system route" to { it.systemAudioStream = 3 },
        "media codec" to { it.useAacAudio = true },
        "sink disabled" to { it.enableAudioSink = false },
        "DSP route" to { it.attachHwDspEqualizer = true },
        "time correction" to { it.audioMatchingMode = AudioTimeCorrectionMode.WSOLA }
    )
    val cases = changes.map { (label, change) ->
        Triple(label, com.andrerinas.openheadunit.utils.Settings().apply {
            separateAudioStreams = label == "guidance route" || label == "system route"
        }, change)
    } + listOf(
        Triple("static to dynamic", com.andrerinas.openheadunit.utils.Settings().apply { staticAudioFocus = true },
            { settings: com.andrerinas.openheadunit.utils.Settings -> settings.staticAudioFocus = false }),
        Triple("AAC to PCM", com.andrerinas.openheadunit.utils.Settings().apply { useAacAudio = true },
            { settings: com.andrerinas.openheadunit.utils.Settings -> settings.useAacAudio = false })
    )
    for ((label, settings, change) in cases) {
        handler.reset()
        val channelId = when (label) {
            "guidance route" -> 4
            "media route", "time correction" -> 6
            else -> 5
        }
        val pcmPacket = pcm(if (channelId == 6) 240 else 120)
        val decoder = AudioDecoder()
        val manager = AudioManager()
        val old = com.andrerinas.openheadunit.aap.AapAudio(decoder, manager, settings)
        val original = old.sessionConfig
        val originalStream = old.streamFor(channelId)
        var fresh: com.andrerinas.openheadunit.aap.AapAudio? = null
        try {
            old.noteSinkCodec(channelId, if (settings.useAacAudio) 2 else 1); old.precreateAudioTrack(channelId)
            val originalTrack = decoder.getTrack(channelId)!!
            change(settings)
            check(old.sessionConfig == original && old.streamFor(channelId) == originalStream)
            check(old.needsSessionRestart()) { "$label was applied without renegotiation" }
            check(decoder.getTrack(channelId) === originalTrack) { "old tracks rebuilt before disconnect" }
            old.releaseAllFocus(); handler.runAll()
            check(manager.focus.isEmpty())
            // Same decoder, settings and process; only the projection session is replaced.
            val outputsBeforeReconnect = AudioTrack.created.size
            val current = com.andrerinas.openheadunit.aap.AapAudio(decoder, manager, settings).also { fresh = it }
            check(!current.needsSessionRestart())
            check(current.sessionConfig != original)
            current.noteSinkCodec(channelId, if (settings.useAacAudio) 2 else 1)
            current.precreateAudioTrack(channelId)
            check(decoder.getTrack(channelId) !== originalTrack && decoder.getTrack(channelId) != null)
            check(decoder.sinkCodecFor(channelId)?.isAac == settings.useAacAudio)
            current.preparePlayback(channelId); handler.runAll()
            old.releaseAllFocus(); handler.runAll()
            val track = decoder.getTrack(channelId)!!
            if (settings.useAacAudio) {
                val codec = field(track, "decoder") as MediaCodec
                track.write(ByteArray(64), 0, 64)
                waitFor("AAC input after settings reconnect") { codec.queued == 1 }
                codec.emit(pcmPacket)
            } else {
                track.write(pcmPacket, 0, pcmPacket.size)
            }
            current.stopAudio(channelId); handler.runAll()
            waitFor("non-silent output after changing $label") {
                AudioTrack.created.drop(outputsBeforeReconnect).any { output ->
                    output.samples.any { it.toInt() != 0 }
                }
            }
            val expectedStream = if (!settings.separateAudioStreams) settings.mediaAudioStream else when (channelId) {
                4 -> settings.guidanceAudioStream
                5 -> settings.systemAudioStream
                else -> settings.mediaAudioStream
            }
            check(AudioTrack.created.drop(outputsBeforeReconnect).all { it.stream == expectedStream }) {
                "$label did not reach the replacement output route $expectedStream"
            }
        } finally {
            old.releaseAllFocus(); fresh?.releaseAllFocus(); decoder.stop(); handler.runAll(); handler.reset()
        }
    }
    handler.reset()
    val settings = com.andrerinas.openheadunit.utils.Settings()
    val decoder = AudioDecoder()
    val audio = com.andrerinas.openheadunit.aap.AapAudio(decoder, AudioManager(), settings)
    try {
        audio.noteSinkCodec(5, 1); audio.precreateAudioTrack(5)
        val first = decoder.getTrack(5)!!
        settings.audioLatencyMultiplier = 8
        settings.audioQueueCapacity = 50
        settings.useAAudioOutput = true
        settings.systemVolumeOffset = -50
        check(!audio.needsSessionRestart())
        audio.restartAudio()
        check(decoder.getTrack(5) == null)
        audio.precreateAudioTrack(5)
        val resumed = decoder.getTrack(5)!!
        check(resumed !== first && resumed.builtCodec() == AudioSinkCodec.PCM)
        check((field(resumed, "mixerChannel") as AudioMixer.Channel).gain == 0.5f)
        audio.preparePlayback(5); handler.runAll()
        check(decoder.playbackCallbacks.canRender())
    } finally { audio.releaseAllFocus(); decoder.stop(); handler.runAll(); handler.reset() }
    println("PASS session snapshots preserve focus/routing/format until replacement; local output changes retain the negotiated codec")
}


/** Retained speech must restart its output and focus without another packet or Start. */
private fun automaticPromptRecoveryRegression() {
    val lease = focusLease()
    lease.complete(lease.activity(5, SystemClock.elapsedRealtime())!!)
    val reacquired = java.util.concurrent.atomic.AtomicInteger()
    val mixer = AudioMixer(canRender = { lease.canRender(SystemClock.elapsedRealtime()) },
        onRecoveryActivity = {
            lease.activity(5, SystemClock.elapsedRealtime())?.let {
                reacquired.incrementAndGet()
                lease.complete(it)
            }
        })
    val track = wrapper(mixer, false)
    AudioTrack.failMinimum = true
    try {
        mixer.start()
        track.write(pcm(240), 0, 960)
        track.pauseForIdle()
        waitFor("output enters bounded recovery cooldown") {
            (field(mixer, "output") as RecoveringPcmOutput).isParked
        }
        lease.release(5, lease.snapshot().getValue(5))
        val before = AudioTrack.created.size
        AudioTrack.failMinimum = false
        SystemClock.offsetMs += 2000
        waitFor("cooldown reacquires focus and resumes the existing prompt without Start") {
            AudioTrack.created.drop(before).any { it.samples.any { sample -> sample.toInt() != 0 } }
        }
        check(reacquired.get() == 1)
        waitFor("recovered short prompt drains") { track.isQuiescent(SystemClock.elapsedRealtime()) }
    } finally {
        AudioTrack.failMinimum = false
        finish(track)
        mixer.stop()
        SystemClock.offsetMs = 0
    }
    println("PASS pending prompt recovers after cooldown, reacquires focus and drains without another Start")
}

private fun silentRecoveryRegression(keepActive: Boolean) {
    val allowed = java.util.concurrent.atomic.AtomicBoolean(true)
    val reacquired = java.util.concurrent.atomic.AtomicInteger()
    val mixer = AudioMixer(keepOutputActive = keepActive, canRender = { allowed.get() }, onRecoveryActivity = {
        reacquired.incrementAndGet(); allowed.set(true)
    })
    val track = wrapper(mixer, false)
    try {
        // The initial warmup creates the output before we feed the short prompt.
        mixer.start()
        track.preparePlayback()
        waitFor("output opened for silent-tail failure") { field(mixer, "output")?.let {
            (it as RecoveringPcmOutput).writtenFrames >= 0
        } == true }
        val raw = AudioTrack.created.last()
        var heardPcm = false
        raw.writeHook = { data, offset, count ->
            val real = (offset until offset + count).any { data[it].toInt() != 0 }
            if (real) heardPcm = true
            if (heardPcm && !real) { AudioTrack.failMinimum = true; -6 } else null
        }
        track.write(pcm(240), 0, 960)
        track.pauseForIdle()
        waitFor("silent tail parks failed output") {
            (field(mixer, "output") as RecoveringPcmOutput).isTerminal
        }
        allowed.set(false)
        val opens = AudioTrack.minimumQueries
        SystemClock.offsetMs += 60_000
        if (!keepActive) {
            waitFor("silence-only failure becomes quiescent") { track.isQuiescent(SystemClock.elapsedRealtime()) }
        } else {
            // Static mode deliberately keeps rendering silent cycles; writePending need not
            // become observably false between them. Check pacing, not dynamic focus release.
            waitFor("keep-active output has only silence left") { channel(mixer).buffer.isIdle() }
        }
        val clockReads = java.util.concurrent.atomic.AtomicInteger()
        SystemClock.hook = {
            if (Thread.currentThread().name.startsWith("AudioMixer-")) clockReads.incrementAndGet()
        }
        Thread.sleep(500)
        SystemClock.hook = null
        check(clockReads.get() < 1000) { "unpaced silent mixer: ${clockReads.get()} clock reads in 500ms" }
        check(reacquired.get() == 0 && AudioTrack.minimumQueries == opens)
        check(mixer.isRunning())
    } finally {
        SystemClock.hook = null
        AudioTrack.failMinimum = false; finish(track); mixer.stop(); SystemClock.offsetMs = 0
    }
    println("PASS failed silent tail stays paced without reopening or reacquiring focus (keepActive=$keepActive)")
}

private fun bufferTuningRecoveryMarkerRegression() {
    val mixer = AudioMixer(keepOutputActive = true)
    val track = wrapper(mixer, false)
    try {
        mixer.start()
        track.write(pcm(240), 0, 960)
        track.pauseForIdle()
        waitFor("short prompt submitted before tuning failure") { channel(mixer).lastOutputFrame > 0 }
        val raw = AudioTrack.created.last()
        raw.bufferHook = {
            // Model a long-lived old output. This executes on the output owner, after the
            // cycle has stamped its marker, just before tuning forces an out-of-write reopen.
            channel(mixer).lastOutputFrame = 48_000L * 60 * 60
            error("audio server died during buffer tuning")
        }
        raw.bufferSizeInFrames += 480
        waitFor("tuning replaces the old output") { raw.closed && AudioTrack.created.last() !== raw }
        waitFor("old frame clock cannot hold replacement focus") {
            channel(mixer).outputConsumed && track.isQuiescent(SystemClock.elapsedRealtime())
        }
        check(mixer.isRunning())
    } finally { finish(track); mixer.stop() }
    println("PASS output replacement during buffer tuning retires the old device's drain marker")
}

private fun boundedPromptRecoveryRegression() {
    val allowed = java.util.concurrent.atomic.AtomicBoolean(true)
    val reacquired = java.util.concurrent.atomic.AtomicInteger()
    val mixer = AudioMixer(canRender = { allowed.get() }, onRecoveryActivity = {
        reacquired.incrementAndGet(); allowed.set(true)
    })
    val track = wrapper(mixer, false)
    AudioTrack.failMinimum = true
    try {
        mixer.start()
        track.write(pcm(240), 0, 960)
        track.pauseForIdle()
        waitFor("initial recovery parks") { (field(mixer, "output") as RecoveringPcmOutput).isParked }
        repeat(3) { burst ->
            allowed.set(false)
            val before = AudioTrack.minimumQueries
            SystemClock.offsetMs += 10_000
            waitFor("automatic burst $burst ends") {
                AudioTrack.minimumQueries >= before + 3 &&
                    (field(mixer, "output") as RecoveringPcmOutput).isParked
            }
        }
        val opens = AudioTrack.minimumQueries
        check(reacquired.get() == 3)
        allowed.set(false)
        SystemClock.offsetMs += 1_000_000
        Thread.sleep(250)
        check(reacquired.get() == 3 && AudioTrack.minimumQueries == opens)
        check(track.isQuiescent(SystemClock.elapsedRealtime()))
    } finally {
        AudioTrack.failMinimum = false; finish(track); mixer.stop(); SystemClock.offsetMs = 0
    }
    println("PASS exhausted automatic retries stop reopening and interrupting focus until a fresh Start")
}

/** Real callback -> PCM conversion -> recovery policy, including unusable output. */
private fun aacHealthyProgressRegression() {
    val mixer = AudioMixer(audioLatencyMultiplier = 2)
    val track = wrapper(mixer)
    val codec = field(track, "decoder") as MediaCodec
    val recovery = field(track, "aacRecovery") as AacDecoderRecovery
    try {
        synchronized(field(track, "codecOutputLock")!!) {
            synchronized(recovery) {
                recovery.request(); check(recovery.next(0) == AacDecoderRecovery.Action.REBUILD)
                repeat(90) { tick ->
                    SystemClock.offsetMs = tick * 100L
                    codec.emit(pcm(4800))
                }
                check((field(recovery, "healthyOutputUs") as Long) > 0)
                codec.emit(ByteArray(3)) // Not one complete stereo PCM frame.
                check(recovery.pending && field(recovery, "healthyOutputUs") == 0L) {
                    "Rejected PCM must break healthy progress and request bounded recovery"
                }
            }
        }
        waitFor("rejected async PCM triggers a replacement") { field(track, "decoder")?.let { it !== codec } == true }
        val fresh = field(track, "decoder") as MediaCodec
        waitFor("replacement async format is ready") { (field(track, "outputFormatState") as AacOutputFormat).acceptsOutput }
        val attempts = recovery.attempts
        codec.emit(ByteArray(3))
        check(!recovery.pending && recovery.attempts == attempts) { "Retired callback requested recovery" }
        repeat(101) { tick ->
            SystemClock.offsetMs = 20_000 + tick * 100L
            fresh.emit(pcm(4800))
        }
        check(recovery.attempts == 0) { "Successful PCM handoff did not replenish retries" }
        println("PASS rejected async PCM recovers, retired output is ignored, healthy output earns retries")
    } finally {
        finish(track); SystemClock.offsetMs = 0
    }
}

private fun aacHealthySyncProgressRegression(sdk: Int) {
    val originalSdk = Build.VERSION.SDK_INT
    Build.VERSION.SDK_INT = sdk
    val mixer = AudioMixer(audioLatencyMultiplier = 2)
    val track = wrapper(mixer)
    var codec = field(track, "decoder") as MediaCodec
    val recovery = field(track, "aacRecovery") as AacDecoderRecovery
    try {
        synchronized(recovery) {
            recovery.request(); check(recovery.next(0) == AacDecoderRecovery.Action.REBUILD)
        }
        val rejected = codec
        rejected.syncOutputs.offer(ByteArray(3))
        waitFor("API$sdk rejected PCM triggers a replacement") {
            field(track, "decoder")?.let { it !== rejected } == true
        }
        codec = field(track, "decoder") as MediaCodec
        check(synchronized(recovery) { field(recovery, "healthyOutputUs") == 0L })
        repeat(101) { tick ->
            SystemClock.offsetMs = 20_000 + tick * 100L
            val before = synchronized(recovery) { field(recovery, "healthyOutputUs") as Long }
            codec.syncOutputs.offer(pcm(4800))
            waitFor("API$sdk synchronous PCM reaches recovery policy") {
                synchronized(recovery) {
                    recovery.attempts == 0 || (field(recovery, "healthyOutputUs") as Long) > before
                }
            }
        }
        check(recovery.attempts == 0)
        println("PASS API$sdk synchronous output earns a fresh AAC retry budget")
    } finally {
        finish(track); Build.VERSION.SDK_INT = originalSdk; SystemClock.offsetMs = 0
    }
}
