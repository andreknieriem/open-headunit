package com.andrerinas.openheadunit.utils

import com.andrerinas.openheadunit.utils.NwdWhitelistPolicy.Change
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NwdWhitelistPolicyTest {
    private val ours = "com.andrerinas.headunitrevived"

    @Test fun `unset, null and empty lists get our entry`() {
        for (raw in listOf(null, "", "  ", "[]")) {
            assertEquals(
                Change.Write("[$ours]", "[Open Headunit]"),
                NwdWhitelistPolicy.add(raw, raw, ours, "Open Headunit")
            )
        }
    }

    @Test fun `one other entry stays first and ours follows in both lists`() {
        assertEquals(
            Change.Write("[com.maps,$ours]", "[Maps,Open Headunit]"),
            NwdWhitelistPolicy.add("[com.maps]", "[Maps]", ours, "Open Headunit")
        )
    }

    @Test fun `an entry already there is left alone`() {
        assertEquals(Change.Unchanged, NwdWhitelistPolicy.add("[com.maps,$ours]", "[Maps,Open Headunit]", ours, "Open Headunit"))
    }

    @Test fun `a full list changes nothing`() {
        assertEquals(Change.Full, NwdWhitelistPolicy.add("[a,b,c]", "[A,B,C]", ours, "Open Headunit"))
    }

    @Test fun `a full list that holds us is not full`() {
        assertEquals(Change.Unchanged, NwdWhitelistPolicy.add("[a,b,$ours]", "[A,B,O]", ours, "O"))
    }

    @Test fun `lists of unequal length change nothing, add or remove`() {
        assertEquals(Change.UnequalLengths, NwdWhitelistPolicy.add("[a,b]", "[A]", ours, "O"))
        assertEquals(Change.UnequalLengths, NwdWhitelistPolicy.add("[a]", null, ours, "O"))
    }

    @Test fun `a format that does not parse changes nothing`() {
        for (bad in listOf("a,b", "[a,,b]", "[a,b", "a]", "[a,[b]]", "[a,]")) {
            assertEquals(bad, Change.BadFormat, NwdWhitelistPolicy.add(bad, "[A]", ours, "O"))
            assertEquals(bad, Change.BadFormat, NwdWhitelistPolicy.remove("[a]", bad, ours, "O"))
        }
    }

    @Test fun `remove takes only our entry, at the same place in both lists, and keeps the order`() {
        assertEquals(
            Change.Write("[a,c]", "[A,C]"),
            NwdWhitelistPolicy.remove("[a,$ours,c]", "[A,O,C]", ours, "O")
        )
        assertEquals(Change.Write("[]", "[]"), NwdWhitelistPolicy.remove("[$ours]", "[O]", ours, "O"))
    }

    @Test fun `remove with us absent is no change`() {
        assertEquals(Change.Unchanged, NwdWhitelistPolicy.remove("[a,b]", "[A,B]", ours, "O"))
        assertEquals(Change.Unchanged, NwdWhitelistPolicy.remove(null, null, ours, "O"))
    }

    @Test fun `a package name that only starts like ours is not ours`() {
        assertEquals(Change.Unchanged, NwdWhitelistPolicy.remove("[$ours.beta]", "[B]", ours, "O"))
        assertFalse(NwdWhitelistPolicy.isListed("[$ours.beta]", ours))
    }

    @Test fun `a label with a comma or bracket cannot break the list`() {
        val write = NwdWhitelistPolicy.add(null, null, ours, "Open, [Headunit]") as Change.Write
        assertEquals(1, NwdWhitelistPolicy.parse(write.names)!!.size)
        assertEquals(1, NwdWhitelistPolicy.parse(write.packages)!!.size)
    }

    @Test fun `parse tolerates spaces and the listed state follows the stored text`() {
        assertEquals(listOf("a", "b"), NwdWhitelistPolicy.parse(" [ a , b ] "))
        assertNull(NwdWhitelistPolicy.parse("x"))
        assertTrue(NwdWhitelistPolicy.isListed("[a, $ours]", ours))
        assertFalse(NwdWhitelistPolicy.isListed(null, ours))
        assertFalse(NwdWhitelistPolicy.isListed("garbage", ours))
    }

    @Test fun `an add cut off between its two writes is finished by an add and undone by a remove`() {
        // names written first and longer by exactly our label
        assertEquals(
            Change.Write("[a,$ours]", "[A,Open Headunit]"),
            NwdWhitelistPolicy.add("[a]", "[A,Open Headunit]", ours, "Open Headunit")
        )
        assertEquals(
            Change.Write("[a]", "[A]"),
            NwdWhitelistPolicy.remove("[a]", "[A,Open Headunit]", ours, "Open Headunit")
        )
        assertEquals(
            Change.Write("[$ours]", "[Open Headunit]"),
            NwdWhitelistPolicy.add(null, "[Open Headunit]", ours, "Open Headunit")
        )
    }

    @Test fun `names that are longer by something other than our label stay unequal`() {
        assertEquals(Change.UnequalLengths, NwdWhitelistPolicy.add("[a]", "[A,Other]", ours, "Open Headunit"))
        assertEquals(Change.UnequalLengths, NwdWhitelistPolicy.remove("[a]", "[A,Other]", ours, "Open Headunit"))
        assertEquals(Change.UnequalLengths, NwdWhitelistPolicy.add("[a]", "[Open Headunit,A]", ours, "Open Headunit"))
        assertEquals(Change.UnequalLengths, NwdWhitelistPolicy.add("[a,$ours]", "[A,B,Open Headunit]", ours, "Open Headunit"))
    }

    // The old expectation here, UnequalLengths for remove("[a,$ours]", "[A]"), held the bug: a remove cut off
    // after its names write left the switch on and every tap refused.
    @Test fun `a remove cut off after its names write is finished by a remove and undone by an add`() {
        // our entry last
        assertEquals(Change.Write("[a]", "[A]"), NwdWhitelistPolicy.remove("[a,$ours]", "[A]", ours, "O"))
        assertEquals(Change.Write("[a,$ours]", "[A,O]"), NwdWhitelistPolicy.add("[a,$ours]", "[A]", ours, "O"))
        // our entry in the middle
        assertEquals(Change.Write("[a,c]", "[A,C]"), NwdWhitelistPolicy.remove("[a,$ours,c]", "[A,C]", ours, "O"))
        assertEquals(Change.Write("[a,$ours,c]", "[A,O,C]"), NwdWhitelistPolicy.add("[a,$ours,c]", "[A,C]", ours, "O"))
        // our entry first
        assertEquals(Change.Write("[$ours,b]", "[O,B]"), NwdWhitelistPolicy.add("[$ours,b]", "[B]", ours, "O"))
    }

    @Test fun `packages longer by one without our package, or names that hold our label, stay unequal`() {
        assertEquals(Change.UnequalLengths, NwdWhitelistPolicy.remove("[a,b]", "[A]", ours, "O"))
        assertEquals(Change.UnequalLengths, NwdWhitelistPolicy.add("[a,$ours]", "[O]", ours, "O"))
        assertEquals(Change.UnequalLengths, NwdWhitelistPolicy.remove("[a,$ours,c]", "[A]", ours, "O"))
    }
}
