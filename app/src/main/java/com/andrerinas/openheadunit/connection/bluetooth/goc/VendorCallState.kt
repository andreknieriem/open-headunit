package com.andrerinas.openheadunit.connection.bluetooth.goc

/** Whether `com.bt.bc03` reports a call. It rings while the audio mode still reads normal. */
class VendorCallState {

    @Volatile private var upAtMs: Long? = null

    fun onAction(action: String?, nowMs: Long) {
        when (action) {
            ACTION_INCOMING, ACTION_OUTGOING, ACTION_ONLINE -> upAtMs = nowMs
            ACTION_END, ACTION_HFP_ESTABLISHED, ACTION_HFP_RELEASE -> upAtMs = null
        }
    }

    /** A mark expires, so a lost end event cannot hold a dead link. */
    fun isUp(nowMs: Long): Boolean = upAtMs?.let { nowMs - it < MAX_MS } ?: false

    companion object {
        const val MAX_MS = 120_000L

        const val ACTION_INCOMING = "com.bt.ACTION_BT_INCOMING_CALL"
        const val ACTION_OUTGOING = "com.bt.ACTION_BT_OUTGOING_CALL"
        const val ACTION_ONLINE = "com.bt.ACTION_BT_BEGIN_CALL_ONLINE"
        const val ACTION_END = "com.bt.ACTION_BT_END_CALL"
        const val ACTION_HFP_ESTABLISHED = "com.bt.ACTION_BT_HFP_ESTABLISHED"
        const val ACTION_HFP_RELEASE = VendorBtRetryLoopDetector.ACTION_HFP_RELEASE
    }
}
