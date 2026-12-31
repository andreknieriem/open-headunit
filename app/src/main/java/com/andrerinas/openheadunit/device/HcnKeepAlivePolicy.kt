package com.andrerinas.openheadunit.device

/** HCN firmware force-stops the app when another media app plays; the device owner is exempt. */
object HcnKeepAlivePolicy {
    const val SOURCE_SERVICE_CLASS = "android.sourceservice.SourceService"

    /** The device owner counts even without SourceService, so the user can always switch it off. */
    fun offered(sourceServicePresent: Boolean, isDeviceOwner: Boolean): Boolean =
        sourceServicePresent || isDeviceOwner

    /** Without both, the app behaves as on any other unit. */
    fun active(sourceServicePresent: Boolean, isDeviceOwner: Boolean): Boolean =
        sourceServicePresent && isDeviceOwner

    fun setOwnerCommand(applicationId: String, receiverClassName: String): String =
        "adb shell dpm set-device-owner $applicationId/$receiverClassName"
}
