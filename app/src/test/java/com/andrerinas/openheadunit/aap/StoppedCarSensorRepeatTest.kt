package com.andrerinas.openheadunit.aap

import android.app.Application
import android.content.Context
import android.os.Looper
import com.andrerinas.openheadunit.aap.protocol.Channel
import com.andrerinas.openheadunit.aap.protocol.messages.CarSpeedZeroEvent
import com.andrerinas.openheadunit.aap.protocol.messages.GearParkEvent
import com.andrerinas.openheadunit.aap.protocol.messages.SensorEvent
import com.andrerinas.openheadunit.aap.protocol.proto.Sensors
import com.andrerinas.openheadunit.utils.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.atLeast
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class StoppedCarSensorRepeatTest {
    private val subscriptions = GalSensorSubscriptions<SensorEvent>()
    private val transport = mock<AapTransport>()
    private val sensor = AapControlSensor(transport, mock<Context>(), mock<Settings>())
    private val sent = mutableListOf<SensorEvent>()

    init {
        whenever(transport.sensorSubscriptions).thenReturn(subscriptions)
        whenever(transport.isAlive).thenReturn(true)
        whenever(transport.sendSensorResponse(any())).thenReturn(true)
        whenever(transport.send(any<SensorEvent>())).thenAnswer { sent += it.getArgument<SensorEvent>(0); true }
    }

    private fun request(type: Sensors.SensorType, rate: Long) = sensor.execute(AapMessage(
        Channel.ID_SEN, Sensors.SensorsMsgType.SENSOR_STARTREQUEST_VALUE,
        Sensors.SensorRequest.newBuilder().setType(type).setMinUpdatePeriod(rate).build()))

    private fun advance(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    @Test fun `a subscribed car speed is resent every half second with speed 0`() {
        subscriptions.advertise(setOf(Sensors.SensorType.CAR_SPEED_VALUE))
        request(Sensors.SensorType.CAR_SPEED, 2)
        advance(2_000)
        assertEquals(5, sent.size) // at 0, 0.5, 1, 1.5 and 2 s
        assertTrue(sent.all { it is CarSpeedZeroEvent })
        val captor = argumentCaptor<AapMessage>()
        verify(transport, atLeast(1)).sendSensorResponse(captor.capture())
        assertEquals(Sensors.SensorsMsgType.SENSOR_STARTRESPONSE_VALUE, captor.firstValue.type)
    }

    @Test fun `a repeated start request does not start a second sender`() {
        subscriptions.advertise(setOf(Sensors.SensorType.GEAR_VALUE))
        request(Sensors.SensorType.GEAR, 2)
        request(Sensors.SensorType.GEAR, 2)
        advance(2_000)
        assertEquals(5, sent.size)
        assertTrue(sent.all { it is GearParkEvent })
    }

    @Test fun `unsubscribing stops the sender`() {
        subscriptions.advertise(setOf(Sensors.SensorType.CAR_SPEED_VALUE))
        request(Sensors.SensorType.CAR_SPEED, 2)
        advance(1_000)
        request(Sensors.SensorType.CAR_SPEED, -1)
        val before = sent.size
        advance(3_000)
        assertEquals(before, sent.size)
    }

    @Test fun `a closed session stops the sender`() {
        subscriptions.advertise(setOf(Sensors.SensorType.PARKING_BRAKE_VALUE))
        request(Sensors.SensorType.PARKING_BRAKE, 2)
        advance(1_000)
        whenever(transport.isAlive).thenReturn(false)
        val before = sent.size
        advance(3_000)
        assertEquals(before, sent.size)
    }

    @Test fun `sensors that were not announced are refused and never sent`() {
        subscriptions.advertise(setOf(Sensors.SensorType.NIGHT_VALUE))
        request(Sensors.SensorType.CAR_SPEED, 2)
        advance(2_000)
        assertEquals(0, sent.size)
    }
}
