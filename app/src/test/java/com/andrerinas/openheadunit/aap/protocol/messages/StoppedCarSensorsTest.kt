package com.andrerinas.openheadunit.aap.protocol.messages

import com.andrerinas.openheadunit.aap.protocol.Channel
import com.andrerinas.openheadunit.aap.protocol.proto.Sensors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoppedCarSensorsTest {
    private fun batch(event: SensorEvent) = event.parse(Sensors.SensorBatch.newBuilder()).build()

    @Test fun `car speed reports zero on the sensor channel`() {
        val event = StoppedCarSensors.eventFor(Sensors.SensorType.CAR_SPEED_VALUE)!!
        assertEquals(Sensors.SensorType.CAR_SPEED_VALUE, event.sensorType)
        assertEquals(Channel.ID_SEN, event.channel)
        assertEquals(0, batch(event).getSpeedData(0).speedE3)
    }

    @Test fun `gear reports park`() {
        val event = StoppedCarSensors.eventFor(Sensors.SensorType.GEAR_VALUE)!!
        assertEquals(Sensors.SensorBatch.GearData.GEAR.PARK, batch(event).getGearData(0).gear)
    }

    @Test fun `parking brake reports engaged`() {
        val event = StoppedCarSensors.eventFor(Sensors.SensorType.PARKING_BRAKE_VALUE)!!
        assertTrue(batch(event).getParkingbrakeData(0).isEngaged)
    }

    @Test fun `every announced type has an event and other sensors have none`() {
        StoppedCarSensors.types.forEach { assertEquals(it.number, StoppedCarSensors.eventFor(it.number)!!.sensorType) }
        assertNull(StoppedCarSensors.eventFor(Sensors.SensorType.LOCATION_VALUE))
        assertNull(StoppedCarSensors.eventFor(Sensors.SensorType.DRIVING_STATUS_VALUE))
    }
}
