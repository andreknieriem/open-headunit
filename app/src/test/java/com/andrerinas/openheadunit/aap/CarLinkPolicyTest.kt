package com.andrerinas.openheadunit.aap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** One head unit that rides in a car and on a two-wheeler: which of them a session is announced as. */
class CarLinkPolicyTest {

    private val car = VehicleTypePolicy.CAR
    private val moto = VehicleTypePolicy.MOTORCYCLE

    @Test
    fun `with no car Bluetooth named the pick is all there is`() {
        assertFalse(CarLinkPolicy.isCar(named = false, up = true, sinceSeenMs = 0))
        assertEquals(moto, CarLinkPolicy.vehicleType(moto, isCar = false))
        assertEquals(car, CarLinkPolicy.vehicleType(car, isCar = false))
    }

    @Test
    fun `the car's Bluetooth being connected makes it the car whatever was picked`() {
        assertTrue(CarLinkPolicy.isCar(named = true, up = true, sinceSeenMs = null))
        assertEquals(car, CarLinkPolicy.vehicleType(moto, isCar = true))
        assertEquals(car, CarLinkPolicy.vehicleType(VehicleTypePolicy.TRUCK, isCar = true))
    }

    @Test
    fun `without it the two-wheeler pick stands`() {
        assertFalse(CarLinkPolicy.isCar(named = true, up = false, sinceSeenMs = null))
        // Unreadable is not evidence of a car either; the late link corrects it if it is one.
        assertFalse(CarLinkPolicy.isCar(named = true, up = null, sinceSeenMs = null))
        assertEquals(moto, CarLinkPolicy.vehicleType(moto, isCar = false))
    }

    @Test
    fun `a stereo seen a short while ago still counts, so a stop does not cost a restart`() {
        assertTrue(CarLinkPolicy.isCar(named = true, up = false, sinceSeenMs = 0))
        assertTrue(CarLinkPolicy.isCar(named = true, up = false, sinceSeenMs = CarLinkPolicy.MEMORY_MS - 1))
        assertFalse(CarLinkPolicy.isCar(named = true, up = false, sinceSeenMs = CarLinkPolicy.MEMORY_MS))
        // The clock restarts with the unit, so a sighting from before a reboot reads as negative.
        assertFalse(CarLinkPolicy.isCar(named = true, up = false, sinceSeenMs = -5_000))
    }

    @Test
    fun `a session that went out as a two-wheeler starts again when the stereo turns up`() {
        assertTrue(CarLinkPolicy.restartsSession(announced = moto, wanted = car))
    }

    @Test
    fun `a session that already is the car is left alone, and so is no session at all`() {
        assertFalse(CarLinkPolicy.restartsSession(announced = car, wanted = car))
        assertFalse(CarLinkPolicy.restartsSession(announced = null, wanted = car))
        // A head unit that will not record is a motorcycle either way, so there is nothing to change.
        assertFalse(CarLinkPolicy.restartsSession(announced = moto, wanted = moto))
    }

    @Test
    fun `a stored value that is not a type reads as a car`() {
        assertEquals(car, CarLinkPolicy.vehicleType(99, isCar = false))
    }
}
