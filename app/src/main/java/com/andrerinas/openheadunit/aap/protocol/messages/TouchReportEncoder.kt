package com.andrerinas.openheadunit.aap.protocol.messages

import com.andrerinas.openheadunit.aap.AapMessage
import com.andrerinas.openheadunit.aap.protocol.MsgType
import com.andrerinas.openheadunit.utils.Utils

/** One touch InputReport, framed as AapMessage frames it, with no protobuf objects per event. */
internal object TouchReportEncoder {
    private const val TIMESTAMP_TAG = 0x08
    private const val TOUCH_EVENT_TAG = 0x1a
    private const val POINTER_TAG = 0x0a
    private const val ACTION_INDEX_TAG = 0x10
    private const val ACTION_TAG = 0x18
    private const val X_TAG = 0x08
    private const val Y_TAG = 0x10
    private const val ID_TAG = 0x18

    /** Pointers are (id, x, y). */
    fun frame(channel: Int, flags: Byte, type: Int, timestampNs: Long, action: Int, actionIndex: Int,
              pointers: Iterable<Triple<Int, Int, Int>>): ByteArray {
        var touchSize = varintSize(unsigned(actionIndex)) + 1 + varintSize(action.toLong()) + 1
        for (p in pointers) {
            val pointerSize = pointerSize(p)
            touchSize += 1 + varintSize(pointerSize.toLong()) + pointerSize
        }
        val reportSize = 1 + varintSize(timestampNs) + 1 + varintSize(touchSize.toLong()) + touchSize
        val out = ByteArray(AapMessage.HEADER_SIZE + MsgType.SIZE + reportSize)
        out[0] = channel.toByte()
        out[1] = flags
        Utils.intToBytes(reportSize + MsgType.SIZE, 2, out)
        out[4] = (type shr 8).toByte()
        out[5] = (type and 0xFF).toByte()
        var i = AapMessage.HEADER_SIZE + MsgType.SIZE
        out[i++] = TIMESTAMP_TAG.toByte()
        i = putVarint(out, i, timestampNs)
        out[i++] = TOUCH_EVENT_TAG.toByte()
        i = putVarint(out, i, touchSize.toLong())
        for (p in pointers) {
            out[i++] = POINTER_TAG.toByte()
            i = putVarint(out, i, pointerSize(p).toLong())
            out[i++] = X_TAG.toByte()
            i = putVarint(out, i, unsigned(p.second))
            out[i++] = Y_TAG.toByte()
            i = putVarint(out, i, unsigned(p.third))
            out[i++] = ID_TAG.toByte()
            i = putVarint(out, i, unsigned(p.first))
        }
        out[i++] = ACTION_INDEX_TAG.toByte()
        i = putVarint(out, i, unsigned(actionIndex))
        out[i++] = ACTION_TAG.toByte()
        i = putVarint(out, i, action.toLong())
        check(i == out.size)
        return out
    }

    // A uint32 is read as unsigned, so a negative Int takes five bytes. An int32 or enum
    // sign-extends to 64 bits and takes ten.
    private fun unsigned(v: Int): Long = v.toLong() and 0xFFFFFFFFL

    private fun pointerSize(p: Triple<Int, Int, Int>): Int =
        3 + varintSize(unsigned(p.second)) + varintSize(unsigned(p.third)) + varintSize(unsigned(p.first))

    private fun varintSize(value: Long): Int {
        var v = value
        var n = 1
        while (v and 0x7FL.inv() != 0L) { n++; v = v ushr 7 }
        return n
    }

    private fun putVarint(out: ByteArray, at: Int, value: Long): Int {
        var v = value
        var i = at
        while (v and 0x7FL.inv() != 0L) {
            out[i++] = ((v and 0x7F) or 0x80).toByte()
            v = v ushr 7
        }
        out[i++] = v.toByte()
        return i
    }
}
