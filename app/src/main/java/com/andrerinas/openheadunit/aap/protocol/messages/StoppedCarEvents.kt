package com.andrerinas.openheadunit.aap.protocol.messages

import com.andrerinas.openheadunit.aap.protocol.proto.Sensors

/** Car speed 0, for the report-stopped test mode. */
class CarSpeedZeroEvent : SensorEvent(Sensors.SensorType.CAR_SPEED_VALUE,
    Sensors.SensorBatch.newBuilder()
        .addSpeedData(Sensors.SensorBatch.SpeedData.newBuilder().setSpeedE3(0).build())
        .build())

/** Gear in Park, for the report-stopped test mode. */
class GearParkEvent : SensorEvent(Sensors.SensorType.GEAR_VALUE,
    Sensors.SensorBatch.newBuilder()
        .addGearData(Sensors.SensorBatch.GearData.newBuilder()
            .setGear(Sensors.SensorBatch.GearData.GEAR.PARK).build())
        .build())

/** Parking brake engaged, for the report-stopped test mode. */
class ParkingBrakeOnEvent : SensorEvent(Sensors.SensorType.PARKING_BRAKE_VALUE,
    Sensors.SensorBatch.newBuilder()
        .addParkingbrakeData(Sensors.SensorBatch.ParkingBrakeData.newBuilder().setIsEngaged(true).build())
        .build())

/** The sensors the report-stopped test mode announces, and the event each one repeats. */
object StoppedCarSensors {
    val types = listOf(
        Sensors.SensorType.CAR_SPEED,
        Sensors.SensorType.GEAR,
        Sensors.SensorType.PARKING_BRAKE,
    )

    fun eventFor(type: Int): SensorEvent? = when (type) {
        Sensors.SensorType.CAR_SPEED_VALUE -> CarSpeedZeroEvent()
        Sensors.SensorType.GEAR_VALUE -> GearParkEvent()
        Sensors.SensorType.PARKING_BRAKE_VALUE -> ParkingBrakeOnEvent()
        else -> null
    }
}
