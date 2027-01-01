package com.andrerinas.openheadunit.aap.protocol.messages

/**
 * Whether this connection reports a stopped, parked car (the report-stopped test mode, #1214).
 *
 * Android Auto decides "parked" from the car's speed when the car announces a speed sensor, and
 * from the phone's GPS speed when it does not. Announcing CAR_SPEED, GEAR and PARKING_BRAKE and
 * sending 0, Park and brake on therefore keeps parked-only apps open while the phone moves, without
 * touching the location fixes navigation uses (#726 broke Maps by rewriting the GPS speed instead).
 *
 * The switch is one-shot: the connection that reads it clears it, so the next connection is normal
 * again. Only the github build offers it (`ReportStoppedControl`); in the Play Store build this
 * answers no even if a value were left behind.
 */
object ReportStoppedPolicy {

    fun reportsStoppedCar(switchOn: Boolean, availableInBuild: Boolean): Boolean =
        switchOn && availableInBuild
}
