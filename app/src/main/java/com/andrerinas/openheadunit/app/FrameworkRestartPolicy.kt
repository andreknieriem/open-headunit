package com.andrerinas.openheadunit.app

/** When a phone was last put on our WiFi Direct group: on which kernel boot, and by which process. */
data class PhoneOnGroupMark(val bootId: String, val pid: Int, val atElapsedMs: Long) {
    fun encode(): String = "$bootId|$pid|$atElapsedMs"

    companion object {
        fun decode(text: String?): PhoneOnGroupMark? {
            val parts = text?.split('|')?.takeIf { it.size == 3 } ?: return null
            return PhoneOnGroupMark(
                bootId = parts[0].ifEmpty { return null },
                pid = parts[1].toIntOrNull() ?: return null,
                atElapsedMs = parts[2].toLongOrNull() ?: return null
            )
        }
    }
}

/**
 * Whether Android itself restarted because a phone was on our WiFi Direct group. Some units' WiFi
 * Direct does that, and it looks like an app crash: the process dies with no stack of its own.
 */
object FrameworkRestartPolicy {

    /** From the mark to the boot broadcast took 14 to 40 s on every restart we have a log of. */
    const val WINDOW_MS = 90_000L

    /** From here Android also sends the boot broadcasts when a force-stopped app first starts. */
    private const val BOOT_BROADCAST_ON_FIRST_START_SDK = 35

    /**
     * Judged at a boot broadcast. The same [bootId] means the kernel never went down, so a power cut
     * is not a restart. The same [pid] means our process lived, so this is a slow first boot.
     */
    fun restarted(mark: PhoneOnGroupMark?, bootId: String?, pid: Int, nowElapsedMs: Long, sdkInt: Int): Boolean =
        sdkInt < BOOT_BROADCAST_ON_FIRST_START_SDK && awaitsVerdict(mark, bootId, pid, nowElapsedMs)

    /**
     * Whether a new mark must leave [mark] alone: another process of this boot wrote it, and its boot
     * broadcast can still come. As the home screen we can start, and get the phone back, before it.
     */
    fun awaitsVerdict(mark: PhoneOnGroupMark?, bootId: String?, pid: Int, nowElapsedMs: Long): Boolean =
        mark != null && mark.bootId == bootId && mark.pid != pid &&
            nowElapsedMs - mark.atElapsedMs in 0..WINDOW_MS
}
