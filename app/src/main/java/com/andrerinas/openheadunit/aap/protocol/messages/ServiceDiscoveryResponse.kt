package com.andrerinas.openheadunit.aap.protocol.messages

import android.content.Context
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.aap.AapMessage
import com.andrerinas.openheadunit.aap.AapTransport
import com.andrerinas.openheadunit.aap.AuxDisplayAnnouncement
import com.andrerinas.openheadunit.aap.NarrowBandProfilePolicy
import com.andrerinas.openheadunit.aap.VehicleIdentityPolicy
import com.andrerinas.openheadunit.aap.GalConnectionContract
import com.andrerinas.openheadunit.aap.GalMediaOffer
import com.andrerinas.openheadunit.aap.applyGuidanceConfigurations
import com.andrerinas.openheadunit.input.KeyCode
import com.andrerinas.openheadunit.aap.protocol.AudioConfigs
import com.andrerinas.openheadunit.aap.protocol.Channel
import com.andrerinas.openheadunit.aap.protocol.MicCaptureFormat
import com.andrerinas.openheadunit.aap.protocol.proto.Control
import com.andrerinas.openheadunit.aap.protocol.proto.Media
import com.andrerinas.openheadunit.aap.protocol.proto.Sensors
import com.andrerinas.openheadunit.connection.wifi.direct.WifiBandCapability
import com.andrerinas.openheadunit.decoder.video.VideoDecoder
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.CarLink
import com.andrerinas.openheadunit.utils.DisplayTargets
import com.andrerinas.openheadunit.utils.ReportStoppedControl
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.decoder.video.AuxDisplayProfilePolicy
import com.andrerinas.openheadunit.secondscreen.SecondScreenHub
import com.andrerinas.openheadunit.utils.HeadUnitScreenConfig
import com.andrerinas.openheadunit.utils.VideoFallbackPolicy
import com.andrerinas.openheadunit.aap.AudioSessionConfig

internal class ServiceDiscoveryResponse private constructor(proto: Control.ServiceDiscoveryResponse)
    : AapMessage(Channel.ID_CTR, Control.ControlMsgType.MESSAGE_SERVICE_DISCOVERY_RESPONSE_VALUE, proto) {
    constructor(context: Context, audioConfig: AudioSessionConfig, transport: AapTransport, contract: GalConnectionContract)
        : this(makeProto(context, audioConfig, transport, contract))

    val bluetoothAddress = proto.servicesList.firstOrNull { it.hasBluetoothService() }?.bluetoothService?.carAddress
    val mediaOffer = GalMediaOffer.from(proto)
    val sensorTypes = proto.servicesList.filter { it.hasSensorSourceService() }
        .flatMap { it.sensorSourceService.sensorsList }.map { it.type.number }.toSet()

    companion object {
        /**
         * The aux display's sink and input, or none. AUXILIARY by default, because only an
         * auxiliary display honours initial_content_keycode; the phone picks a cluster's content.
         */
        private fun auxDisplayServices(context: Context, settings: Settings): List<Control.Service> {
            val panel = SecondScreenHub.announce(context, settings) ?: return emptyList()
            val profile = AuxDisplayProfilePolicy.profileFor(panel.widthPx, panel.heightPx, panel.densityDpi)
            val role = settings.auxDisplayRole
            val keycode = if (AuxDisplayProfilePolicy.announcesContent(role)) {
                AuxDisplayProfilePolicy.contentKeycodeOrDefault(settings.auxDisplayContent)
            } else null
            AppLog.i("[ServiceDiscovery] Announcing an auxiliary display on ${Channel.name(Channel.ID_VID2)}: " +
                "${settings.auxOutput} ${panel.widthPx}x${panel.heightPx} as ${profile.resolution}, margins " +
                "${profile.widthMargin}x${profile.heightMargin}, density ${profile.density}, " +
                "role=$role, content ${keycode ?: "the phone's choice"}, input on ${Channel.name(Channel.ID_INP2)}")
            return AuxDisplayAnnouncement.services(profile, role, keycode)
        }

        private fun makeProto(context: Context, audioConfig: AudioSessionConfig, transport: AapTransport,
                              contract: GalConnectionContract): Control.ServiceDiscoveryResponse {
            val settings = App.provide(context).settings
            // Measure the display the projection will actually use. The geometry goes out once, in
            // this message, and cannot be renegotiated, so a reading taken from the built-in panel
            // while the picture lives on an external one is wrong for the whole session.
            val screenContext = DisplayTargets.contextFor(context, DisplayTargets.choose(context, settings).displayId)
            val geometry = HeadUnitScreenConfig.announceGeometry(transport, screenContext, screenContext.resources.displayMetrics, settings)

            val services = mutableListOf<Control.Service>()

            val sensors = Control.Service.newBuilder().also { service ->
                service.id = Channel.ID_SEN
                service.sensorSourceService = Control.Service.SensorSourceService.newBuilder().also { sources ->
                    sources.addSensors(makeSensorType(Sensors.SensorType.DRIVING_STATUS))
                    if (LocationSourceAnnouncementPolicy.announcesLocation(
                            settings.useGpsForNavigation,
                            App.provide(context).commManager.isLoopbackSession)) {
                        sources.addSensors(makeSensorType(Sensors.SensorType.LOCATION))
                    } else if (settings.useGpsForNavigation) {
                        // Named the way the audio-sink skip is, so a reporter reads a decision
                        // rather than a head unit whose GPS stopped working.
                        AppLog.i("Self Mode is projecting this device to itself, so Android Auto " +
                                "reads this device's location directly and the head unit GPS " +
                                "sensor is not announced - this is not a fault")
                    }

                    // Always announce Night sensor, as we control it via NightModeManager
                    sources.addSensors(makeSensorType(Sensors.SensorType.NIGHT))
                    AppLog.i("[ServiceDiscovery] Announcing NIGHT sensor support. Strategy: ${settings.nightMode}")

                    // Report-stopped test mode covers this connection only, so it is switched off here.
                    if (ReportStoppedPolicy.reportsStoppedCar(
                            settings.reportStoppedNextConnection, ReportStoppedControl.isAvailable())) {
                        settings.reportStoppedNextConnection = false
                        StoppedCarSensors.types.forEach { sources.addSensors(makeSensorType(it)) }
                        AppLog.i("[ServiceDiscovery] Report-stopped test mode: announcing CAR_SPEED, GEAR and PARKING_BRAKE for this connection")
                    }

                }.build()
            }.build()

            services.add(sensors)

            val video = Control.Service.newBuilder().also { service ->
                service.id = Channel.ID_VID
                service.mediaSinkService = Control.Service.MediaSinkService.newBuilder().also { mediaSinkServiceBuilder ->
                    val selectedSoftwareHevcAvailable =
                        settings.videoCodec == VideoDecoder.CodecType.H265.settingsValue &&
                                settings.forceSoftwareDecoding &&
                                when (settings.softwareVideoDecoder) {
                                    com.andrerinas.openheadunit.utils.Settings.SoftwareVideoDecoder.BUNDLED_FFMPEG ->
                                        VideoDecoder.isBundledDecoderAvailable(VideoDecoder.CodecType.H265)
                                    com.andrerinas.openheadunit.utils.Settings.SoftwareVideoDecoder.DEVICE_MEDIACODEC ->
                                        VideoDecoder.isHevcDecoderAvailable(includeSoftware = true)
                                }
                    val hardwareHevcSupported = VideoDecoder.isHevcSupported()
                    val hardwareHevcReliable = VideoDecoder.isHevcReliable()

                    val negotiatedResolution = geometry.resolution
                    val phoneWidthMargin = geometry.widthMargin
                    val phoneHeightMargin = geometry.heightMargin

                    val effectiveCodec = VideoCodecNegotiationPolicy.select(
                        preference = settings.videoCodec,
                        resolution = negotiatedResolution,
                        forceSoftware = settings.forceSoftwareDecoding,
                        selectedSoftwareHevcAvailable = selectedSoftwareHevcAvailable,
                        hardwareHevcSupported = hardwareHevcSupported,
                        hardwareHevcReliable = hardwareHevcReliable
                    )
                    if ((negotiatedResolution == Control.Service.MediaSinkService.VideoConfiguration.VideoCodecResolutionType._2560x1440 ||
                        negotiatedResolution == Control.Service.MediaSinkService.VideoConfiguration.VideoCodecResolutionType._1440x2560) &&
                        (hardwareHevcReliable || selectedSoftwareHevcAvailable)) {
                        AppLog.i("Resolution is 1440p -> Enforcing H.265 codec")
                    }

                    mediaSinkServiceBuilder.availableType = effectiveCodec
                    mediaSinkServiceBuilder.audioType = Media.AudioStreamType.NONE
                    mediaSinkServiceBuilder.availableWhileInCall = true

                    // Decided once, above every line that reports it: the probe below must
                    // describe the profile actually being asked for, not the one in Settings.
                    val announcedFps = announcedFrameRate(context, settings)

                    AppLog.i("[ServiceDiscovery] NegotiatedResolution is: ${geometry.width}x${geometry.height}")
                    logNegotiatedCodecCapability(effectiveCodec, announcedFps, geometry.width, geometry.height)
                    logNarrowBandProfile(context, settings)
                    AppLog.i("[ServiceDiscovery] Margins are: ${phoneWidthMargin}x${phoneHeightMargin}")
                    val densityDecision = geometry.densityDecision
                    AppLog.i("[ServiceDiscovery] Density is: " + com.andrerinas.openheadunit.utils.AnnouncedDensityPolicy.describe(
                        densityDecision,
                        geometry.width - phoneWidthMargin,
                        geometry.height - phoneHeightMargin,
                        geometry.pixelAspectRatioE4
                    ) + (geometry.panelKey?.let { " for panel $it" } ?: ""))
                    AppLog.i("[ServiceDiscovery] Layout is: " + com.andrerinas.openheadunit.utils.AnnouncedDensityPolicy.describeLayout(
                        densityDecision,
                        geometry.width - phoneWidthMargin,
                        geometry.height - phoneHeightMargin,
                        geometry.pixelAspectRatioE4
                    ))
                    AppLog.i("[ServiceDiscovery] PixelAspectRatioE4 is: ${geometry.pixelAspectRatioE4} (10000 = square)")

                    val announcedFrameRateType = when (announcedFps) {
                        30 -> Control.Service.MediaSinkService.VideoConfiguration.VideoFrameRateType._30
                        else -> Control.Service.MediaSinkService.VideoConfiguration.VideoFrameRateType._60
                    }
                    val announcedPar = geometry.pixelAspectRatioE4
                    mediaSinkServiceBuilder.addVideoConfigs(Control.Service.MediaSinkService.VideoConfiguration.newBuilder().apply {
                        codecResolution = negotiatedResolution
                        frameRate = announcedFrameRateType
                        setDensity(densityDecision.announced)
                        setPixelAspectRatioE4(announcedPar)
                        setMarginWidth(phoneWidthMargin)
                        setMarginHeight(phoneHeightMargin)
                        contract.display.initial(phoneWidthMargin, phoneHeightMargin)?.let { setUiConfig(it) }
                        setVideoCodecType(effectiveCodec)
                    }.build())

                    // A phone that refuses the first size walks the list, so give it one it accepts.
                    val fallback = VideoFallbackPolicy.fallbackFor(negotiatedResolution)
                    if (fallback != null) {
                        val primarySize = VideoFallbackPolicy.sizeOf(negotiatedResolution)
                        val margins = VideoFallbackPolicy.scaledMargins(
                            primarySize.first, primarySize.second, phoneWidthMargin, phoneHeightMargin, fallback
                        )
                        val fallbackSize = VideoFallbackPolicy.sizeOf(fallback)
                        val fallbackGuess = com.andrerinas.openheadunit.utils.AnnouncedDensityPolicy.fallbackDensity(
                            densityDecision.announced, primarySize.first, fallbackSize.first
                        )
                        val fallbackW = fallbackSize.first - margins.width
                        val fallbackH = fallbackSize.second - margins.height
                        val fallbackDensity = com.andrerinas.openheadunit.utils.AnnouncedDensityPolicy.fallbackDensityKeepingLayout(
                            densityDecision, fallbackGuess,
                            geometry.width - phoneWidthMargin, geometry.height - phoneHeightMargin,
                            fallbackW, fallbackH, geometry.pixelAspectRatioE4
                        )
                        AppLog.i("[ServiceDiscovery] Offering a $fallback fallback, margins ${margins.width}x${margins.height}, density $fallbackDensity")
                        AppLog.i("[ServiceDiscovery] Fallback layout is: " + com.andrerinas.openheadunit.utils.AnnouncedDensityPolicy.describeLayout(
                            densityDecision.copy(announced = fallbackDensity), fallbackW, fallbackH, geometry.pixelAspectRatioE4
                        ))
                        mediaSinkServiceBuilder.addVideoConfigs(Control.Service.MediaSinkService.VideoConfiguration.newBuilder().apply {
                            codecResolution = fallback
                            frameRate = announcedFrameRateType
                            setDensity(fallbackDensity)
                            setPixelAspectRatioE4(announcedPar)
                            setMarginWidth(margins.width)
                            setMarginHeight(margins.height)
                            contract.display.initial(margins.width, margins.height)?.let { setUiConfig(it) }
                            setVideoCodecType(effectiveCodec)
                        }.build())
                    }
                }.build()
            }.build()

            // Publish the built wire value before this response can be sent and video can arrive.
            transport.recordAnnouncedVideoCodec(when (video.mediaSinkService.availableType) {
                Media.MediaCodecType.MEDIA_CODEC_VIDEO_H265 -> VideoDecoder.CodecType.H265
                Media.MediaCodecType.MEDIA_CODEC_VIDEO_H264_BP -> VideoDecoder.CodecType.H264
                else -> error("Unexpected announced video codec")
            })

            // The auxiliary display, when the user asked for one and it is attached. It goes on its
            // own channel: a second config on the video channel is what the phone ends the session
            // over, with MULTIPLE_DISPLAY_CONFIGS.
            val auxDisplay = auxDisplayServices(context, settings)
            if (auxDisplay.isEmpty()) {
                services.add(video)
            } else {
                // Declared only here, so a unit without a second display sends the bytes it always did.
                services.add(video.toBuilder().also { builder ->
                    builder.mediaSinkServiceBuilder.displayId = 0
                    builder.mediaSinkServiceBuilder.displayType = Control.DisplayType.DISPLAY_TYPE_MAIN
                }.build())
                services.addAll(auxDisplay)
                transport.recordAnnouncedAuxVideoCodec(VideoDecoder.CodecType.H264)
            }

            val input = Control.Service.newBuilder().also { service ->
                service.id = Channel.ID_INP
                service.inputSourceService = Control.Service.InputSourceService.newBuilder().also {
                    it.touchscreen = Control.Service.InputSourceService.TouchConfig.newBuilder().apply {
                        setWidth(geometry.width) // Use negotiated width
                        setHeight(geometry.height) // Use negotiated height
                    }.build()

                    if (settings.enableRotary) {
                        AppLog.i("[ServiceDiscovery] Announcing Rotary/Touchpad support")
                        it.touchpad = Control.Service.InputSourceService.TouchConfig.newBuilder().apply {
                            setWidth(geometry.width)
                            setHeight(geometry.height)
                        }.build()
                    }

                    it.addAllKeycodesSupported(KeyCode.supported)
                }.build()
            }.build()

            services.add(input)

            val audioType = if (announcesAac(context, settings, audioConfig.aac)) Media.MediaCodecType.MEDIA_CODEC_AUDIO_AAC_LC else Media.MediaCodecType.MEDIA_CODEC_AUDIO_PCM

            // Always add Audio2 (System Sounds) to keep connection alive
            val audio2 = Control.Service.newBuilder().also { service ->
                service.id = Channel.ID_AU2
                service.mediaSinkService = Control.Service.MediaSinkService.newBuilder().also {
                    it.availableType = audioType
                    it.audioType = Media.AudioStreamType.SYSTEM
                    it.addAudioConfigs(AudioConfigs.get(Channel.ID_AU2))
                }.build()
            }.build()
            services.add(audio2)

            // Asked of the session, not of SelfLauncherManager.isActive: that flag is set before
            // the launchers run and a failed launch left it set, so a Native AA session announced
            // system sounds only and had no audio at all. See AudioSinkAnnouncementPolicy.
            val isSelfModeSession = App.provide(context).commManager.isLoopbackSession
            val announcements = AudioSinkAnnouncementPolicy.announce(
                sinkEnabled = audioConfig.enabled,
                isSelfModeSession = isSelfModeSession,
                mapsAudioOnly = audioConfig.mapsAudioOnly,
            )
            if (announcements.speech) {
                val audio1 = Control.Service.newBuilder().also { service ->
                    service.id = Channel.ID_AU1
                    service.mediaSinkService = Control.Service.MediaSinkService.newBuilder().also {
                        it.availableType = audioType
                        it.audioType = Media.AudioStreamType.SPEECH
                        contract.applyGuidanceConfigurations(it, AudioConfigs.get(Channel.ID_AU1))
                    }.build()
                }.build()
                services.add(audio1)
            }
            if (announcements.media) {
                val audio0 = Control.Service.newBuilder().also { service ->
                    service.id = Channel.ID_AUD
                    service.mediaSinkService = Control.Service.MediaSinkService.newBuilder().also {
                        it.availableType = audioType
                        it.audioType = Media.AudioStreamType.MEDIA
                        it.addAudioConfigs(AudioConfigs.get(Channel.ID_AUD))
                    }.build()
                }.build()
                services.add(audio0)
            } else if (announcements.speech) {
                // Speech is still offered, so this is the maps-only case rather than a muted head
                // unit. Say which sink is missing and what still works: a silently absent media
                // channel is otherwise indistinguishable from a broken announcement.
                AppLog.i("Maps audio only is on in Settings, so the media audio channel is not " +
                        "announced: the phone sends no music. Navigation guidance and system " +
                        "sounds still play")
            } else if (!audioConfig.enabled) {
                // Without this line a muted head unit is indistinguishable from a broken one. The
                // channels are never declared, so the phone never opens them, so nothing about the
                // silence appears anywhere in the log and every audio instrument reads zero. It
                // has already cost one test round. Named in the user's terms so a reporter can act
                // on it, the same way the Bluetooth service does below.
                AppLog.i("Audio sink is off in Settings. Skipping the media and speech audio " +
                        "channels - the phone will not send audio and this is not a fault")
            } else {
                AppLog.i("Self Mode is projecting this device to itself, so the media and speech " +
                        "audio channels are skipped - this is not a fault")
            }

            // Microphone Service (Channel 7), announced only when this head unit will record.
            // Advertising it and then declining every request leaves the assistant with nothing:
            // the phone chooses its recorder once at projection start, and takes its own only for a
            // motorcycle that offers it no microphone. Omitting it is safe only because we claim a
            // motorcycle - the phone aborts connection setup with "No audio/mic" for any other
            // type, so the two go together and neither works alone.
            // The format comes from MicCaptureFormat so the announcement and the capture cannot
            // drift again, and it is never anything but 16 kHz: the phone validates this config and
            // rejects everything outside {16000, 48000} Hz, 16 bits, 1 or 2 channels. 48 kHz is in
            // that set for the media channel, not for this one - AudioConfiguration is shared by
            // every audio service and the validator accepts the union.
            if (settings.useHeadUnitMicrophone) {
                val mic = Control.Service.newBuilder().also { service ->
                    service.id = Channel.ID_MIC
                    service.mediaSourceService = Control.Service.MediaSourceService.newBuilder().also {
                        it.type = Media.MediaCodecType.MEDIA_CODEC_AUDIO_PCM
                        it.audioConfig = Media.AudioConfiguration.newBuilder().apply {
                            sampleRate = MicCaptureFormat.SAMPLE_RATE_HZ
                            numberOfBits = MicCaptureFormat.BITS
                            numberOfChannels = MicCaptureFormat.CHANNELS
                        }.build()
                    }.build()
                }.build()
                services.add(mic)
            } else {
                AppLog.i("Head unit microphone is off in Settings. Skipping the microphone " +
                        "service - the phone is told this head unit cannot record, no voice " +
                        "request will arrive here, and this is not a fault. This needs the phone " +
                        "to keep our motorcycle claim, which Android 10 and older do not, so a " +
                        "session that connects once and then stops on an older phone may be this")
            }

            // Bluetooth Service
            val btAnnounce = BluetoothAnnouncePolicy.decide(
                settings.bluetoothAnnounceMode, settings.bluetoothAddress,
                App.provide(context).commManager.isUsbSession, audioConfig.mapsAudioOnly)
            if (btAnnounce.carAddress != null) {
                val bluetooth = Control.Service.newBuilder().also { service ->
                    service.id = Channel.ID_BTH
                    service.bluetoothService = Control.Service.BluetoothService.newBuilder().also {
                        it.carAddress = btAnnounce.carAddress
                        // Pairing methods, not profiles: the old A2DP/HFP names on these two
                        // values said otherwise. The values are unchanged, and numeric
                        // comparison plus PIN is what Android's own stack offers a phone.
                        it.addAllSupportedPairingMethods(
                                listOf(Control.BluetoothPairingMethod.BLUETOOTH_PAIRING_NUMERIC_COMPARISON,
                                        Control.BluetoothPairingMethod.BLUETOOTH_PAIRING_PIN)
                        )
                    }.build()
                }.build()
                services.add(bluetooth)
                AppLog.i("Bluetooth service announced with carAddress=${btAnnounce.carAddress} " +
                    "(bt-announce=${btAnnounce.mode.name.lowercase()})")
                if (btAnnounce.skipNotApplied) {
                    AppLog.i("bt-announce=skip applies to USB sessions only, so this session " +
                        "announces the real address")
                }
            } else if (btAnnounce.withheldForMapsAudioOnly) {
                // The omission is the feature, not a misconfiguration: name it so a reader does not
                // go looking for a blank address, and state the consequence they will observe.
                AppLog.i("Maps audio only is on in Settings, so no Bluetooth service is announced: " +
                        "Android Auto keeps telephony disabled and calls stay on the phone")
            } else {
                // What the omission costs, in the user's terms. Android Auto keeps telephony
                // disabled until a hands-free link is up, and this is the message that tells the
                // phone where to connect one - so a blank field is why calls stay on the phone.
                AppLog.i("BT MAC Address is empty, so no Bluetooth service is announced. The phone " +
                    "is not told where to connect hands-free, and Android Auto keeps phone calls " +
                    "on the phone until it is")
            }

            val mediaPlaybackStatus = Control.Service.newBuilder().also { service ->
                service.id = Channel.ID_MPB
                service.mediaPlaybackService = Control.Service.MediaPlaybackStatusService.newBuilder().build()
            }.build()
            services.add(mediaPlaybackStatus)

            // Navigation Status Service — head unit receives turn-by-turn data from any AA nav app
            val navigationStatus = Control.Service.newBuilder().also { service ->
                service.id = Channel.ID_NAV
                service.navigationStatusService = Control.Service.NavigationStatusService.newBuilder()
                    .setMinimumIntervalMs(1000)
                    .setType(Control.Service.NavigationStatusService.ClusterType.ImageCodesOnly)
                    .build()
            }.build()
            services.add(navigationStatus)

            // Every type gets its own announced id. The phone looks its stored record up by
            // make/model/year and a hash of this id, and on a hit it stamps the stored vehicle type
            // over the one we declare. A different id misses that lookup, so our claim survives;
            // reusing one would make a changed type arrive as the old one.
            // One unit may serve two vehicles: the car's own Bluetooth says which this session is.
            val vehicleType = CarLink.typeForSession(context, settings)
            val announcedVehicleId = VehicleIdentityPolicy.vehicleId(settings.vehicleId, vehicleType)

            return Control.ServiceDiscoveryResponse.newBuilder().apply {
                make = settings.vehicleMake
                model = settings.vehicleModel // fun fact: AA checks internally if it ends with "truck"?!
                year = settings.vehicleYear
                vehicleId = announcedVehicleId
                headUnitModel = settings.headUnitModel
                headUnitMake = settings.headUnitMake
                headUnitSoftwareBuild = "1"
                headUnitSoftwareVersion = "0.1.0"
                driverPosition = if (settings.rightHandDrive) Control.DriverPosition.DRIVER_POSITION_RIGHT else Control.DriverPosition.DRIVER_POSITION_LEFT
                canPlayNativeMediaDuringVr = false
                contract.display.applyDiscoveryVisibility(this)
                setDisplayName(settings.vehicleDisplayName)

                setHeadunitInfo(com.andrerinas.openheadunit.aap.protocol.proto.Common.HeadUnitInfo.newBuilder().apply {
                    setHeadUnitMake(settings.headUnitMake)
                    setHeadUnitModel(settings.headUnitModel)
                    setMake(settings.vehicleMake)
                    setModel(settings.vehicleModel)
                    setYear(settings.vehicleYear)
                    setVehicleId(announcedVehicleId)
                    setHeadUnitSoftwareBuild("1")
                    setHeadUnitSoftwareVersion("0.1.0")
                    // The phone stores this per head unit and reads it in a dozen places, and an
                    // absent field reads as a car. A motorcycle is the only claim it answers by
                    // recording with its own microphone, so the microphone setting overrides the
                    // user's choice here.
                    setVehicleType(vehicleType)
                }.build())

                addAllServices(services)
            }.build()
        }

        /**
         * Records whether a decoder on this device claims it can carry the profile we are about to
         * ask the phone for. Diagnostic only; nothing acts on the answer.
         *
         * This is the one place the codec is decided (the 1440p rule above overrides the user's
         * choice), and nothing used to ask the decoder anything before making it - so a reporter
         * log could never say whether the forced profile fit the hardware.
         *
         * A `sustains=false` WARN here is not by itself grounds to step the profile down: it has
         * been seen from a unit whose throughput proved the decoder was keeping up, with the
         * artifacts coming off the wire instead. Revisit the rule only when a log shows the decoder
         * itself failing behind one of these lines.
         */
        private fun logNegotiatedCodecCapability(codec: Media.MediaCodecType, fps: Int, width: Int, height: Int) {
            val mime = when (codec) {
                Media.MediaCodecType.MEDIA_CODEC_VIDEO_H265 -> VideoDecoder.CodecType.H265.mimeType
                Media.MediaCodecType.MEDIA_CODEC_VIDEO_H264_BP -> VideoDecoder.CodecType.H264.mimeType
                else -> return
            }
            if (width <= 0 || height <= 0) return
            val capability = com.andrerinas.openheadunit.decoder.video.DecoderCapabilityReport
                .query(mime, width, height, fps)
            if (capability == null) {
                AppLog.i("[ServiceDiscovery] No decoder capability available for $mime at ${width}x$height")
                return
            }
            if (capability.adequate) {
                AppLog.i("[ServiceDiscovery] Negotiating a profile this device claims to carry: $capability")
            } else {
                AppLog.w(
                    "[ServiceDiscovery] Negotiating a profile no decoder here claims to carry: $capability. " +
                        "Frames shed under load and the artifacts that follow are the expected consequence."
                )
            }
        }

        /**
         * The frame rate to announce: the user's, lowered on a radio with no 5 GHz band.
         *
         * Never throws. A band read that fails leaves the setting alone, because lowering somebody's
         * picture on a question the platform would not answer is the one outcome worth avoiding.
         */
        private fun announcedFrameRate(
            context: Context,
            settings: com.andrerinas.openheadunit.utils.Settings
        ): Int = try {
            val comm = App.provide(context).commManager
            NarrowBandProfilePolicy.cappedFrameRate(
                fpsLimit = settings.fpsLimit,
                supports5Ghz = WifiBandCapability.radioAnswerForCap(context, settings),
                wirelessSession = NarrowBandProfilePolicy.overRadio(comm.isWirelessSession, comm.isLoopbackSession),
                capEnabled = settings.narrowBandProfileCap,
                sessionFrequencyMhz = WifiBandCapability.sessionFrequencyMhz(),
                bandUnreadable = WifiBandCapability.bandUnreadable(),
                linkProvedTooSlow = comm.linkProvedTooSlow,
            )
        } catch (e: Exception) {
            AppLog.d("[ServiceDiscovery] could not evaluate the band cap: ${e.message}")
            settings.fpsLimit
        }

        /**
         * The audio codec to announce: the user's AAC choice, or AAC from the band cap. Never
         * throws, for the same reason as [announcedFrameRate]. The decoder does not read this; it
         * takes the codec from the phone's Media Sink Setup, which cannot disagree with the wire.
         */
        private fun announcesAac(
            context: Context,
            settings: com.andrerinas.openheadunit.utils.Settings,
            userChoice: Boolean
        ): Boolean = try {
            val comm = App.provide(context).commManager
            val aac = NarrowBandProfilePolicy.useAac(
                userChoice = userChoice,
                supports5Ghz = WifiBandCapability.radioAnswerForCap(context, settings),
                wirelessSession = NarrowBandProfilePolicy.overRadio(comm.isWirelessSession, comm.isLoopbackSession),
                capEnabled = settings.narrowBandProfileCap,
                sessionFrequencyMhz = WifiBandCapability.sessionFrequencyMhz(),
                linkProvedTooSlow = comm.linkProvedTooSlow,
                bandUnreadable = WifiBandCapability.platformCannotAsk(),
                localHotspotNarrow = WifiBandCapability.isLocalHotspotNarrow(),
            )
            if (aac && !userChoice) {
                AppLog.i("[ServiceDiscovery] AAC audio announced by the 2.4 GHz cap (Use AAC Audio is off)")
            }
            aac
        } catch (e: Exception) {
            AppLog.d("[ServiceDiscovery] could not evaluate the band audio codec: ${e.message}")
            userChoice
        }

        /**
         * Names the one case where the band and the profile we are about to ask for are known to be
         * a bad pair, and says what was done about it. Says nothing on every other unit.
         *
         * Here rather than in `WifiDirectManager` because this is where the frame rate is decided,
         * and the two halves of the advice have to be read together to mean anything.
         */
        private fun logNarrowBandProfile(context: Context, settings: com.andrerinas.openheadunit.utils.Settings) {
            val advice = try {
                val comm = App.provide(context).commManager
                val overRadio = NarrowBandProfilePolicy.overRadio(comm.isWirelessSession, comm.isLoopbackSession)
                if (settings.narrowBandProfileCap && overRadio &&
                    WifiBandCapability.supports5Ghz(context) == false &&
                    WifiBandCapability.radioAnswerForCap(context, settings) == null
                ) {
                    AppLog.i(
                        "[ServiceDiscovery] the radio's \"no 5 GHz band\" is not used: " +
                            if (settings.radioSeenAbove24Ghz) "it ran on 5 GHz before" else "Hotspot band is 5 GHz only"
                    )
                }
                NarrowBandProfilePolicy.advice(
                    supports5Ghz = WifiBandCapability.radioAnswerForCap(context, settings),
                    fpsLimit = settings.fpsLimit,
                    wirelessSession = overRadio,
                    capEnabled = settings.narrowBandProfileCap,
                    sessionFrequencyMhz = WifiBandCapability.sessionFrequencyMhz(),
                    bandUnreadable = WifiBandCapability.bandUnreadable(),
                    linkProvedTooSlow = comm.linkProvedTooSlow,
                    localHotspotNarrow = WifiBandCapability.isLocalHotspotNarrow(),
                )
            } catch (e: Exception) {
                // Service discovery must not fail over a diagnostic. A missing line is a missing
                // line; a thrown one costs the session.
                AppLog.d("[ServiceDiscovery] could not evaluate the band advice: ${e.message}")
                null
            }
            advice?.let { AppLog.w("[ServiceDiscovery] $it") }
        }

        private fun makeSensorType(type: Sensors.SensorType): Control.Service.SensorSourceService.Sensor {
            return Control.Service.SensorSourceService.Sensor.newBuilder()
                    .setType(type).build()
        }
    }
}
